package ayx.translate

import android.util.LruCache
import androidx.compose.runtime.mutableStateMapOf
import com.google.android.gms.tasks.Task
import com.google.mlkit.common.model.DownloadConditions
import com.google.mlkit.common.model.RemoteModelManager
import com.google.mlkit.nl.languageid.LanguageIdentification
import com.google.mlkit.nl.languageid.LanguageIdentificationOptions
import com.google.mlkit.nl.translate.TranslateLanguage
import com.google.mlkit.nl.translate.TranslateRemoteModel
import com.google.mlkit.nl.translate.Translation
import com.google.mlkit.nl.translate.Translator
import com.google.mlkit.nl.translate.TranslatorOptions
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.util.Locale
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

data class LangModelItem(
    val code: String,
    val displayName: String,
    val nativeName: String,
)

/**
 * Offline ultra-fast (~0.1s) on-device neural translation engine using Google ML Kit.
 * Keeps up to 8 translator clients warm in an LRU pool and caches 600 recent results (0ms hits).
 */
object TranslateEngine {
    private val modelManager = RemoteModelManager.getInstance()
    // Lower threshold (0.20f vs default 0.50f) catches short labels like "Reels", "Message", "Lives in Siliguri"!
    private val langIdentifier = LanguageIdentification.getClient(
        LanguageIdentificationOptions.Builder().setConfidenceThreshold(0.20f).build(),
    )
    private val modelScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val cache = LruCache<String, String>(600)
    private val poolMutex = Mutex()
    private val downloadMutex = Mutex()
    @Volatile private var modelsChecked = false
    private val translatorPool = object : LinkedHashMap<String, Translator>(8, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Translator>?): Boolean {
            if (size > 8) {
                runCatching { eldest?.value?.close() }
                return true
            }
            return false
        }
    }

    @Volatile var onModelDownloadStarted: ((String) -> Unit)? = null
    @Volatile var onModelDownloadComplete: ((String) -> Unit)? = null

    val downloadedCodes = mutableStateMapOf<String, Boolean>()
    val downloadingCodes = mutableStateMapOf<String, Boolean>()

    val allModels: List<LangModelItem> by lazy {
        TranslateLanguage.getAllLanguages()
            .map { code ->
                val loc = Locale.forLanguageTag(code)
                val en = loc.getDisplayName(Locale.ENGLISH).replaceFirstChar { it.uppercase() }
                val native = loc.getDisplayName(loc).replaceFirstChar { it.uppercase() }
                LangModelItem(code = code, displayName = en, nativeName = native)
            }
            .sortedBy { it.displayName }
    }

    fun labelFor(code: String): String =
        if (code == "auto") "Any language"
        else allModels.firstOrNull { it.code == code }?.displayName ?: code.uppercase()

    fun isNoiseText(raw: String): Boolean {
        val s = raw.trim()
        if (s.length < 2) return true
        if (s.startsWith("http://", true) || s.startsWith("https://", true)) return true
        // Skip timestamps ("12:34 pm", "09:42"), pure numbers/punctuation
        if (Regex("""^\d{1,2}:\d{2}(\s?[ap]m)?$""", RegexOption.IGNORE_CASE).matches(s)) return true
        if (Regex("""^[\d\s.,:/+\-()•]+$""").matches(s)) return true
        val lower = s.lowercase()
        if (lower in setOf("online", "typing...", "typing…", "last seen", "today", "yesterday", "read more", "see more", "message", "type a message")) {
            return true
        }
        return false
    }

    suspend fun refreshDownloadedModels() = withContext(Dispatchers.IO) {
        runCatching {
            val models = modelManager.getDownloadedModels(TranslateRemoteModel::class.java).awaitTask()
            val set = models.map { it.language }.toSet()
            downloadedCodes.clear()
            for (c in set) downloadedCodes[c] = true
            modelsChecked = true
        }
    }

    /** Pre-warms downloaded model status & active pair clients off the scan job so scrolls never cancel them. */
    fun prewarmPairAsync(my: String, partner: String) {
        modelScope.launch {
            if (!modelsChecked) refreshDownloadedModels()
            if (my.isNotBlank() && my != "auto" && downloadedCodes[my] != true) downloadModel(my)
            if (partner.isNotBlank() && partner != "auto" && downloadedCodes[partner] != true) downloadModel(partner)
            if (my.isNotBlank() && my != "auto" && partner.isNotBlank() && partner != "auto" && my != partner) {
                getOrCreateTranslator(my, partner)
                getOrCreateTranslator(partner, my)
            }
        }
    }

    suspend fun downloadModel(code: String): Boolean = withContext(Dispatchers.IO) {
        downloadingCodes[code] = true
        try {
            val model = TranslateRemoteModel.Builder(code).build()
            val cond = DownloadConditions.Builder().build()
            modelManager.download(model, cond).awaitTask()
            downloadedCodes[code] = true
            true
        } catch (_: Exception) {
            false
        } finally {
            downloadingCodes.remove(code)
        }
    }

    suspend fun deleteModel(code: String): Boolean = withContext(Dispatchers.IO) {
        try {
            val model = TranslateRemoteModel.Builder(code).build()
            modelManager.deleteDownloadedModel(model).awaitTask()
            downloadedCodes.remove(code)
            poolMutex.withLock {
                val keys = translatorPool.keys.filter { it.startsWith("$code->") || it.endsWith("->$code") }
                keys.forEach { k -> runCatching { translatorPool.remove(k)?.close() } }
            }
            true
        } catch (_: Exception) {
            false
        }
    }

    fun clearCache() {
        cache.evictAll()
    }

    fun cacheSize(): Int = cache.size()

    suspend fun detectLanguage(text: String): String? = withContext(Dispatchers.Default) {
        // Strip emojis/symbols before LanguageID so posts like "🔥 Te ves hermosa ❤️" detect accurately.
        val clean = text
            .replace(Regex("""[^\p{L}\p{M}\p{N}\s'.,!?-]"""), " ")
            .replace(Regex("""\s+"""), " ")
            .trim()
        if (clean.length < 2) return@withContext null
        runCatching {
            val tag = langIdentifier.identifyLanguage(clean.take(240)).awaitTask()
            if (tag == "und" || tag.isBlank() || tag.contains("-Latn", ignoreCase = true)) null
            else TranslateLanguage.fromLanguageTag(tag) ?: TranslateLanguage.fromLanguageTag(tag.substringBefore('-'))
        }.getOrNull()
    }

    /**
     * Translates [text] in ~50–120ms when models are downloaded locally,
     * and returns in 0ms on cache hits.
     */
    suspend fun translate(
        text: String,
        sourceLang: String?,
        targetLang: String,
    ): String? = withContext(Dispatchers.Default) {
        val clean = text.trim()
        if (clean.isEmpty()) return@withContext null

        val src = sourceLang?.takeIf { it.isNotBlank() && it != "auto" }
            ?: detectLanguage(clean)
            ?: inferScriptLang(clean)
            ?: if (targetLang == AppPrefs.myLang.value) AppPrefs.partnerLang.value else AppPrefs.myLang.value

        if (src == targetLang) return@withContext clean

        val cacheKey = "$src->$targetLang|$clean"
        cache.get(cacheKey)?.let { return@withContext it }

        val client = getOrCreateTranslator(src, targetLang) ?: return@withContext null
        runCatching {
            // Fast path: if already downloaded, translate directly with zero mutex wait!
            if (downloadedCodes[src] != true || downloadedCodes[targetLang] != true) {
                if (!modelsChecked) refreshDownloadedModels()
                if (downloadedCodes[src] != true || downloadedCodes[targetLang] != true) {
                    // Run download on non-cancellable modelScope so UI scrolls can never kill it mid-flight.
                    val deferred = modelScope.launch { ensureModelDownloaded(src, targetLang, client) }
                    deferred.join()
                }
            }
            val result = client.translate(clean).awaitTask()
            if (result.isNotBlank()) cache.put(cacheKey, result)
            result
        }.getOrNull()
    }

    private suspend fun ensureModelDownloaded(src: String, dst: String, client: Translator) {
        if (downloadedCodes[src] == true && downloadedCodes[dst] == true) return
        downloadMutex.withLock {
            if (downloadedCodes[src] == true && downloadedCodes[dst] == true) return
            val missing = if (downloadedCodes[src] != true) src else dst
            onModelDownloadStarted?.invoke(missing)
            val cond = DownloadConditions.Builder().build()
            client.downloadModelIfNeeded(cond).awaitTask()
            downloadedCodes[src] = true
            downloadedCodes[dst] = true
            onModelDownloadComplete?.invoke(missing)
        }
    }

    /**
     * Fast 0ms Unicode script fallback when ML Kit LanguageID returns "und" on short words
     * (e.g. "Editor", "Single", "Dashboard").
     */
    fun inferScriptLang(text: String): String? {
        var latin = 0
        var devanagari = 0
        var arabic = 0
        var bengali = 0
        var cyrillic = 0
        var cjk = 0
        var tamil = 0
        var telugu = 0
        for (ch in text) {
            when (ch.code) {
                in 0x0041..0x007A, in 0x00C0..0x024F -> latin++
                in 0x0900..0x097F -> devanagari++
                in 0x0600..0x06FF -> arabic++
                in 0x0980..0x09FF -> bengali++
                in 0x0400..0x04FF -> cyrillic++
                in 0x4E00..0x9FFF -> cjk++
                in 0x0B80..0x0BFF -> tamil++
                in 0x0C00..0x0C7F -> telugu++
            }
        }
        val maxNonLatin = maxOf(devanagari, arabic, bengali, cyrillic, cjk, tamil, telugu)
        if (maxNonLatin >= 2) {
            return when (maxNonLatin) {
                devanagari -> "hi"
                arabic -> "ar"
                bengali -> "bn"
                cyrillic -> "ru"
                cjk -> "zh"
                tamil -> "ta"
                telugu -> "te"
                else -> null
            }
        }
        if (latin >= 2) {
            return if (AppPrefs.myLang.value != "en") "en" else null
        }
        return null
    }

    private suspend fun getOrCreateTranslator(src: String, dst: String): Translator? = poolMutex.withLock {
        val key = "$src->$dst"
        translatorPool[key]?.let { return@withLock it }
        val sTag = TranslateLanguage.fromLanguageTag(src) ?: return@withLock null
        val dTag = TranslateLanguage.fromLanguageTag(dst) ?: return@withLock null
        val opts = TranslatorOptions.Builder()
            .setSourceLanguage(sTag)
            .setTargetLanguage(dTag)
            .build()
        Translation.getClient(opts).also { translatorPool[key] = it }
    }
}

private suspend fun <T> Task<T>.awaitTask(): T = suspendCancellableCoroutine { cont ->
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
