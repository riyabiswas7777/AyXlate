package ayx.translate

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import com.k2fsa.sherpa.onnx.OfflineTts
import com.k2fsa.sherpa.onnx.OfflineTtsConfig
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
import java.util.zip.ZipInputStream

data class VoicePack(
    val id: String,
    val langCode: String,
    val langName: String,
    val voiceName: String,
    val gender: String,
    val sizeMb: Int,
    val archiveUrl: String,
    val needsEspeak: Boolean = true,
)

/**
 * Dual-engine TTS manager for Screen Translate:
 * 1. Google Default TTS (all device languages, zero download, selectable installed voices)
 * 2. Real Human Offline Neural Voices (Piper VITS / Coqui via sherpa-onnx v1.12.40,
 *    downloaded individually by the user on demand — up to ~500 MB full multi-language catalog)
 * Always falls back cleanly to Google Default TTS if a language's neural pack isn't downloaded yet.
 */
object VoiceManager {
    private const val ESPEAK_URL =
        "https://github.com/k2-fsa/sherpa-onnx/releases/download/tts-models/espeak-ng-data.zip"
    private const val BASE_URL =
        "https://github.com/k2-fsa/sherpa-onnx/releases/download/tts-models/"

    val catalog: List<VoicePack> = listOf(
        VoicePack("en_amy", "en", "English (US)", "Amy", "Female", 20, "${BASE_URL}vits-piper-en_US-amy-medium-int8.tar.bz2"),
        VoicePack("en_lessac", "en", "English (US)", "Lessac", "Studio", 20, "${BASE_URL}vits-piper-en_US-lessac-medium-int8.tar.bz2"),
        VoicePack("hi_priyamvada", "hi", "Hindi (IN)", "Priyamvada", "Female", 20, "${BASE_URL}vits-piper-hi_IN-priyamvada-medium-int8.tar.bz2"),
        VoicePack("hi_pratham", "hi", "Hindi (IN)", "Pratham", "Male", 20, "${BASE_URL}vits-piper-hi_IN-pratham-medium-int8.tar.bz2"),
        VoicePack("bn_female", "bn", "Bengali (BD)", "Coqui Female", "Female", 103, "${BASE_URL}vits-coqui-bn-custom_female.tar.bz2", needsEspeak = false),
        VoicePack("ar_kareem", "ar", "Arabic", "Kareem", "Male", 20, "${BASE_URL}vits-piper-ar_JO-kareem-medium-int8.tar.bz2"),
        VoicePack("es_davefx", "es", "Spanish", "Davefx", "Male", 20, "${BASE_URL}vits-piper-es_ES-davefx-medium-int8.tar.bz2"),
        VoicePack("fr_siwis", "fr", "French", "Siwis", "Female", 20, "${BASE_URL}vits-piper-fr_FR-siwis-medium-int8.tar.bz2"),
        VoicePack("de_thorsten", "de", "German", "Thorsten", "Male", 20, "${BASE_URL}vits-piper-de_DE-thorsten-medium-int8.tar.bz2"),
        VoicePack("ru_irina", "ru", "Russian", "Irina", "Female", 20, "${BASE_URL}vits-piper-ru_RU-irina-medium-int8.tar.bz2"),
        VoicePack("pt_faber", "pt", "Portuguese (BR)", "Faber", "Male", 20, "${BASE_URL}vits-piper-pt_BR-faber-medium-int8.tar.bz2"),
        VoicePack("it_riccardo", "it", "Italian", "Riccardo", "Male", 13, "${BASE_URL}vits-piper-it_IT-riccardo-x_low-int8.tar.bz2"),
        VoicePack("tr_dfki", "tr", "Turkish", "DFKI", "Male", 20, "${BASE_URL}vits-piper-tr_TR-dfki-medium-int8.tar.bz2"),
        VoicePack("id_news", "id", "Indonesian", "News TTS", "Neutral", 20, "${BASE_URL}vits-piper-id_ID-news_tts-medium-int8.tar.bz2"),
        VoicePack("vi_vais", "vi", "Vietnamese", "Vais1000", "Female", 21, "${BASE_URL}vits-piper-vi_VN-vais1000-medium-int8.tar.bz2"),
        VoicePack("zh_huayan", "zh", "Chinese", "Huayan", "Female", 64, "${BASE_URL}vits-piper-zh_CN-huayan-medium.tar.bz2"),
        VoicePack("pl_gosia", "pl", "Polish", "Gosia", "Female", 20, "${BASE_URL}vits-piper-pl_PL-gosia-medium-int8.tar.bz2"),
        VoicePack("nl_ronnie", "nl", "Dutch", "Ronnie", "Male", 20, "${BASE_URL}vits-piper-nl_NL-ronnie-medium-int8.tar.bz2"),
        VoicePack("uk_lada", "uk", "Ukrainian", "Lada", "Female", 13, "${BASE_URL}vits-piper-uk_UA-lada-x_low-int8.tar.bz2"),
    )

    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private var sysTts: TextToSpeech? = null
    @Volatile private var sysReady = false
    @Volatile private var loadedVoiceId: String = ""
    @Volatile private var neuralTts: OfflineTts? = null
    @Volatile private var activeTrack: AudioTrack? = null
    @Volatile private var appContext: Context? = null
    @Volatile private var onDoneCallback: (() -> Unit)? = null

    val downloadedIds = mutableStateListOf<String>()
    val downloadingProgress = mutableStateMapOf<String, Float>()
    val downloadError = mutableStateOf("")
    val speakingText = mutableStateOf("")
    val speechSpeed = mutableFloatStateOf(1.0f)

    private fun voicesRoot(ctx: Context): File = File(ctx.filesDir, "voices").apply { if (!exists()) mkdirs() }
    private fun espeakDir(ctx: Context): File = File(voicesRoot(ctx), "espeak-ng-data")
    private fun packDir(ctx: Context, id: String): File = File(voicesRoot(ctx), id)

    fun refreshDownloaded(ctx: Context) {
        appContext = ctx.applicationContext
        val root = voicesRoot(ctx)
        val found = catalog.filter { isPackReady(File(root, it.id)) }.map { it.id }
        downloadedIds.clear()
        downloadedIds.addAll(found)
    }

    fun downloadedSizeMb(ctx: Context): Int {
        val bytes = dirBytes(voicesRoot(ctx))
        return (bytes / (1024L * 1024L)).toInt()
    }

    private fun dirBytes(f: File): Long {
        if (!f.exists()) return 0L
        if (f.isFile) return f.length()
        return f.listFiles()?.sumOf { dirBytes(it) } ?: 0L
    }

    private fun findModelFiles(dir: File): Pair<File, File>? {
        if (!dir.isDirectory) return null
        val onnx = dir.walkTopDown().firstOrNull { it.isFile && it.name.endsWith(".onnx") } ?: return null
        val tokens = dir.walkTopDown().firstOrNull { it.isFile && it.name == "tokens.txt" } ?: return null
        return onnx to tokens
    }

    private fun isPackReady(dir: File): Boolean = findModelFiles(dir) != null

    fun ensureSystemTts(ctx: Context, onReady: (() -> Unit)? = null) {
        appContext = ctx.applicationContext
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

    fun activeVoiceForLang(langCode: String): VoicePack? {
        val norm = langCode.lowercase().substringBefore("-").substringBefore("_")
        val preferred = AppPrefs.selectedNeuralVoiceId.value
        if (preferred.isNotBlank() && downloadedIds.contains(preferred)) {
            val pack = catalog.firstOrNull { it.id == preferred }
            if (pack != null && pack.langCode == norm) return pack
        }
        return catalog.firstOrNull { it.langCode == norm && downloadedIds.contains(it.id) }
    }

    fun isSpeaking(text: String): Boolean = speakingText.value.isNotEmpty() && speakingText.value == text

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

    fun speak(ctx: Context, text: String, langCode: String = AppPrefs.myLang.value, onDone: (() -> Unit)? = null) {
        val clean = text.trim()
        if (clean.isEmpty()) return
        if (isSpeaking(clean)) {
            stop()
            onDone?.invoke()
            return
        }
        stop()
        refreshDownloaded(ctx)
        speakingText.value = clean
        onDoneCallback = onDone
        val useNeural = AppPrefs.voiceEngine.value == "neural"
        val pack = if (useNeural) activeVoiceForLang(langCode) else null
        if (pack != null) {
            scope.launch {
                val played = runCatching { speakWithNeural(ctx.applicationContext, pack, clean) }.getOrDefault(false)
                if (!played) {
                    withContext(Dispatchers.Main) { speakWithGoogle(ctx.applicationContext, clean, langCode) }
                } else {
                    if (speakingText.value == clean) speakingText.value = ""
                    val cb = onDoneCallback
                    if (cb === onDone) onDoneCallback = null
                    withContext(Dispatchers.Main) { cb?.invoke() }
                }
            }
        } else {
            speakWithGoogle(ctx.applicationContext, clean, langCode)
        }
    }

    private fun speakWithGoogle(ctx: Context, text: String, langCode: String) {
        val action = {
            runCatching {
                val tts = sysTts ?: return@runCatching
                val norm = langCode.lowercase().substringBefore("-").substringBefore("_")
                val loc = Locale.forLanguageTag(norm)
                tts.language = loc
                tts.setSpeechRate(AppPrefs.voiceSpeed.floatValue.coerceIn(0.6f, 1.6f))
                tts.speak(text, TextToSpeech.QUEUE_FLUSH, null, "st_${System.currentTimeMillis()}")
            }.onFailure { speakingText.value = "" }
        }
        if (sysTts != null && sysReady) {
            action()
        } else {
            ensureSystemTts(ctx) { action() }
        }
    }

    private fun speakWithNeural(ctx: Context, pack: VoicePack, text: String): Boolean {
        val dir = packDir(ctx, pack.id)
        val (onnx, tokens) = findModelFiles(dir) ?: return false
        val espeak = espeakDir(ctx)
        if (pack.needsEspeak && !espeak.isDirectory) return false

        val engine = synchronized(this) {
            if (loadedVoiceId != pack.id || neuralTts == null) {
                runCatching { neuralTts?.release() }
                neuralTts = null
                val vits = OfflineTtsVitsModelConfig.builder()
                    .setModel(onnx.absolutePath)
                    .setTokens(tokens.absolutePath)
                    .setDataDir(if (pack.needsEspeak) espeak.absolutePath else "")
                    .setLengthScale((1.0f / AppPrefs.voiceSpeed.floatValue.coerceIn(0.6f, 1.6f)))
                    .build()
                val model = OfflineTtsModelConfig.builder()
                    .setVits(vits)
                    .setNumThreads(2)
                    .setProvider("cpu")
                    .setDebug(false)
                    .build()
                val cfg = OfflineTtsConfig.builder()
                    .setModel(model)
                    .setMaxNumSentences(1)
                    .build()
                neuralTts = OfflineTts(cfg)
                loadedVoiceId = pack.id
            }
            neuralTts
        } ?: return false

        val speed = AppPrefs.voiceSpeed.floatValue.coerceIn(0.6f, 1.6f)
        val audio = engine.generate(text, 0, speed) ?: return false
        val samples = audio.samples
        val sr = audio.sampleRate
        if (samples == null || samples.isEmpty() || sr <= 0) return false
        if (speakingText.value != text) return true

        val pcm = ShortArray(samples.size) { i ->
            (samples[i].coerceIn(-1f, 1f) * 32767f).toInt().toShort()
        }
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
        val durMs = (pcm.size * 1000L / sr) + 120L
        val deadline = System.currentTimeMillis() + durMs
        while (System.currentTimeMillis() < deadline && speakingText.value == text) {
            Thread.sleep(60L)
        }
        runCatching {
            track.stop()
            track.release()
        }
        if (activeTrack === track) activeTrack = null
        return true
    }

    fun downloadPack(ctx: Context, pack: VoicePack, onResult: (Boolean, String) -> Unit = { _, _ -> }) {
        val appCtx = ctx.applicationContext
        if (downloadingProgress.containsKey(pack.id)) return
        downloadError.value = ""
        downloadingProgress[pack.id] = 0.02f
        scope.launch {
            try {
                // Step 1: Ensure shared espeak-ng-data.zip (~8.6 MB) exists once for all Piper voices.
                if (pack.needsEspeak && !espeakDir(appCtx).isDirectory) {
                    val zipTmp = File(appCtx.cacheDir, "espeak-ng-data.zip")
                    downloadFile(ESPEAK_URL, zipTmp) { frac ->
                        downloadingProgress[pack.id] = 0.02f + frac * 0.22f
                    }
                    unzipSafe(zipTmp, voicesRoot(appCtx))
                    zipTmp.delete()
                }
                // Step 2: Download & unpack .tar.bz2 neural voice pack.
                val tarTmp = File(appCtx.cacheDir, "${pack.id}.tar.bz2")
                downloadFile(pack.archiveUrl, tarTmp) { frac ->
                    val base = if (pack.needsEspeak) 0.25f else 0.04f
                    downloadingProgress[pack.id] = base + frac * (0.94f - base)
                }
                val target = packDir(appCtx, pack.id)
                if (target.exists()) target.deleteRecursively()
                target.mkdirs()
                extractTarBz2Safe(tarTmp, target)
                tarTmp.delete()
                if (!isPackReady(target)) {
                    target.deleteRecursively()
                    throw IllegalStateException("Voice archive incomplete")
                }
                withContext(Dispatchers.Main) {
                    downloadingProgress.remove(pack.id)
                    refreshDownloaded(appCtx)
                    AppPrefs.setVoiceEngine("neural")
                    AppPrefs.setSelectedNeuralVoiceId(pack.id)
                    onResult(true, "${pack.langName} (${pack.voiceName}) ready")
                }
            } catch (e: Exception) {
                withContext(Dispatchers.Main) {
                    downloadingProgress.remove(pack.id)
                    val msg = e.message ?: "Download failed"
                    downloadError.value = msg
                    onResult(false, msg)
                }
            }
        }
    }

    fun deletePack(ctx: Context, packId: String) {
        if (loadedVoiceId == packId) {
            synchronized(this) {
                runCatching { neuralTts?.release() }
                neuralTts = null
                loadedVoiceId = ""
            }
        }
        runCatching { packDir(ctx, packId).deleteRecursively() }
        if (AppPrefs.selectedNeuralVoiceId.value == packId) {
            AppPrefs.setSelectedNeuralVoiceId("")
        }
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
                        val buf = ByteArray(32 * 1024)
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

    private fun unzipSafe(zipFile: File, destDir: File) {
        val base = destDir.canonicalPath + File.separator
        ZipInputStream(BufferedInputStream(FileInputStream(zipFile))).use { zis ->
            var entry = zis.nextEntry
            val buf = ByteArray(32 * 1024)
            while (entry != null) {
                val out = File(destDir, entry.name)
                if (!out.canonicalPath.startsWith(base) && out.canonicalPath != destDir.canonicalPath) {
                    throw SecurityException("Blocked zip path")
                }
                if (entry.isDirectory) out.mkdirs()
                else {
                    out.parentFile?.mkdirs()
                    FileOutputStream(out).use { fos ->
                        var n = zis.read(buf)
                        while (n >= 0) { fos.write(buf, 0, n); n = zis.read(buf) }
                    }
                }
                zis.closeEntry()
                entry = zis.nextEntry
            }
        }
    }

    private fun extractTarBz2Safe(tarBz2: File, destDir: File) {
        val base = destDir.canonicalPath + File.separator
        FileInputStream(tarBz2).use { fis ->
            BufferedInputStream(fis).use { bis ->
                BZip2CompressorInputStream(bis).use { bzis ->
                    TarArchiveInputStream(bzis).use { tis ->
                        var entry = tis.nextTarEntry
                        val buf = ByteArray(32 * 1024)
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
                            entry = tis.nextTarEntry
                        }
                    }
                }
            }
        }
    }

    fun release() {
        stop()
        runCatching { sysTts?.shutdown() }
        sysTts = null
        sysReady = false
        synchronized(this) {
            runCatching { neuralTts?.release() }
            neuralTts = null
            loadedVoiceId = ""
        }
    }
}
