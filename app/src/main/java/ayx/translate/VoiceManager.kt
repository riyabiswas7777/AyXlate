package ayx.translate

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.util.LruCache
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import com.k2fsa.sherpa.onnx.GenerationConfig
import com.k2fsa.sherpa.onnx.OfflineTts
import com.k2fsa.sherpa.onnx.OfflineTtsConfig
import com.k2fsa.sherpa.onnx.OfflineTtsKokoroModelConfig
import com.k2fsa.sherpa.onnx.OfflineTtsModelConfig
import com.k2fsa.sherpa.onnx.OfflineTtsSupertonicModelConfig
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

data class ExtraVoicePack(
    val id: String,
    val langCode: String,
    val title: String,
    val subtitle: String,
    val sizeMb: Int,
    val url: String,
    val sampleText: String,
)

/**
 * Dual TTS Engine (strictly separated in UI, 100% R8/JNI-crash-safe — NO JNI lambda callbacks):
 * 1. Google Default TTS (0 MB extra, built-in device engine, speaks every device language).
 * 2. HD Human Pack (k2-fsa/sherpa-onnx v1.12.40, user chooses which packs to download):
 *    - Studio Core: Kokoro v1.0 FP32 (334 MB, 53 voices, EN/HI/ES/FR/IT/JA/PT/ZH)
 *    - Global 31-Lang: Supertonic 3 (123 MB, Male+Female across 31 global languages)
 *    - Bengali HD: Coqui VITS BN FP32 (103 MB, BN female)
 *    - Extra Regional Packs: UR, ML, FA, GU, NE, SW, KA, KK (optional per-language add-ons)
 *    Routing priority: BN -> Coqui BN; Kokoro langs -> Kokoro FP32 (falls back to Supertonic 3);
 *    Supertonic langs -> Supertonic 3; regional langs -> regional pack; anything else -> Google TTS.
 */
object VoiceManager {
    const val KOKORO_MODEL_ID = "kokoro_v1_0"
    const val KOKORO_SIZE_MB = 334
    private const val KOKORO_URL =
        "https://github.com/k2-fsa/sherpa-onnx/releases/download/tts-models/kokoro-multi-lang-v1_0.tar.bz2"

    const val SUPERTONIC_MODEL_ID = "supertonic3"
    const val SUPERTONIC_SIZE_MB = 123
    private const val SUPERTONIC_URL =
        "https://github.com/k2-fsa/sherpa-onnx/releases/download/tts-models/sherpa-onnx-supertonic-3-tts-int8-2026-05-11.tar.bz2"

    const val BN_MODEL_ID = "coqui_bn_female"
    const val BN_SIZE_MB = 103
    private const val BN_URL =
        "https://github.com/k2-fsa/sherpa-onnx/releases/download/tts-models/vits-coqui-bn-custom_female.tar.bz2"

    private const val BASE_RELEASE = "https://github.com/k2-fsa/sherpa-onnx/releases/download/tts-models/"

    val extraPacks: List<ExtraVoicePack> = listOf(
        ExtraVoicePack("vits_ur", "ur", "Urdu (UR)", "Fasih · Male · FP16", 34, "${BASE_RELEASE}vits-piper-ur_PK-fasih-medium-fp16.tar.bz2", "سلام، یہ اردو کی آواز ہے"),
        ExtraVoicePack("vits_ml", "ml", "Malayalam (ML)", "Meera · Female · FP16", 34, "${BASE_RELEASE}vits-piper-ml_IN-meera-medium-fp16.tar.bz2", "നമസ്കാരം, ഇത് മലയാളം ശബ്ദമാണ്"),
        ExtraVoicePack("vits_fa", "fa", "Persian (FA)", "Haaniye · Female", 64, "${BASE_RELEASE}vits-piper-fa-haaniye_low.tar.bz2", "سلام، این صدای فارسی است"),
        ExtraVoicePack("vits_gu", "gu", "Gujarati (GU)", "CMU Indic · Female", 76, "${BASE_RELEASE}vits-mimic3-gu_IN-cmu-indic_low.tar.bz2", "નમસ્તે, આ ગુજરાતી અવાજ છે"),
        ExtraVoicePack("vits_ne", "ne", "Nepali (NE)", "Google Indic · Female", 76, "${BASE_RELEASE}vits-mimic3-ne_NP-ne-google_low.tar.bz2", "नमस्ते, यो नेपाली आवाज हो"),
        ExtraVoicePack("vits_sw", "sw", "Swahili (SW)", "Lanfrica · FP16", 34, "${BASE_RELEASE}vits-piper-sw_CD-lanfrica-medium-fp16.tar.bz2", "Habari, hii ni sauti ya Kiswahili"),
        ExtraVoicePack("vits_ka", "ka", "Georgian (KA)", "Natia · Female · FP16", 34, "${BASE_RELEASE}vits-piper-ka_GE-natia-medium-fp16.tar.bz2", "გამარჯობა, ეს ქართული ხმაა"),
        ExtraVoicePack("vits_kk", "kk", "Kazakh (KK)", "Raya · Female · FP16", 16, "${BASE_RELEASE}vits-piper-kk_KZ-raya-x_low-fp16.tar.bz2", "Сәлем, бұл қазақ дауысы"),
    )

    val kokoroLangs = setOf("en", "hi", "es", "fr", "it", "ja", "pt", "zh")
    val supertonicLangs = setOf(
        "en", "ko", "ja", "ar", "bg", "cs", "da", "de", "el", "es", "et",
        "fi", "fr", "hi", "hr", "hu", "id", "it", "lt", "lv", "nl", "pl",
        "pt", "ro", "ru", "sk", "sl", "sv", "tr", "uk", "vi",
    )
    val supportedLangs: Set<String> = kokoroLangs + supertonicLangs + "bn" + extraPacks.map { it.langCode }

    private val knownIds: Set<String> = setOf(KOKORO_MODEL_ID, SUPERTONIC_MODEL_ID, BN_MODEL_ID) + extraPacks.map { it.id }

    private data class KokoroVoiceProfile(val espeakLang: String, val femaleSid: Int, val maleSid: Int)

    private val kokoroProfiles = mapOf(
        "en" to KokoroVoiceProfile("en-us", femaleSid = 3, maleSid = 11),
        "es" to KokoroVoiceProfile("es", femaleSid = 28, maleSid = 29),
        "fr" to KokoroVoiceProfile("fr-fr", femaleSid = 30, maleSid = 30),
        "hi" to KokoroVoiceProfile("hi", femaleSid = 31, maleSid = 33),
        "it" to KokoroVoiceProfile("it", femaleSid = 35, maleSid = 36),
        "ja" to KokoroVoiceProfile("ja", femaleSid = 37, maleSid = 41),
        "pt" to KokoroVoiceProfile("pt-br", femaleSid = 42, maleSid = 43),
        "zh" to KokoroVoiceProfile("cmn", femaleSid = 47, maleSid = 50),
    )

    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private var sysTts: TextToSpeech? = null
    @Volatile private var sysReady = false
    @Volatile private var kokoroTts: OfflineTts? = null
    @Volatile private var supertonicTts: OfflineTts? = null
    @Volatile private var bnTts: OfflineTts? = null
    private val extraTtsPool = LinkedHashMap<String, OfflineTts>(2, 0.75f, true)
    @Volatile private var activeTrack: AudioTrack? = null
    @Volatile private var onDoneCallback: (() -> Unit)? = null

    private val pcmCache = object : LruCache<String, Pair<Int, ShortArray>>(3 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Pair<Int, ShortArray>): Int = value.second.size
    }

    val globalReady = mutableStateOf(false)
    val supertonicReady = mutableStateOf(false)
    val bnReady = mutableStateOf(false)
    val extraReady = mutableStateMapOf<String, Boolean>()
    val downloadProgress = mutableFloatStateOf(-1f)
    val supertonicProgress = mutableFloatStateOf(-1f)
    val bnDownloadProgress = mutableFloatStateOf(-1f)
    val extraProgress = mutableStateMapOf<String, Float>()
    val downloadError = mutableStateOf("")
    val speakingText = mutableStateOf("")
    val legacySizeMb = mutableStateOf(0)

    private fun voicesRoot(ctx: Context): File = File(ctx.filesDir, "voices").apply { if (!exists()) mkdirs() }
    private fun packDir(ctx: Context, id: String): File = File(voicesRoot(ctx), id)

    private data class KokoroFiles(val model: File, val voices: File, val tokens: File, val espeakDir: File, val lexicons: String, val ruleFsts: String)
    private data class SupertonicFiles(val dp: File, val te: File, val ve: File, val vo: File, val tj: File, val ui: File, val vs: File)
    private data class VitsFiles(val model: File, val tokens: File, val espeakDir: File?)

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
        return KokoroFiles(model, voices, tokens, espeakDir, lexList.joinToString(","), fsts.joinToString(","))
    }

    private fun locateSupertonicFiles(dir: File): SupertonicFiles? {
        if (!dir.isDirectory) return null
        val files = dir.walkTopDown().filter { it.isFile }.toList()
        fun find(n: String) = files.firstOrNull { it.name == n }
        return SupertonicFiles(
            dp = find("duration_predictor.int8.onnx") ?: find("duration_predictor.onnx") ?: return null,
            te = find("text_encoder.int8.onnx") ?: find("text_encoder.onnx") ?: return null,
            ve = find("vector_estimator.int8.onnx") ?: find("vector_estimator.onnx") ?: return null,
            vo = find("vocoder.int8.onnx") ?: find("vocoder.onnx") ?: return null,
            tj = find("tts.json") ?: return null,
            ui = find("unicode_indexer.bin") ?: return null,
            vs = find("voice.bin") ?: return null,
        )
    }

    private fun locateVitsFiles(dir: File): VitsFiles? {
        if (!dir.isDirectory) return null
        val files = dir.walkTopDown().filter { it.isFile }.toList()
        val model = files.firstOrNull { it.name.endsWith(".onnx") } ?: return null
        val tokens = files.firstOrNull { it.name == "tokens.txt" } ?: return null
        val espeakDir = dir.walkTopDown().firstOrNull { it.isDirectory && it.name == "espeak-ng-data" }
        return VitsFiles(model, tokens, espeakDir)
    }

    private fun dirBytes(f: File): Long {
        if (!f.exists()) return 0L
        if (f.isFile) return f.length()
        return f.listFiles()?.sumOf { dirBytes(it) } ?: 0L
    }

    fun refreshDownloaded(ctx: Context) {
        val kReady = locateKokoroFiles(packDir(ctx, KOKORO_MODEL_ID)) != null
        val sReady = locateSupertonicFiles(packDir(ctx, SUPERTONIC_MODEL_ID)) != null
        val bReady = locateVitsFiles(packDir(ctx, BN_MODEL_ID)) != null
        globalReady.value = kReady
        supertonicReady.value = sReady
        bnReady.value = bReady
        extraPacks.forEach { p -> extraReady[p.id] = locateVitsFiles(packDir(ctx, p.id)) != null }

        val legacyBytes = voicesRoot(ctx).listFiles()
            ?.filter { it.name !in knownIds }
            ?.sumOf { dirBytes(it) } ?: 0L
        legacySizeMb.value = (legacyBytes / (1024L * 1024L)).toInt()

        if (AppPrefs.voiceEngine.value == "neural") {
            val appCtx = ctx.applicationContext
            if (kReady && kokoroTts == null) scope.launch { runCatching { getOrLoadKokoro(appCtx) } }
            if (sReady && supertonicTts == null) scope.launch { runCatching { getOrLoadSupertonic(appCtx) } }
            if (bReady && bnTts == null) scope.launch { runCatching { getOrLoadBn(appCtx) } }
        }
    }

    fun cleanLegacyPacks(ctx: Context): Int {
        val before = legacySizeMb.value
        voicesRoot(ctx).listFiles()
            ?.filter { it.name !in knownIds }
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

        if (mode == "neural" || mode == "kokoro" || mode == "supertonic" || mode == "bn" || mode.startsWith("vits_")) {
            scope.launch {
                val appCtx = ctx.applicationContext
                val ok = runCatching {
                    when {
                        mode == "kokoro" -> speakWithKokoro(appCtx, clean, norm)
                        mode == "supertonic" -> speakWithSupertonic(appCtx, clean, norm)
                        mode == "bn" -> speakWithVits(appCtx, BN_MODEL_ID, clean, isBn = true)
                        mode.startsWith("vits_") -> speakWithVits(appCtx, mode, clean, isBn = false)
                        norm == "bn" && bnReady.value -> speakWithVits(appCtx, BN_MODEL_ID, clean, isBn = true)
                        norm in kokoroLangs && globalReady.value -> speakWithKokoro(appCtx, clean, norm)
                        norm in supertonicLangs && supertonicReady.value -> speakWithSupertonic(appCtx, clean, norm)
                        else -> {
                            val pack = extraPacks.firstOrNull { it.langCode == norm && extraReady[it.id] == true }
                            if (pack != null) speakWithVits(appCtx, pack.id, clean, isBn = false) else false
                        }
                    }
                }.getOrDefault(false)
                if (!ok) {
                    withContext(Dispatchers.Main) { speakWithGoogle(appCtx, clean, norm) }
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
        val files = locateKokoroFiles(packDir(ctx, KOKORO_MODEL_ID)) ?: return@synchronized null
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

    private fun getOrLoadSupertonic(ctx: Context): OfflineTts? = synchronized(this) {
        supertonicTts?.let { return@synchronized it }
        val f = locateSupertonicFiles(packDir(ctx, SUPERTONIC_MODEL_ID)) ?: return@synchronized null
        val threads = Runtime.getRuntime().availableProcessors().coerceIn(3, 5)
        val cfg = OfflineTtsConfig(
            model = OfflineTtsModelConfig(
                supertonic = OfflineTtsSupertonicModelConfig(
                    durationPredictor = f.dp.absolutePath,
                    textEncoder = f.te.absolutePath,
                    vectorEstimator = f.ve.absolutePath,
                    vocoder = f.vo.absolutePath,
                    ttsJson = f.tj.absolutePath,
                    unicodeIndexer = f.ui.absolutePath,
                    voiceStyle = f.vs.absolutePath,
                ),
                numThreads = threads,
                debug = false,
                provider = "cpu",
            ),
            maxNumSentences = 1,
        )
        OfflineTts(assetManager = null, config = cfg).also { supertonicTts = it }
    }

    private fun getOrLoadBn(ctx: Context): OfflineTts? = synchronized(this) {
        bnTts?.let { return@synchronized it }
        val f = locateVitsFiles(packDir(ctx, BN_MODEL_ID)) ?: return@synchronized null
        val cfg = OfflineTtsConfig(
            model = OfflineTtsModelConfig(
                vits = OfflineTtsVitsModelConfig(model = f.model.absolutePath, tokens = f.tokens.absolutePath, lengthScale = 1.0f),
                numThreads = Runtime.getRuntime().availableProcessors().coerceIn(3, 4),
                debug = false,
                provider = "cpu",
            ),
            maxNumSentences = 1,
        )
        OfflineTts(assetManager = null, config = cfg).also { bnTts = it }
    }

    private fun getOrLoadExtraVits(ctx: Context, id: String): OfflineTts? = synchronized(this) {
        extraTtsPool[id]?.let { return@synchronized it }
        val f = locateVitsFiles(packDir(ctx, id)) ?: return@synchronized null
        if (extraTtsPool.size >= 2) {
            val oldest = extraTtsPool.entries.firstOrNull()
            if (oldest != null) {
                runCatching { oldest.value.release() }
                extraTtsPool.remove(oldest.key)
            }
        }
        val cfg = OfflineTtsConfig(
            model = OfflineTtsModelConfig(
                vits = OfflineTtsVitsModelConfig(
                    model = f.model.absolutePath,
                    tokens = f.tokens.absolutePath,
                    dataDir = f.espeakDir?.absolutePath.orEmpty(),
                    lengthScale = 1.0f,
                ),
                numThreads = 3,
                debug = false,
                provider = "cpu",
            ),
            maxNumSentences = 1,
        )
        OfflineTts(assetManager = null, config = cfg).also { extraTtsPool[id] = it }
    }

    private fun streamClauses(
        cacheKey: String,
        text: String,
        defaultSr: Int,
        generateChunk: (String) -> Pair<Int, FloatArray>,
    ): Boolean {
        pcmCache.get(cacheKey)?.let { return playPcmBlocking(text, it.first, it.second) }
        val track = createStreamTrack(defaultSr)
        activeTrack = track
        val collected = ArrayList<Short>()
        var totalFrames = 0
        var actualSr = defaultSr
        var started = false
        try {
            // Clause-level streaming avoids sherpa-onnx JNI lambda callbacks (crash-proof under R8!)
            for (clause in splitClauses(text)) {
                if (speakingText.value != text) return true
                val (sr, chunk) = generateChunk(clause)
                if (speakingText.value != text) return true
                if (chunk.isNotEmpty() && sr > 0) {
                    actualSr = sr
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
            if (collected.size <= 300_000) pcmCache.put(cacheKey, actualSr to collected.toShortArray())
            if (started && totalFrames > 0) {
                val deadline = System.currentTimeMillis() + (totalFrames * 1000L / actualSr) + 300L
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

    private fun speakWithKokoro(ctx: Context, text: String, normLang: String): Boolean {
        val profile = kokoroProfiles[normLang] ?: return false
        val speed = AppPrefs.voiceSpeed.floatValue.coerceIn(0.6f, 1.6f)
        val sid = if (AppPrefs.voiceGender.value == "male") profile.maleSid else profile.femaleSid
        val engine = getOrLoadKokoro(ctx) ?: return false
        val sr = engine.sampleRate().takeIf { it > 0 } ?: 24000
        return streamClauses("k|$normLang|$sid|${"%.1f".format(speed)}|$text", text, sr) { clause ->
            val audio = engine.generateWithConfig(
                text = clause,
                config = GenerationConfig(silenceScale = 0.18f, speed = speed, sid = sid, extra = mapOf("lang" to profile.espeakLang)),
            )
            audio.sampleRate to audio.samples
        }
    }

    private fun speakWithSupertonic(ctx: Context, text: String, normLang: String): Boolean {
        if (normLang !in supertonicLangs) return false
        val speed = AppPrefs.voiceSpeed.floatValue.coerceIn(0.6f, 1.6f)
        val sid = if (AppPrefs.voiceGender.value == "male") 5 else 0
        val engine = getOrLoadSupertonic(ctx) ?: return false
        val sr = engine.sampleRate().takeIf { it > 0 } ?: 44100
        return streamClauses("s|$normLang|$sid|${"%.1f".format(speed)}|$text", text, sr) { clause ->
            val audio = engine.generateWithConfig(
                text = clause,
                config = GenerationConfig(silenceScale = 0.15f, speed = speed, sid = sid, numSteps = 4, extra = mapOf("lang" to normLang)),
            )
            audio.sampleRate to audio.samples
        }
    }

    private fun speakWithVits(ctx: Context, packId: String, text: String, isBn: Boolean): Boolean {
        val speed = AppPrefs.voiceSpeed.floatValue.coerceIn(0.6f, 1.6f)
        val engine = (if (isBn) getOrLoadBn(ctx) else getOrLoadExtraVits(ctx, packId)) ?: return false
        val sr = engine.sampleRate().takeIf { it > 0 } ?: 22050
        return streamClauses("v|$packId|${"%.1f".format(speed)}|$text", text, sr) { clause ->
            val audio = engine.generate(text = clause, sid = 0, speed = speed)
            audio.sampleRate to audio.samples
        }
    }

    private fun splitClauses(text: String): List<String> {
        val raw = text.trim()
        if (raw.length <= 48) return listOf(raw)
        val parts = raw.split(Regex("""(?<=[।.,!?;:])\s+""")).map { it.trim() }.filter { it.isNotEmpty() }
        return if (parts.isNotEmpty()) parts else listOf(raw)
    }

    private fun createStreamTrack(sr: Int): AudioTrack {
        val minBuf = AudioTrack.getMinBufferSize(sr, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT)
            .coerceAtLeast(sr / 4)
        return AudioTrack.Builder()
            .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
            .setAudioFormat(AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT).setSampleRate(sr).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
            .setBufferSizeInBytes(minBuf)
            .setTransferMode(AudioTrack.MODE_STREAM)
            .build()
    }

    private fun playPcmBlocking(text: String, sr: Int, pcm: ShortArray): Boolean {
        if (speakingText.value != text) return true
        val minBuf = AudioTrack.getMinBufferSize(sr, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT)
            .coerceAtLeast(pcm.size * 2)
        val track = AudioTrack.Builder()
            .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
            .setAudioFormat(AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT).setSampleRate(sr).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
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

    private fun downloadPackInternal(
        ctx: Context,
        id: String,
        url: String,
        setProgress: (Float) -> Unit,
        validate: (File) -> Boolean,
        onLoaded: (Context) -> Unit,
        okMsg: String,
        onResult: (Boolean, String) -> Unit,
    ) {
        val appCtx = ctx.applicationContext
        downloadError.value = ""
        setProgress(0.02f)
        scope.launch {
            val tarTmp = File(appCtx.cacheDir, "$id.tar.bz2")
            try {
                downloadFile(url, tarTmp) { frac -> setProgress(0.02f + frac * 0.85f) }
                val target = packDir(appCtx, id)
                if (target.exists()) target.deleteRecursively()
                target.mkdirs()
                setProgress(0.90f)
                extractTarBz2Safe(tarTmp, target)
                tarTmp.delete()
                if (!validate(target)) {
                    target.deleteRecursively()
                    throw IllegalStateException("Voice archive incomplete")
                }
                setProgress(0.97f)
                runCatching { onLoaded(appCtx) }
                withContext(Dispatchers.Main) {
                    setProgress(-1f)
                    refreshDownloaded(appCtx)
                    AppPrefs.setVoiceEngine("neural")
                    onResult(true, okMsg)
                }
            } catch (e: Exception) {
                tarTmp.delete()
                withContext(Dispatchers.Main) {
                    setProgress(-1f)
                    val msg = e.message ?: "Download failed"
                    downloadError.value = msg
                    onResult(false, msg)
                }
            }
        }
    }

    fun downloadKokoroModel(ctx: Context, onResult: (Boolean, String) -> Unit = { _, _ -> }) {
        if (downloadProgress.floatValue >= 0f) return
        downloadPackInternal(
            ctx, KOKORO_MODEL_ID, KOKORO_URL,
            setProgress = { downloadProgress.floatValue = it },
            validate = { locateKokoroFiles(it) != null },
            onLoaded = { getOrLoadKokoro(it) },
            okMsg = "Studio Voice Pack ready (8 langs · Male + Female)",
            onResult = onResult,
        )
    }

    fun downloadSupertonicModel(ctx: Context, onResult: (Boolean, String) -> Unit = { _, _ -> }) {
        if (supertonicProgress.floatValue >= 0f) return
        downloadPackInternal(
            ctx, SUPERTONIC_MODEL_ID, SUPERTONIC_URL,
            setProgress = { supertonicProgress.floatValue = it },
            validate = { locateSupertonicFiles(it) != null },
            onLoaded = { getOrLoadSupertonic(it) },
            okMsg = "Global 31-Language Pack ready (Male + Female)",
            onResult = onResult,
        )
    }

    fun downloadBnModel(ctx: Context, onResult: (Boolean, String) -> Unit = { _, _ -> }) {
        if (bnDownloadProgress.floatValue >= 0f) return
        downloadPackInternal(
            ctx, BN_MODEL_ID, BN_URL,
            setProgress = { bnDownloadProgress.floatValue = it },
            validate = { locateVitsFiles(it) != null },
            onLoaded = { getOrLoadBn(it) },
            okMsg = "Bengali HD Voice ready",
            onResult = onResult,
        )
    }

    fun downloadExtraPack(ctx: Context, pack: ExtraVoicePack, onResult: (Boolean, String) -> Unit = { _, _ -> }) {
        if ((extraProgress[pack.id] ?: -1f) >= 0f) return
        downloadPackInternal(
            ctx, pack.id, pack.url,
            setProgress = { if (it < 0f) extraProgress.remove(pack.id) else extraProgress[pack.id] = it },
            validate = { locateVitsFiles(it) != null },
            onLoaded = { getOrLoadExtraVits(it, pack.id) },
            okMsg = "${pack.title} HD Voice ready",
            onResult = onResult,
        )
    }

    fun deleteKokoroModel(ctx: Context) {
        synchronized(this) { runCatching { kokoroTts?.release() }; kokoroTts = null }
        pcmCache.evictAll()
        runCatching { packDir(ctx, KOKORO_MODEL_ID).deleteRecursively() }
        refreshDownloaded(ctx)
    }

    fun deleteSupertonicModel(ctx: Context) {
        synchronized(this) { runCatching { supertonicTts?.release() }; supertonicTts = null }
        pcmCache.evictAll()
        runCatching { packDir(ctx, SUPERTONIC_MODEL_ID).deleteRecursively() }
        refreshDownloaded(ctx)
    }

    fun deleteBnModel(ctx: Context) {
        synchronized(this) { runCatching { bnTts?.release() }; bnTts = null }
        pcmCache.evictAll()
        runCatching { packDir(ctx, BN_MODEL_ID).deleteRecursively() }
        refreshDownloaded(ctx)
    }

    fun deleteExtraPack(ctx: Context, id: String) {
        synchronized(this) { extraTtsPool.remove(id)?.let { runCatching { it.release() } } }
        pcmCache.evictAll()
        runCatching { packDir(ctx, id).deleteRecursively() }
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
            runCatching { kokoroTts?.release() }; kokoroTts = null
            runCatching { supertonicTts?.release() }; supertonicTts = null
            runCatching { bnTts?.release() }; bnTts = null
            extraTtsPool.values.forEach { runCatching { it.release() } }
            extraTtsPool.clear()
        }
    }
}
