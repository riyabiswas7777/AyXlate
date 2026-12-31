package ayx.translate

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.util.LruCache
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import com.k2fsa.sherpa.onnx.GenerationConfig
import com.k2fsa.sherpa.onnx.OfflineTts
import com.k2fsa.sherpa.onnx.OfflineTtsConfig
import com.k2fsa.sherpa.onnx.OfflineTtsModelConfig
import com.k2fsa.sherpa.onnx.OfflineTtsSupertonicModelConfig
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorInputStream
import java.io.BufferedInputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale

/**
 * Lite Dual Global TTS Engine:
 * 1. Google Default TTS (0 MB, device built-in, speaks ALL device languages).
 * 2. Supertonic 3 Global Human Voice (single 123 MB download from k2-fsa/sherpa-onnx,
 *    built-in Female [F1, sid=0] & Male [M1, sid=5] across 31 global languages —
 *    zero per-language downloads, zero espeak zip, PCM cache for 0ms repeat play).
 * Seamlessly falls back to Google Default TTS for languages outside Supertonic 3
 * (e.g. Bengali, Chinese, Tamil, Telugu, Urdu) or before the model is downloaded.
 */
object VoiceManager {
    const val GLOBAL_MODEL_ID = "supertonic3"
    const val GLOBAL_MODEL_SIZE_MB = 123
    private const val GLOBAL_MODEL_URL =
        "https://github.com/k2-fsa/sherpa-onnx/releases/download/tts-models/sherpa-onnx-supertonic-3-tts-int8-2026-05-11.tar.bz2"

    // Exact 31 languages supported by Supertonic 3 in sherpa-onnx v2.0.4.
    val supportedLangs = setOf(
        "en", "ko", "ja", "ar", "bg", "cs", "da", "de", "el", "es", "et",
        "fi", "fr", "hi", "hr", "hu", "id", "it", "lt", "lv", "nl", "pl",
        "pt", "ro", "ru", "sk", "sl", "sv", "tr", "uk", "vi",
    )

    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private var sysTts: TextToSpeech? = null
    @Volatile private var sysReady = false
    @Volatile private var neuralTts: OfflineTts? = null
    @Volatile private var activeTrack: AudioTrack? = null
    @Volatile private var onDoneCallback: (() -> Unit)? = null

    // Cache synthesized PCM clips (up to 4 MB total) so re-playing the same line is 0ms!
    private val pcmCache = object : LruCache<String, Pair<Int, ShortArray>>(2 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Pair<Int, ShortArray>): Int = value.second.size
    }

    val globalReady = mutableStateOf(false)
    val downloadProgress = mutableFloatStateOf(-1f) // <0 = idle, 0..1 = downloading
    val downloadError = mutableStateOf("")
    val speakingText = mutableStateOf("")
    val legacySizeMb = mutableStateOf(0)

    private fun voicesRoot(ctx: Context): File = File(ctx.filesDir, "voices").apply { if (!exists()) mkdirs() }
    private fun globalDir(ctx: Context): File = File(voicesRoot(ctx), GLOBAL_MODEL_ID)

    private data class SupertonicFiles(
        val durationPredictor: File,
        val textEncoder: File,
        val vectorEstimator: File,
        val vocoder: File,
        val ttsJson: File,
        val unicodeIndexer: File,
        val voiceStyle: File,
    )

    private fun locateFiles(dir: File): SupertonicFiles? {
        if (!dir.isDirectory) return null
        val files = dir.walkTopDown().filter { it.isFile }.toList()
        fun find(name: String): File? = files.firstOrNull { it.name == name }
        val dp = find("duration_predictor.int8.onnx") ?: find("duration_predictor.onnx") ?: return null
        val te = find("text_encoder.int8.onnx") ?: find("text_encoder.onnx") ?: return null
        val ve = find("vector_estimator.int8.onnx") ?: find("vector_estimator.onnx") ?: return null
        val vo = find("vocoder.int8.onnx") ?: find("vocoder.onnx") ?: return null
        val tj = find("tts.json") ?: return null
        val ui = find("unicode_indexer.bin") ?: return null
        val vs = find("voice.bin") ?: return null
        return SupertonicFiles(dp, te, ve, vo, tj, ui, vs)
    }

    private fun dirBytes(f: File): Long {
        if (!f.exists()) return 0L
        if (f.isFile) return f.length()
        return f.listFiles()?.sumOf { dirBytes(it) } ?: 0L
    }

    fun refreshDownloaded(ctx: Context) {
        val ready = locateFiles(globalDir(ctx)) != null
        globalReady.value = ready
        val legacyBytes = voicesRoot(ctx).listFiles()
            ?.filter { it.name != GLOBAL_MODEL_ID }
            ?.sumOf { dirBytes(it) } ?: 0L
        legacySizeMb.value = (legacyBytes / (1024L * 1024L)).toInt()
        if (ready && AppPrefs.voiceEngine.value == "neural" && neuralTts == null) {
            scope.launch { runCatching { getOrLoadEngine(ctx.applicationContext) } }
        }
    }

    fun cleanLegacyPacks(ctx: Context): Int {
        val before = legacySizeMb.value
        voicesRoot(ctx).listFiles()
            ?.filter { it.name != GLOBAL_MODEL_ID }
            ?.forEach { runCatching { it.deleteRecursively() } }
        refreshDownloaded(ctx)
        return before
    }

    fun downloadedSizeMb(ctx: Context): Int = (dirBytes(voicesRoot(ctx)) / (1024L * 1024L)).toInt()

    fun isSpeaking(text: String): Boolean = speakingText.value.isNotEmpty() && speakingText.value == text

    fun ensureSystemTts(ctx: Context, onReady: (() -> Unit)? = null) {
        if (sysTts != null && sysReady) {
            onReady?.invoke()
            return
        }
        if (sysTts == null) {
            sysTts = TextToSpeech(ctx.applicationContext) { status ->
                sysReady = status == TextToSpeech.SUCCESS
                sysTts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                    override fun onStart(utteranceId: String?) {}
                    override fun onDone(utteranceId: String?) {
                        speakingText.value = ""
                        val cb = onDoneCallback
                        onDoneCallback = null
                        cb?.invoke()
                    }
                    @Deprecated("Deprecated in Java")
                    override fun onError(utteranceId: String?) {
                        speakingText.value = ""
                        val cb = onDoneCallback
                        onDoneCallback = null
                        cb?.invoke()
                    }
                })
                if (sysReady) onReady?.invoke()
            }
        }
    }

    fun stop() {
        speakingText.value = ""
        val cb = onDoneCallback
        onDoneCallback = null
        cb?.invoke()
        runCatching { sysTts?.stop() }
        runCatching {
            activeTrack?.pause()
            activeTrack?.flush()
            activeTrack?.release()
        }
        activeTrack = null
    }

    fun speak(
        ctx: Context,
        text: String,
        langCode: String = AppPrefs.myLang.value,
        onDone: (() -> Unit)? = null,
    ) {
        val clean = text.trim()
        if (clean.isEmpty()) return
        if (isSpeaking(clean)) {
            stop()
            onDone?.invoke()
            return
        }
        stop()
        val norm = langCode.lowercase().substringBefore("-").substringBefore("_")
        speakingText.value = clean
        onDoneCallback = onDone

        val wantNeural = AppPrefs.voiceEngine.value == "neural" && globalReady.value && norm in supportedLangs
        if (wantNeural) {
            scope.launch {
                val ok = runCatching { speakWithSupertonic(ctx.applicationContext, clean, norm) }.getOrDefault(false)
                if (!ok) {
                    withContext(Dispatchers.Main) { speakWithGoogle(ctx.applicationContext, clean, norm) }
                } else {
                    if (speakingText.value == clean) speakingText.value = ""
                    val cb = onDoneCallback
                    if (cb === onDone) onDoneCallback = null
                    withContext(Dispatchers.Main) { cb?.invoke() }
                }
            }
        } else {
            speakWithGoogle(ctx.applicationContext, clean, norm)
        }
    }

    private fun speakWithGoogle(ctx: Context, text: String, langCode: String) {
        val action = {
            runCatching {
                val tts = sysTts ?: return@runCatching
                tts.language = Locale.forLanguageTag(langCode)
                tts.setSpeechRate(AppPrefs.voiceSpeed.floatValue.coerceIn(0.6f, 1.6f))
                tts.speak(text, TextToSpeech.QUEUE_FLUSH, null, "st_${System.currentTimeMillis()}")
            }.onFailure {
                speakingText.value = ""
                val cb = onDoneCallback
                onDoneCallback = null
                cb?.invoke()
            }
        }
        if (sysTts != null && sysReady) action() else ensureSystemTts(ctx) { action() }
    }

    private fun getOrLoadEngine(ctx: Context): OfflineTts? = synchronized(this) {
        neuralTts?.let { return@synchronized it }
        val files = locateFiles(globalDir(ctx)) ?: return@synchronized null
        val cfg = OfflineTtsConfig(
            model = OfflineTtsModelConfig(
                supertonic = OfflineTtsSupertonicModelConfig(
                    durationPredictor = files.durationPredictor.absolutePath,
                    textEncoder = files.textEncoder.absolutePath,
                    vectorEstimator = files.vectorEstimator.absolutePath,
                    vocoder = files.vocoder.absolutePath,
                    ttsJson = files.ttsJson.absolutePath,
                    unicodeIndexer = files.unicodeIndexer.absolutePath,
                    voiceStyle = files.voiceStyle.absolutePath,
                ),
                numThreads = 3,
                debug = false,
                provider = "cpu",
            ),
            maxNumSentences = 1,
        )
        OfflineTts(assetManager = null, config = cfg).also { neuralTts = it }
    }

    private fun speakWithSupertonic(ctx: Context, text: String, normLang: String): Boolean {
        val speed = AppPrefs.voiceSpeed.floatValue.coerceIn(0.6f, 1.6f)
        val sid = if (AppPrefs.voiceGender.value == "male") 5 else 0 // F1=0, M1=5
        val cacheKey = "$normLang|$sid|${"%.1f".format(speed)}|$text"
        val cached = pcmCache.get(cacheKey)
        val sr: Int
        val pcm: ShortArray
        if (cached != null) {
            sr = cached.first
            pcm = cached.second
        } else {
            val engine = getOrLoadEngine(ctx) ?: return false
            val genCfg = GenerationConfig(
                silenceScale = 0.15f,
                speed = speed,
                sid = sid,
                numSteps = 4, // ultra-fast on-device synthesis
                extra = mapOf("lang" to normLang),
            )
            val audio = engine.generateWithConfig(text = text, config = genCfg)
            val samples = audio.samples
            sr = audio.sampleRate
            if (samples.isEmpty() || sr <= 0) return false
            pcm = ShortArray(samples.size) { i ->
                (samples[i].coerceIn(-1f, 1f) * 32767f).toInt().toShort()
            }
            if (pcm.size <= 240_000) pcmCache.put(cacheKey, sr to pcm)
        }
        if (speakingText.value != text) return true

        val minBuf = AudioTrack.getMinBufferSize(sr, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT)
            .coerceAtLeast(pcm.size * 2)
        val track = AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build(),
            )
            .setAudioFormat(
                AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setSampleRate(sr)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                    .build(),
            )
            .setBufferSizeInBytes(minBuf)
            .setTransferMode(AudioTrack.MODE_STATIC)
            .build()
        activeTrack = track
        track.write(pcm, 0, pcm.size)
        track.play()
        val deadline = System.currentTimeMillis() + (pcm.size * 1000L / sr) + 120L
        while (System.currentTimeMillis() < deadline && speakingText.value == text) {
            Thread.sleep(50L)
        }
        runCatching {
            track.stop()
            track.release()
        }
        if (activeTrack === track) activeTrack = null
        return true
    }

    fun downloadGlobalModel(ctx: Context, onResult: (Boolean, String) -> Unit = { _, _ -> }) {
        val appCtx = ctx.applicationContext
        if (downloadProgress.floatValue >= 0f) return
        downloadError.value = ""
        downloadProgress.floatValue = 0.02f
        scope.launch {
            val tarTmp = File(appCtx.cacheDir, "supertonic3.tar.bz2")
            try {
                downloadFile(GLOBAL_MODEL_URL, tarTmp) { frac ->
                    downloadProgress.floatValue = 0.02f + frac * 0.86f
                }
                val target = globalDir(appCtx)
                if (target.exists()) target.deleteRecursively()
                target.mkdirs()
                downloadProgress.floatValue = 0.90f
                extractTarBz2Safe(tarTmp, target)
                tarTmp.delete()
                if (locateFiles(target) == null) {
                    target.deleteRecursively()
                    throw IllegalStateException("Voice archive incomplete")
                }
                downloadProgress.floatValue = 0.98f
                runCatching { getOrLoadEngine(appCtx) }
                withContext(Dispatchers.Main) {
                    downloadProgress.floatValue = -1f
                    refreshDownloaded(appCtx)
                    AppPrefs.setVoiceEngine("neural")
                    onResult(true, "Global Human Voice ready (Male + Female · 31 langs)")
                }
            } catch (e: Exception) {
                tarTmp.delete()
                withContext(Dispatchers.Main) {
                    downloadProgress.floatValue = -1f
                    val msg = e.message ?: "Download failed"
                    downloadError.value = msg
                    onResult(false, msg)
                }
            }
        }
    }

    fun deleteGlobalModel(ctx: Context) {
        synchronized(this) {
            runCatching { neuralTts?.release() }
            neuralTts = null
        }
        pcmCache.evictAll()
        runCatching { globalDir(ctx).deleteRecursively() }
        if (AppPrefs.voiceEngine.value == "neural") AppPrefs.setVoiceEngine("google")
        refreshDownloaded(ctx)
    }

    private fun downloadFile(urlStr: String, dest: File, onProgress: (Float) -> Unit) {
        var curUrl = urlStr
        var redirects = 0
        while (redirects < 6) {
            val conn = (URL(curUrl).openConnection() as HttpURLConnection).apply {
                connectTimeout = 15_000
                readTimeout = 30_000
                instanceFollowRedirects = true
                setRequestProperty("User-Agent", "ScreenTranslate/${BuildConfig.VERSION_NAME}")
            }
            val code = conn.responseCode
            if (code in listOf(301, 302, 303, 307, 308)) {
                curUrl = conn.getHeaderField("Location") ?: throw IllegalStateException("Redirect missing")
                conn.disconnect()
                redirects++
                continue
            }
            if (code !in 200..299) {
                conn.disconnect()
                throw IllegalStateException("HTTP $code")
            }
            val total = conn.contentLengthLong.coerceAtLeast(1L)
            var done = 0L
            try {
                conn.inputStream.use { inp ->
                    FileOutputStream(dest).use { out ->
                        val buf = ByteArray(64 * 1024)
                        while (true) {
                            val n = inp.read(buf)
                            if (n < 0) break
                            out.write(buf, 0, n)
                            done += n
                            onProgress((done.toFloat() / total.toFloat()).coerceIn(0f, 1f))
                        }
                    }
                }
            } finally {
                conn.disconnect()
            }
            return
        }
        throw IllegalStateException("Too many redirects")
    }

    private fun extractTarBz2Safe(tarBz2: File, destDir: File) {
        val base = destDir.canonicalPath + File.separator
        FileInputStream(tarBz2).use { fis ->
            BufferedInputStream(fis, 64 * 1024).use { bis ->
                BZip2CompressorInputStream(bis).use { bzis ->
                    TarArchiveInputStream(bzis).use { tis ->
                        var entry = tis.nextEntry
                        val buf = ByteArray(64 * 1024)
                        while (entry != null) {
                            val out = File(destDir, entry.name)
                            if (!out.canonicalPath.startsWith(base) && out.canonicalPath != destDir.canonicalPath) {
                                throw SecurityException("Blocked tar path")
                            }
                            if (entry.isDirectory) out.mkdirs()
                            else {
                                out.parentFile?.mkdirs()
                                FileOutputStream(out).use { fos ->
                                    var n = tis.read(buf)
                                    while (n >= 0) { fos.write(buf, 0, n); n = tis.read(buf) }
                                }
                            }
                            entry = tis.nextEntry
                        }
                    }
                }
            }
        }
    }

    fun release() {
        stop()
        pcmCache.evictAll()
        runCatching { sysTts?.shutdown() }
        sysTts = null
        sysReady = false
        synchronized(this) {
            runCatching { neuralTts?.release() }
            neuralTts = null
        }
    }
}
