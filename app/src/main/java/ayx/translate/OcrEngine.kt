package ayx.translate

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Rect
import com.google.android.gms.tasks.Task
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.devanagari.DevanagariTextRecognizerOptions
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import com.googlecode.tesseract.android.TessBaseAPI
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.math.abs

data class OcrBlock(
    val text: String,
    val screenRect: Rect,
)

/**
 * Hybrid On-Device OCR Engine for images, styled quote cards, memes, notebooks & video frames:
 * 1. Google Play Services ML Kit OCR (Latin + Devanagari, ~0.3 MB in APK).
 * 2. Tesseract4Android Bengali OCR (bundled 0.82 MB tessdata_fast/ben.traineddata, PSM_SPARSE_TEXT)
 *    so Bengali text inside images/memes/handwritten notes is actually read accurately!
 * 3. Merges closely spaced same-paragraph lines into full sentences before translating
 *    so multi-line quotes never lose middle lines or fragment into broken words.
 */
object OcrEngine {
    private val latinClient by lazy {
        TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
    }
    private val devanagariClient by lazy {
        TextRecognition.getClient(DevanagariTextRecognizerOptions.Builder().build())
    }
    private val tessLock = Any()
    @Volatile private var tessBn: TessBaseAPI? = null
    @Volatile private var tessInitAttempted = false

    private fun ensureBengaliTess(ctx: Context): TessBaseAPI? = synchronized(tessLock) {
        tessBn?.let { return@synchronized it }
        if (tessInitAttempted) return@synchronized null
        tessInitAttempted = true
        return@synchronized runCatching {
            val tessDir = File(ctx.filesDir, "tessdata")
            if (!tessDir.exists()) tessDir.mkdirs()
            val trained = File(tessDir, "ben.traineddata")
            if (!trained.exists() || trained.length() < 100_000L) {
                ctx.assets.open("tessdata/ben.traineddata").use { inp ->
                    FileOutputStream(trained).use { out -> inp.copyTo(out) }
                }
            }
            val api = TessBaseAPI()
            if (!api.init(ctx.filesDir.absolutePath, "ben", TessBaseAPI.OEM_LSTM_ONLY)) {
                api.recycle()
                null
            } else {
                api.setPageSegMode(TessBaseAPI.PageSegMode.PSM_SPARSE_TEXT)
                api.also { tessBn = it }
            }
        }.getOrNull()
    }

    private fun recognizeBengaliWithTesseract(
        ctx: Context,
        bitmap: Bitmap,
        screenW: Int,
        screenH: Int,
    ): List<OcrBlock> = synchronized(tessLock) {
        val api = ensureBengaliTess(ctx) ?: return emptyList()
        val out = ArrayList<OcrBlock>()
        var tessBmp: Bitmap? = null
        var owned = false
        try {
            android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND)
            // Downscale to <= 720px wide strictly for Tesseract so UI scrolling stays silky smooth!
            if (bitmap.width > 720) {
                val nh = (bitmap.height * (720f / bitmap.width)).toInt().coerceAtLeast(1)
                tessBmp = Bitmap.createScaledBitmap(bitmap, 720, nh, true)
                owned = tessBmp !== bitmap
            } else {
                tessBmp = bitmap
            }
            val tb = tessBmp ?: return emptyList()
            val scaleX = screenW.toFloat() / tb.width.toFloat()
            val scaleY = screenH.toFloat() / tb.height.toFloat()
            api.setImage(tb)
            val fullText = api.getUTF8Text()
            if (fullText.isNullOrBlank()) return out
            val it = api.getResultIterator() ?: return out
            try {
                it.begin()
                do {
                    val conf = it.confidence(TessBaseAPI.PageIteratorLevel.RIL_TEXTLINE)
                    val box = it.getBoundingRect(TessBaseAPI.PageIteratorLevel.RIL_TEXTLINE) ?: continue
                    val raw = it.getUTF8Text(TessBaseAPI.PageIteratorLevel.RIL_TEXTLINE)?.trim().orEmpty()
                    if (conf < 38f || raw.length < 2) continue
                    val bnChars = raw.count { ch -> ch.code in 0x0980..0x09FF }
                    if (bnChars < 2) continue
                    val cleaned = raw
                        .trim('|', '_', '~', '«', '»', '•', '·', '—', '-')
                        .replace(Regex("""\s+"""), " ")
                        .trim()
                    if (cleaned.length < 2 || TranslateEngine.isNoiseText(cleaned)) continue
                    val mapped = Rect(
                        (box.left * scaleX).toInt().coerceIn(0, screenW),
                        (box.top * scaleY).toInt().coerceIn(0, screenH),
                        (box.right * scaleX).toInt().coerceIn(0, screenW),
                        (box.bottom * scaleY).toInt().coerceIn(0, screenH),
                    )
                    if (mapped.width() < 24 || mapped.height() < 12) continue
                    if (mapped.top < (screenH * 0.045f).toInt()) continue
                    out.add(OcrBlock(text = cleaned, screenRect = mapped))
                } while (it.next(TessBaseAPI.PageIteratorLevel.RIL_TEXTLINE))
            } finally {
                runCatching { it.delete() }
            }
        } catch (_: Throwable) {
            // Keep UI safe on any unexpected native error
        } finally {
            if (owned && tessBmp != null && !tessBmp.isRecycled) tessBmp.recycle()
        }
        out
    }

    private fun scriptOf(text: String): String {
        var bn = 0
        var dev = 0
        var lat = 0
        for (ch in text) {
            when (ch.code) {
                in 0x0980..0x09FF -> bn++
                in 0x0900..0x097F -> dev++
                in 0x0041..0x007A, in 0x00C0..0x024F -> lat++
            }
        }
        return when {
            bn >= maxOf(dev, lat) && bn > 0 -> "bn"
            dev >= maxOf(bn, lat) && dev > 0 -> "dev"
            lat > 0 -> "lat"
            else -> "other"
        }
    }

    private fun mergeLinesIntoParagraphs(lines: List<OcrBlock>, screenH: Int): List<OcrBlock> {
        if (lines.size <= 1) return lines
        val sorted = lines.sortedWith(compareBy({ it.screenRect.top }, { it.screenRect.left }))
        val used = BooleanArray(sorted.size)
        val merged = ArrayList<OcrBlock>(sorted.size)
        for (i in sorted.indices) {
            if (used[i]) continue
            used[i] = true
            var curRect = Rect(sorted[i].screenRect)
            val parts = ArrayList<String>().apply { add(sorted[i].text) }
            val script = scriptOf(sorted[i].text)
            var avgH = sorted[i].screenRect.height().coerceAtLeast(12)

            var grew = true
            while (grew) {
                grew = false
                for (j in sorted.indices) {
                    if (used[j]) continue
                    val cand = sorted[j]
                    if (scriptOf(cand.text) != script) continue
                    val cr = cand.screenRect
                    val ch = cr.height().coerceAtLeast(12)
                    val hRatio = minOf(avgH, ch).toFloat() / maxOf(avgH, ch).toFloat()
                    val isDisplayHeading = maxOf(avgH, ch) >= 34
                    if (hRatio < (if (isDisplayHeading) 0.42f else 0.58f)) continue
                    val vGap = cr.top - curRect.bottom
                    val maxGapFactor = if (isDisplayHeading) 1.55f else 0.90f
                    if (vGap < -minOf(avgH, ch) * 0.45f || vGap > maxOf(avgH, ch) * maxGapFactor) continue
                    val overlapX = minOf(curRect.right, cr.right) - maxOf(curRect.left, cr.left)
                    val minW = minOf(curRect.width(), cr.width()).coerceAtLeast(1)
                    val maxW = maxOf(curRect.width(), cr.width()).coerceAtLeast(1)
                    val aligned = overlapX >= minW * 0.25f || abs(curRect.centerX() - cr.centerX()) <= maxW * 0.42f
                    if (!aligned) continue
                    val nextH = maxOf(curRect.bottom, cr.bottom) - minOf(curRect.top, cr.top)
                    if (nextH > (screenH * 0.42f).toInt()) continue
                    curRect.union(cr)
                    parts.add(cand.text)
                    avgH = (avgH + ch) / 2
                    used[j] = true
                    grew = true
                }
            }
            merged.add(OcrBlock(text = parts.joinToString(" "), screenRect = curRect))
        }
        return merged
    }

    suspend fun recognizeLines(
        ctx: Context,
        bitmap: Bitmap,
        screenW: Int,
        screenH: Int,
    ): List<OcrBlock> = withContext(Dispatchers.Default) {
        val bw = bitmap.width
        val bh = bitmap.height
        if (bw <= 0 || bh <= 0) return@withContext emptyList()
        val scaleX = screenW.toFloat() / bw.toFloat()
        val scaleY = screenH.toFloat() / bh.toFloat()
        val input = InputImage.fromBitmap(bitmap, 0)

        val my = AppPrefs.myLang.value
        val partner = AppPrefs.partnerLang.value
        val wantDev = my == "hi" || partner == "hi" || my == "mr" || partner == "mr" || partner == "auto"
        val wantBn = my == "bn" || partner == "bn" || partner == "auto"

        val (mlRaw, bnLines) = coroutineScope {
            val mlJobs = mutableListOf(
                async { runCatching { latinClient.process(input).awaitOcrTask() }.getOrNull() },
            )
            if (wantDev) {
                mlJobs.add(async { runCatching { devanagariClient.process(input).awaitOcrTask() }.getOrNull() })
            }
            val bnJob = if (wantBn) {
                async(Dispatchers.IO) {
                    recognizeBengaliWithTesseract(ctx.applicationContext, bitmap, screenW, screenH)
                }
            } else null
            Pair(mlJobs.awaitAll().filterNotNull(), bnJob?.await().orEmpty())
        }

        val combined = ArrayList<OcrBlock>(bnLines.size + 16)
        // Prefer real Bengali Tesseract lines over garbled Devanagari/Latin misreads!
        combined.addAll(bnLines)

        for (vision in mlRaw) {
            for (block in vision.textBlocks) {
                for (line in block.lines) {
                    val txt = line.text.trim()
                    val box = line.boundingBox ?: continue
                    if (txt.length < 2 || TranslateEngine.isNoiseText(txt)) continue
                    val mapped = Rect(
                        (box.left * scaleX).toInt().coerceIn(0, screenW),
                        (box.top * scaleY).toInt().coerceIn(0, screenH),
                        (box.right * scaleX).toInt().coerceIn(0, screenW),
                        (box.bottom * scaleY).toInt().coerceIn(0, screenH),
                    )
                    if (mapped.width() < 24 || mapped.height() < 12) continue
                    if (mapped.top < (screenH * 0.045f).toInt()) continue
                    val dup = combined.any { existing ->
                        val l = maxOf(existing.screenRect.left, mapped.left)
                        val t = maxOf(existing.screenRect.top, mapped.top)
                        val r = minOf(existing.screenRect.right, mapped.right)
                        val b = minOf(existing.screenRect.bottom, mapped.bottom)
                        if (r <= l || b <= t) false
                        else {
                            val inter = (r - l).toFloat() * (b - t).toFloat()
                            val smaller = minOf(
                                existing.screenRect.width().toFloat() * existing.screenRect.height().toFloat(),
                                mapped.width().toFloat() * mapped.height().toFloat(),
                            )
                            smaller > 0f && inter / smaller > 0.35f
                        }
                    }
                    if (!dup) combined.add(OcrBlock(text = txt, screenRect = mapped))
                }
            }
        }
        mergeLinesIntoParagraphs(combined, screenH)
    }
}

private suspend fun <T> Task<T>.awaitOcrTask(): T = suspendCancellableCoroutine { cont ->
    addOnSuccessListener { result ->
        if (cont.isActive) cont.resume(result)
    }
    addOnFailureListener { exc ->
        if (cont.isActive) cont.resumeWithException(exc)
    }
    addOnCanceledListener {
        cont.cancel()
    }
}
