package ayx.translate

import android.graphics.Bitmap
import android.graphics.Rect
import com.google.android.gms.tasks.Task
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.devanagari.DevanagariTextRecognizerOptions
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

data class OcrBlock(
    val text: String,
    val screenRect: Rect,
)

/**
 * Lite unbundled Google Play Services ML Kit OCR engine for text inside images & video frames.
 * Adds only ~0.3 MB to the APK (models download dynamically via Play Services on first use).
 * Supports Latin (EN/ES/FR/etc.) and Devanagari (HI/MR/NE/SA) inside images & videos.
 */
object OcrEngine {
    private val latinClient by lazy {
        TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
    }
    private val devanagariClient by lazy {
        TextRecognition.getClient(DevanagariTextRecognizerOptions.Builder().build())
    }

    suspend fun recognizeLines(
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

        val raw = coroutineScope {
            val wantDev = AppPrefs.myLang.value == "hi" || AppPrefs.partnerLang.value == "hi" ||
                AppPrefs.myLang.value == "mr" || AppPrefs.partnerLang.value == "mr" ||
                AppPrefs.partnerLang.value == "auto"
            val jobs = mutableListOf(
                async {
                    runCatching { latinClient.process(input).awaitOcrTask() }.getOrNull()
                },
            )
            if (wantDev) {
                jobs.add(
                    async {
                        runCatching { devanagariClient.process(input).awaitOcrTask() }.getOrNull()
                    },
                )
            }
            jobs.awaitAll().filterNotNull()
        }

        val out = ArrayList<OcrBlock>()
        for (vision in raw) {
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
                    // Skip status bar clock/battery noise
                    if (mapped.top < (screenH * 0.035f).toInt()) continue
                    val dup = out.any { existing ->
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
                            smaller > 0f && inter / smaller > 0.55f
                        }
                    }
                    if (!dup) out.add(OcrBlock(text = txt, screenRect = mapped))
                }
            }
        }
        out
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
