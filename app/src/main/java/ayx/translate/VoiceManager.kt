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
import com.k2fsa.sherpa.onnx.OfflineTtsKokoroModelConfig
import com.k2fsa.sherpa.onnx.OfflineTtsModelConfig
import com.k2fsa.sherpa.onnx.OfflineTtsVitsModelConfig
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
 * Dual TTS Engine (strictly separated in UI):
 * 1. Google Default TTS (0 MB extra, built-in device engine, speaks ALL device languages).
 * 2. HD Studio Human Voice Pack (~437 MB total FP32 from k2-fsa/sherpa-onnx, v1.12.40 + espeak-ng):
 *    - Core Pack: Kokoro v1.0 FP32 (334 MB, 53 studio neural voices across 8 languages:
 *      EN, HI, ES, FR, IT, JA, PT, ZH with crisp Male & Female profiles).
 *    - Bengali Add-on: Coqui VITS BN FP32 (103 MB, native Bengali female voice).
 *    Auto-falls back to Google TTS for languages outside downloaded packs (e.g. AR, RU, DE, TA, TE, UR).
 */
object VoiceManager {
    const val KOKORO_MODEL_ID = "kokoro_v1_0"
    const val KOKORO_SIZE_MB = 334
    private const val KOKORO_URL =
        "https://github.com/k2-fsa/sherpa-onnx/releases/download/tts-models/kokoro-multi-lang-v1_0.tar.bz2"

    const val BN_MODEL_ID = "coqui_bn_female"
    const val BN_SIZE_MB = 103
    private const val BN_URL =
        "https://github.com/k2-fsa/sherpa-onnx/releases/download/tts-models/vits-coqui-bn-custom_female.tar.bz2"

    // Exact 8 languages supported by Kokoro v1.0 (verified against k2-fsa/sherpa-onnx v1.12.40 speaker table).
    val kokoroLangs = setOf("en", "hi", "es", "fr", "it", "ja", "pt", "zh")
    val supportedLangs = kokoroLangs + "bn"

    // Exact speaker IDs (generate_voices_bin.py in sherpa-onnx v1.12.40) + espeak-ng voice tag.
    private data class KokoroVoiceProfile(val espeakLang: String, val femaleSid: Int, val maleSid: Int)

    private val kokoroProfiles = mapOf(
        "en" to KokoroVoiceProfile("en-us", femaleSid = 3, maleSid = 11),  // af_heart / am_adam
        "es" to KokoroVoiceProfile("es", femaleSid = 28, maleSid = 29),    // ef_dora / em_alex
        "fr" to KokoroVoiceProfile("fr-fr", femaleSid = 30, maleSid = 30), // ff_siwis
        "hi" to KokoroVoiceProfile("hi", femaleSid = 31, maleSid = 33),    // hf_alpha / hm_omega
        "it" to KokoroVoiceProfile("it", femaleSid = 35, maleSid = 36),    // if_sara / im_nicola
        "ja" to KokoroVoiceProfile("ja", femaleSid = 37, maleSid = 41),    // jf_alpha / jm_kumo
        "pt" to KokoroVoiceProfile("pt-br", femaleSid = 42, maleSid = 43), // pf_dora / pm_alex
        "zh" to KokoroVoiceProfile("cmn", femaleSid = 47, maleSid = 50),   // zf_xiaoxiao / zm_yunxi
    )

    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private var sysTts: TextToSpeech? = null
    @Volatile private var sysReady = false
    @Volatile private var kokoroTts: OfflineTts? = null
    @Volatile private var bnTts: OfflineTts? = null
    @Volatile private var activeTrack: AudioTrack? = null
    @Volatile private var onDoneCallback: (() -> Unit)? = null

    // Cache synthesized PCM clips (up to ~6 MB total) so repeat playback is 0ms.
    private val pcmCache = object : LruCache<String, Pair<Int, ShortArray>>(3 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Pair<Int, ShortArray>): Int = value.second.size
    }

    val globalReady = mutableStateOf(false)
    val bnReady = mutableStateOf(false)
    val downloadProgress = mutableFloatStateOf(-1f)
    val bnDownloadProgress = mutableFloatStateOf(-1f)
    val downloadError = mutableStateOf("")
    val speakingText = mutableStateOf("")
    val legacySizeMb = mutableStateOf(0)

    private fun voicesRoot(ctx: Context): File = File(ctx.filesDir, "voices").apply { if (!exists()) mkdirs() }
    private fun kokoroDir(ctx: Context): File = File(voicesRoot(ctx), KOKORO_MODEL_ID)
    private fun bnDir(ctx: Context): File = File(voicesRoot(ctx), BN_MODEL_ID)

    private data class KokoroFiles(
        val model: File,
        val voices: File,
        val tokens: File,
        val espeakDir: File,
        val lexicons: String,
        val ruleFsts: String,
    )

    private data class BnFiles(
        val model: File,
        val tokens: File,
    )

    private fun locateKokoroFiles(dir: File): KokoroFiles? {
        if (!dir.isDirectory) return null
        val files = dir.walkTopDown().filter { it.isFile }.toList()
        val model = files.firstOrNull { it.name == "model.onnx" } ?: return null
        val voices = files.firstOrNull { it.name == "voices.bin" } ?: return null
        val tokens = files.firstOrNull { it.name == "tokens.txt" } ?: return null
        val espeakDir = dir.walkTopDown().firstOrNull { it.isDirectory && it.name == "espeak-ng-data" } ?: return null
        val lexList = listOfNotNull(
            files.firstOrNull { it.name == "lexicon-us-en.txt" }?.absolutePath,
            files.firstOrNull { it.name == "lexicon-zh.txt" }?.absolutePath,
        )
        val fsts = listOf("date-zh.fst", "number-zh.fst", "phone-zh.fst")
            .mapNotNull { n -> files.firstOrNull { it.name == n }?.absolutePath }
        return KokoroFiles(
            model = model,
            voices = voices,
            tokens = tokens,
            espeakDir = espeakDir,
            lexicons = lexList.joinToString(","),
            ruleFsts = fsts.joinToString(","),
        )
    }

    private fun locateBnFiles(dir: File): BnFiles? {
        if (!dir.isDirectory) return null
        val files = dir.walkTopDown().filter { it.isFile }.toList()
        val model = files.firstOrNull { it.name == "model.onnx" } ?: return null
        val tokens = files.firstOrNull { it.name == "tokens.txt" } ?: return null
        return BnFiles(model = model, tokens = tokens)
    }

    private fun dirBytes(f: File): Long {
        if (!f.exists()) return 0L
        if (f.isFile) return f.length()
        return f.listFiles()?.sumOf { dirBytes(it) } ?: 0L
    }

    fun refreshDownloaded(ctx: Context) {
        val kReady = locateKokoroFiles(kokoroDir(ctx)) != null
        val bReady = locateBnFiles(bnDir(ctx)) != null
        globalReady.value = kReady
        bnReady.value = bReady
        val legacyBytes = voicesRoot(ctx).listFiles()
            ?.filter { it.name != KOKORO_MODEL_ID && it.name != BN_MODEL_ID }
            ?.sumOf { dirBytes(it) } ?: 0L
        legacySizeMb.value = (legacyBytes / (1024L * 1024L)).toInt()
        if (kReady && AppPrefs.voiceEngine.value == "neural" && kokoroTts == null) {
            scope.launch { runCatching { getOrLoadKokoro(ctx.applicationContext) } }
        }
        if (bReady && AppPrefs.voiceEngine.value == "neural" && bnTts == null) {
            scope.launch { runCatching { getOrLoadBn(ctx.applicationContext) } }
        }
    }

    fun cleanLegacyPacks(ctx: Context): Int {
        val before = legacySizeMb.value
        voicesRoot(ctx).listFiles()
            ?.filter { it.name != KOKORO_MODEL_ID && it.name != BN_MODEL_ID }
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
        forceEngine: String? = null,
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
        val mode = forceEngine ?: AppPrefs.voiceEngine.value
        speakingText.value = clean
        onDoneCallback = onDone

        val useBn = mode == "neural" && norm == "bn" && bnReady.value
        val useKokoro = mode == "neural" && norm in kokoroLangs && globalReady.value

        if (useBn || useKokoro) {
            scope.launch {
                val ok = runCatching {
                    if (useBn) speakWithBn(ctx.applicationContext, clean)
                    else speakWithKokoro(ctx.applicationContext, clean, norm)
                }.getOrDefault(false)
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

    private fun getOrLoadKokoro(ctx: Context): OfflineTts? = synchronized(this) {
        kokoroTts?.let { return@synchronized it }
        val files = locateKokoroFiles(kokoroDir(ctx)) ?: return@synchronized null
        val threads = Runtime.getRuntime().availableProcessors().coerceIn(4, 6)
        val cfg = OfflineTtsConfig(
            model = OfflineTtsModelConfig(
                kokoro = OfflineTtsKokoroModelConfig(
                    model = files.model.absolutePath,
                    voices = files.voices.absolutePath,
                    tokens = files.tokens.absolutePath,
                    dataDir = files.espeakDir.absolutePath,
                    lexicon = files.lexicons,
                    lang = "en-us",
                    lengthScale = 1.0f,
                ),
                numThreads = threads,
                debug = false,
                provider = "cpu",
            ),
            ruleFsts = files.ruleFsts,
            maxNumSentences = 1,
            silenceScale = 0.2f,
        )
        OfflineTts(assetManager = null, config = cfg).also { kokoroTts = it }
    }

    private fun getOrLoadBn(ctx: Context): OfflineTts? = synchronized(this) {
        bnTts?.let { return@synchronized it }
        val files = locateBnFiles(bnDir(ctx)) ?: return@synchronized null
        val threads = Runtime.getRuntime().availableProcessors().coerceIn(3, 4)
        val cfg = OfflineTtsConfig(
            model = OfflineTtsModelConfig(
                vits = OfflineTtsVitsModelConfig(
                    model = files.model.absolutePath,
                    tokens = files.tokens.absolutePath,
                    lengthScale = 1.0f,
                ),
                numThreads = threads,
                debug = false,
                provider = "cpu",
            ),
            maxNumSentences = 1,
        )
        OfflineTts(assetManager = null, config = cfg).also { bnTts = it }
    }

    private fun speakWithKokoro(ctx: Context, text: String, normLang: String): Boolean {
        val profile = kokoroProfiles[normLang] ?: return false
        val speed = AppPrefs.voiceSpeed.floatValue.coerceIn(0.6f, 1.6f)
        val sid = if (AppPrefs.voiceGender.value == "male") profile.maleSid else profile.femaleSid
        val cacheKey = "k|$normLang|$sid|${"%.1f".format(speed)}|$text"
        pcmCache.get(cacheKey)?.let { return playPcmBlocking(text, it.first, it.second) }

        val engine = getOrLoadKokoro(ctx) ?: return false
        val sr = engine.sampleRate().takeIf { it > 0 } ?: 24000
        val track = createStreamTrack(sr)
        activeTrack = track
        val collected = ArrayList<Short>()
        var totalFrames = 0
        var started = false
        try {
            // Clause-level streaming avoids sherpa-onnx JNI lambda callback (which crashes under R8!)
            // while still starting audio playback as soon as the first clause finishes synthesizing.
            val clauses = splitClauses(text)
            for (clause in clauses) {
                if (speakingText.value != text) return true
                val genCfg = GenerationConfig(
                    silenceScale = 0.18f,
                    speed = speed,
                    sid = sid,
                    extra = mapOf("lang" to profile.espeakLang),
                )
                val audio = engine.generateWithConfig(text = clause, config = genCfg)
                val chunk = audio.samples
                if (speakingText.value != text) return true
                if (chunk.isNotEmpty()) {
                    val buf = ShortArray(chunk.size) { i ->
                        (chunk[i].coerceIn(-1f, 1f) * 32767f).toInt().toShort()
                    }
                    if (!started) {
                        runCatching { track.play() }
                        started = true
                    }
                    runCatching { track.write(buf, 0, buf.size) }
                    totalFrames += buf.size
                    if (collected.size + buf.size <= 300_000) {
                        for (s in buf) collected.add(s)
                    }
                }
            }
            if (collected.isEmpty()) return false
            if (collected.size <= 300_000) {
                pcmCache.put(cacheKey, sr to collected.toShortArray())
            }
            if (started && totalFrames > 0) {
                val deadline = System.currentTimeMillis() + (totalFrames * 1000L / sr) + 300L
                while (speakingText.value == text && System.currentTimeMillis() < deadline) {
                    val head = runCatching { track.playbackHeadPosition }.getOrDefault(totalFrames)
                    if (head >= totalFrames) break
                    Thread.sleep(40L)
                }
            }
            return true
        } finally {
            runCatching {
                if (started) track.stop()
                track.release()
            }
            if (activeTrack === track) activeTrack = null
        }
    }

    private fun splitClauses(text: String): List<String> {
        val raw = text.trim()
        if (raw.length <= 48) return listOf(raw)
        val parts = raw.split(Regex("""(?<=[।.,!?;:])\s+"""))
            .map { it.trim() }
            .filter { it.isNotEmpty() }
        return if (parts.isNotEmpty()) parts else listOf(raw)
    }

    private fun createStreamTrack(sr: Int): AudioTrack {
        val minBuf = AudioTrack.getMinBufferSize(sr, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT)
            .coerceAtLeast(sr / 4)
        return AudioTrack.Builder()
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
            .setTransferMode(AudioTrack.MODE_STREAM)
            .build()
    }

    private fun speakWithBn(ctx: Context, text: String): Boolean {
        val speed = AppPrefs.voiceSpeed.floatValue.coerceIn(0.6f, 1.6f)
        val cacheKey = "bn|${"%.1f".format(speed)}|$text"
        val cached = pcmCache.get(cacheKey)
        val sr: Int
        val pcm: ShortArray
        if (cached != null) {
            sr = cached.first
            pcm = cached.second
        } else {
            val engine = getOrLoadBn(ctx) ?: return false
            val audio = engine.generate(text = text, sid = 0, speed = speed)
            val samples = audio.samples
            sr = audio.sampleRate
            if (samples.isEmpty() || sr <= 0) return false
            pcm = ShortArray(samples.size) { i ->
                (samples[i].coerceIn(-1f, 1f) * 32767f).toInt().toShort()
            }
            if (pcm.size <= 300_000) pcmCache.put(cacheKey, sr to pcm)
        }
        return playPcmBlocking(text, sr, pcm)
    }

    private fun playPcmBlocking(text: String, sr: Int, pcm: ShortArray): Boolean {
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

    fun downloadKokoroModel(ctx: Context, onResult: (Boolean, String) -> Unit = { _, _ -> }) {
        val appCtx = ctx.applicationContext
        if (downloadProgress.floatValue >= 0f) return
        downloadError.value = ""
        downloadProgress.floatValue = 0.02f
        scope.launch {
            val tarTmp = File(appCtx.cacheDir, "kokoro_v1_0.tar.bz2")
            try {
                downloadFile(KOKORO_URL, tarTmp) { frac ->
                    downloadProgress.floatValue = 0.02f + frac * 0.84f
                }
                val target = kokoroDir(appCtx)
                if (target.exists()) target.deleteRecursively()
                target.mkdirs()
                downloadProgress.floatValue = 0.88f
                extractTarBz2Safe(tarTmp, target)
                tarTmp.delete()
                if (locateKokoroFiles(target) == null) {
                    target.deleteRecursively()
                    throw IllegalStateException("Kokoro voice archive incomplete")
                }
                downloadProgress.floatValue = 0.96f
                runCatching { getOrLoadKokoro(appCtx) }
                withContext(Dispatchers.Main) {
                    downloadProgress.floatValue = -1f
                    refreshDownloaded(appCtx)
                    AppPrefs.setVoiceEngine("neural")
                    onResult(true, "Studio Voice Pack ready (Male + Female · 8 langs)")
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

    fun deleteKokoroModel(ctx: Context) {
        synchronized(this) {
            runCatching { kokoroTts?.release() }
            kokoroTts = null
        }
        pcmCache.evictAll()
        runCatching { kokoroDir(ctx).deleteRecursively() }
        refreshDownloaded(ctx)
    }

    fun downloadBnModel(ctx: Context, onResult: (Boolean, String) -> Unit = { _, _ -> }) {
        val appCtx = ctx.applicationContext
        if (bnDownloadProgress.floatValue >= 0f) return
        downloadError.value = ""
        bnDownloadProgress.floatValue = 0.02f
        scope.launch {
            val tarTmp = File(appCtx.cacheDir, "coqui_bn.tar.bz2")
            try {
                downloadFile(BN_URL, tarTmp) { frac ->
                    bnDownloadProgress.floatValue = 0.02f + frac * 0.86f
                }
                val target = bnDir(appCtx)
                if (target.exists()) target.deleteRecursively()
                target.mkdirs()
                bnDownloadProgress.floatValue = 0.90f
                extractTarBz2Safe(tarTmp, target)
                tarTmp.delete()
                if (locateBnFiles(target) == null) {
                    target.deleteRecursively()
                    throw IllegalStateException("Bengali voice archive incomplete")
                }
                bnDownloadProgress.floatValue = 0.97f
                runCatching { getOrLoadBn(appCtx) }
                withContext(Dispatchers.Main) {
                    bnDownloadProgress.floatValue = -1f
                    refreshDownloaded(appCtx)
                    AppPrefs.setVoiceEngine("neural")
                    onResult(true, "Bengali HD Voice ready")
                }
            } catch (e: Exception) {
                tarTmp.delete()
                withContext(Dispatchers.Main) {
                    bnDownloadProgress.floatValue = -1f
                    val msg = e.message ?: "Download failed"
                    downloadError.value = msg
                    onResult(false, msg)
                }
            }
        }
    }

    fun deleteBnModel(ctx: Context) {
        synchronized(this) {
            runCatching { bnTts?.release() }
            bnTts = null
        }
        pcmCache.evictAll()
        runCatching { bnDir(ctx).deleteRecursively() }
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
                        val buf = ByteArray(256 * 1024)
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
                        val buf = ByteArray(256 * 1024)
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
            runCatching { kokoroTts?.release() }
            kokoroTts = null
            runCatching { bnTts?.release() }
            bnTts = null
        }
    }
}
