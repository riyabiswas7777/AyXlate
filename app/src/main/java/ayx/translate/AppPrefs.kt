package ayx.translate

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf

object AppPrefs {
    private const val PREFS_NAME = "ayxlate_prefs"

    private val DEFAULT_CHAT_PKGS = setOf(
        "com.whatsapp",
        "com.whatsapp.w4b",
        "org.telegram.messenger",
        "org.telegram.messenger.web",
        "com.instagram.android",
        "com.facebook.orca",
        "com.discord",
    )

    private var prefs: SharedPreferences? = null

    val enabledApps = mutableStateListOf<String>()
    val myLang = mutableStateOf("en")
    val partnerLang = mutableStateOf("auto") // "auto" = translate ANY global language into myLang!
    val autoDetectSource = mutableStateOf(true)
    val autoTranslate = mutableStateOf(true)
    val ocrEnabled = mutableStateOf(true)
    val floatingPillEnabled = mutableStateOf(true)
    val overlayTextScale = mutableFloatStateOf(1.0f) // 0.75f .. 1.80f adjustable live chip text size
    val chipBgColorArgb = mutableLongStateOf(0xFFFCFCFEL)
    val chipTextColorArgb = mutableLongStateOf(0xFF111318L)
    val chipAlphaPct = mutableIntStateOf(98) // 40..100 opacity
    val darkMode = mutableStateOf(true)
    val paletteId = mutableStateOf("mono_oled")
    val loadingShapeSet = mutableIntStateOf(0)
    val loadingShapesOn = mutableStateOf(true)
    val uiLang = mutableStateOf("en")

    // Backend-driven 3-step ad-watch unlock state (ALL URLs masked in AppGuard)
    val adEnabled = mutableStateOf(true)
    val adUrl = mutableStateOf("")
    val stepDurations = mutableStateListOf(30, 20, 30)
    val adWatchSeconds = mutableIntStateOf(80)
    val unlockMinutes = mutableIntStateOf(90)
    val freeTrialMinutes = mutableIntStateOf(90)
    val syncIntervalMinutes = mutableIntStateOf(60)
    val voiceEngine = mutableStateOf("google") // "google" | "neural"
    val voiceGender = mutableStateOf("female") // "female" (F1 sid=0) | "male" (M1 sid=5)
    val selectedNeuralVoiceId = mutableStateOf("")
    val voiceSpeed = mutableFloatStateOf(1.0f)
    val unlockedUntilMs = mutableLongStateOf(0L)
    val nextAdAfterMs = mutableLongStateOf(0L)
    val totalAdsWatched = mutableIntStateOf(0)
    val backendForceLock = mutableStateOf(false)
    val pendingSessionId = mutableStateOf("")
    val pendingSessionAtMs = mutableLongStateOf(0L)

    // Backend-driven release / announcement state
    val lastSeenVersionCode = mutableIntStateOf(1)
    val seenNotifIds = mutableStateListOf<String>()

    fun init(ctx: Context) {
        if (prefs != null) return
        val p = ctx.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs = p

        val firstRun = !p.getBoolean("initialized", false)
        if (firstRun) {
            val installed = DEFAULT_CHAT_PKGS.filter { pkg ->
                runCatching { ctx.packageManager.getPackageInfo(pkg, 0) != null }.getOrDefault(false)
            }
            val seed = if (installed.isNotEmpty()) installed.toSet() else setOf("com.whatsapp", "com.whatsapp.w4b")
            // NO free local trial on firstRun: prevents Clear Data / Uninstall-Reinstall abuse.
            // Server (/device/sync) restores real remaining time or grants a one-time trial per deviceHash.
            p.edit()
                .putBoolean("initialized", true)
                .putStringSet("enabledApps", seed)
                .putLong("unlockedUntilMs", 0L)
                .apply()
        }

        enabledApps.clear()
        enabledApps.addAll(p.getStringSet("enabledApps", emptySet()).orEmpty().sorted())
        myLang.value = p.getString("myLang", "en") ?: "en"
        val savedPartner = p.getString("partnerLang", "auto") ?: "auto"
        // One-time migration off old accidental Spanish default to global "auto" (Any language -> myLang).
        if (p.getInt("partnerAutoMigratedV1", 0) == 0) {
            val migrated = if (savedPartner == "es" && detectDefaultUiLang() != "es") "auto" else savedPartner
            partnerLang.value = migrated
            p.edit().putString("partnerLang", migrated).putInt("partnerAutoMigratedV1", 1).apply()
        } else {
            partnerLang.value = savedPartner
        }
        autoDetectSource.value = p.getBoolean("autoDetectSource", true)
        autoTranslate.value = p.getBoolean("autoTranslate", true)
        ocrEnabled.value = p.getBoolean("ocrEnabled", true)
        floatingPillEnabled.value = p.getBoolean("floatingPillEnabled", true)
        overlayTextScale.floatValue = p.getFloat("overlayTextScale", 1.0f).coerceIn(0.75f, 1.80f)
        chipBgColorArgb.longValue = p.getLong("chipBgColorArgb", 0xFFFCFCFEL)
        chipTextColorArgb.longValue = p.getLong("chipTextColorArgb", 0xFF111318L)
        chipAlphaPct.intValue = p.getInt("chipAlphaPct", 98).coerceIn(40, 100)
        darkMode.value = p.getBoolean("darkMode", true)
        paletteId.value = p.getString("paletteId", "mono_oled") ?: "mono_oled"
        loadingShapeSet.intValue = p.getInt("loadingShapeSet", 0)
        loadingShapesOn.value = p.getBoolean("loadingShapesOn", true)
        uiLang.value = p.getString("uiLang", detectDefaultUiLang()) ?: "en"

        adEnabled.value = p.getBoolean("adEnabled", true)
        val defaultWeb = AppGuard.unlockWebUrl()
        val savedUrl = p.getString("adUrl", "") ?: ""
        adUrl.value = if (savedUrl.startsWith("https://")) savedUrl else defaultWeb

        val stepsCsv = p.getString("stepDurations", "30,20,30") ?: "30,20,30"
        val parsedSteps = stepsCsv.split(",").mapNotNull { it.trim().toIntOrNull()?.coerceIn(5, 180) }
        stepDurations.clear()
        stepDurations.addAll(if (parsedSteps.isNotEmpty()) parsedSteps else listOf(30, 20, 30))
        adWatchSeconds.intValue = stepDurations.sum()

        unlockMinutes.intValue = p.getInt("unlockMinutes", 90).coerceIn(5, 14400)
        freeTrialMinutes.intValue = p.getInt("freeTrialMinutes", 90).coerceIn(5, 14400)
        syncIntervalMinutes.intValue = p.getInt("syncIntervalMinutes", 60).coerceIn(15, 1440)
        voiceEngine.value = p.getString("voiceEngine", "google") ?: "google"
        voiceGender.value = p.getString("voiceGender", "female") ?: "female"
        selectedNeuralVoiceId.value = p.getString("selectedNeuralVoiceId", "") ?: ""
        voiceSpeed.floatValue = p.getFloat("voiceSpeed", 1.0f).coerceIn(0.6f, 1.6f)
        unlockedUntilMs.longValue = p.getLong("unlockedUntilMs", 0L)
        nextAdAfterMs.longValue = p.getLong("nextAdAfterMs", 0L)
        totalAdsWatched.intValue = p.getInt("totalAdsWatched", 0)
        backendForceLock.value = p.getBoolean("backendForceLock", false)
        pendingSessionId.value = p.getString("pendingSessionId", "") ?: ""
        pendingSessionAtMs.longValue = p.getLong("pendingSessionAtMs", 0L)

        lastSeenVersionCode.intValue = p.getInt("lastSeenVersionCode", BuildConfig.VERSION_CODE)
        seenNotifIds.clear()
        seenNotifIds.addAll(p.getStringSet("seenNotifIds", emptySet()).orEmpty())
    }

    private fun detectDefaultUiLang(): String {
        val code = java.util.Locale.getDefault().language.lowercase()
        return if (Lang.languages.any { it.first == code }) code else "en"
    }

    fun isAppEnabled(pkg: String): Boolean = enabledApps.contains(pkg)

    fun setAppEnabled(pkg: String, enabled: Boolean) {
        if (enabled && !enabledApps.contains(pkg)) {
            enabledApps.add(pkg)
            enabledApps.sort()
        } else if (!enabled) {
            enabledApps.remove(pkg)
        }
        prefs?.edit()?.putStringSet("enabledApps", enabledApps.toSet())?.apply()
    }

    fun setMyLang(code: String) {
        myLang.value = code
        prefs?.edit()?.putString("myLang", code)?.apply()
        if (partnerLang.value == code) {
            setPartnerLang("auto")
        }
    }

    fun setPartnerLang(code: String) {
        val next = if (code != "auto" && myLang.value == code) "auto" else code
        partnerLang.value = next
        prefs?.edit()?.putString("partnerLang", next)?.apply()
    }

    fun swapLanguages() {
        val a = myLang.value
        val b = partnerLang.value
        if (a == "auto" || b == "auto") return
        setMyLang(b)
        setPartnerLang(a)
    }

    fun setAutoDetectSource(v: Boolean) {
        autoDetectSource.value = v
        prefs?.edit()?.putBoolean("autoDetectSource", v)?.apply()
    }

    fun setAutoTranslate(v: Boolean) {
        autoTranslate.value = v
        prefs?.edit()?.putBoolean("autoTranslate", v)?.apply()
    }

    fun setFloatingPillEnabled(v: Boolean) {
        floatingPillEnabled.value = v
        prefs?.edit()?.putBoolean("floatingPillEnabled", v)?.apply()
    }

    fun setOverlayTextScale(v: Float) {
        val clamped = v.coerceIn(0.75f, 1.80f)
        overlayTextScale.floatValue = clamped
        prefs?.edit()?.putFloat("overlayTextScale", clamped)?.apply()
    }

    fun setOcrEnabled(v: Boolean) {
        ocrEnabled.value = v
        prefs?.edit()?.putBoolean("ocrEnabled", v)?.apply()
    }

    fun setChipStyle(bgArgb: Long, textArgb: Long) {
        chipBgColorArgb.longValue = bgArgb
        chipTextColorArgb.longValue = textArgb
        prefs?.edit()
            ?.putLong("chipBgColorArgb", bgArgb)
            ?.putLong("chipTextColorArgb", textArgb)
            ?.apply()
    }

    fun setChipAlphaPct(pct: Int) {
        val clamped = pct.coerceIn(40, 100)
        chipAlphaPct.intValue = clamped
        prefs?.edit()?.putInt("chipAlphaPct", clamped)?.apply()
    }

    fun resolvedChipBgColor(): Int {
        val base = chipBgColorArgb.longValue.toInt()
        val alpha = ((chipAlphaPct.intValue.coerceIn(40, 100) * 255) / 100) and 0xFF
        return (alpha shl 24) or (base and 0x00FFFFFF)
    }

    fun resolvedChipTextColor(): Int = chipTextColorArgb.longValue.toInt()

    fun setDarkMode(v: Boolean) {
        darkMode.value = v
        prefs?.edit()?.putBoolean("darkMode", v)?.apply()
    }

    fun setPalette(id: String) {
        paletteId.value = id
        prefs?.edit()?.putString("paletteId", id)?.apply()
    }

    fun setLoadingShapeSet(idx: Int) {
        loadingShapeSet.intValue = idx.coerceIn(0, 7)
        prefs?.edit()?.putInt("loadingShapeSet", loadingShapeSet.intValue)?.apply()
    }

    fun setLoadingShapesOn(on: Boolean) {
        loadingShapesOn.value = on
        prefs?.edit()?.putBoolean("loadingShapesOn", on)?.apply()
    }

    fun setUiLang(code: String) {
        uiLang.value = code
        Lang.code.value = code
        prefs?.edit()?.putString("uiLang", code)?.apply()
    }

    fun setVoiceEngine(mode: String) {
        val m = if (mode == "neural") "neural" else "google"
        voiceEngine.value = m
        prefs?.edit()?.putString("voiceEngine", m)?.apply()
    }

    fun setVoiceGender(gender: String) {
        val g = if (gender == "male") "male" else "female"
        voiceGender.value = g
        prefs?.edit()?.putString("voiceGender", g)?.apply()
    }

    fun setSelectedNeuralVoiceId(id: String) {
        selectedNeuralVoiceId.value = id
        prefs?.edit()?.putString("selectedNeuralVoiceId", id)?.apply()
    }

    fun setVoiceSpeed(speed: Float) {
        val clamped = speed.coerceIn(0.6f, 1.6f)
        voiceSpeed.floatValue = clamped
        prefs?.edit()?.putFloat("voiceSpeed", clamped)?.apply()
    }

    fun isTranslationUnlocked(): Boolean {
        if (!adEnabled.value) return true
        if (backendForceLock.value) return false
        return System.currentTimeMillis() < unlockedUntilMs.longValue
    }

    fun remainingUnlockMinutes(): Int {
        val diff = unlockedUntilMs.longValue - System.currentTimeMillis()
        if (diff <= 0L) return 0
        return ((diff + 59_999L) / 60_000L).toInt()
    }

    /** Real-time live countdown clock ("HH:MM:SS" or "MM:SS") updated every second in UI. */
    fun formatLiveCountdown(nowMs: Long = System.currentTimeMillis()): String {
        val diff = (unlockedUntilMs.longValue - nowMs).coerceAtLeast(0L)
        if (diff <= 0L) return "00:00"
        val totalSec = (diff + 999L) / 1000L
        val h = totalSec / 3600L
        val m = (totalSec % 3600L) / 60L
        val s = totalSec % 60L
        return if (h > 0L) "%02d:%02d:%02d".format(h, m, s) else "%02d:%02d".format(m, s)
    }

    fun setPendingSession(sid: String) {
        val now = if (sid.isNotBlank()) System.currentTimeMillis() else 0L
        pendingSessionId.value = sid
        pendingSessionAtMs.longValue = now
        prefs?.edit()
            ?.putString("pendingSessionId", sid)
            ?.putLong("pendingSessionAtMs", now)
            ?.apply()
    }

    fun grantVerifiedUnlock(extraMinutes: Int = unlockMinutes.intValue, serverExpiresAtMs: Long = 0L) {
        val now = System.currentTimeMillis()
        val mins = extraMinutes.coerceIn(5, 14400)
        val computed = maxOf(unlockedUntilMs.longValue, now) + mins * 60_000L
        val until = if (serverExpiresAtMs > now) maxOf(serverExpiresAtMs, computed.coerceAtMost(serverExpiresAtMs + 60_000L)) else computed
        unlockedUntilMs.longValue = until
        backendForceLock.value = false
        totalAdsWatched.intValue += 1
        pendingSessionId.value = ""
        pendingSessionAtMs.longValue = 0L
        prefs?.edit()
            ?.putLong("unlockedUntilMs", until)
            ?.putBoolean("backendForceLock", false)
            ?.putInt("totalAdsWatched", totalAdsWatched.intValue)
            ?.putString("pendingSessionId", "")
            ?.putLong("pendingSessionAtMs", 0L)
            ?.apply()
    }

    fun formatDuration(minutes: Int): String {
        val m = minutes.coerceAtLeast(1)
        val h = m / 60
        val rem = m % 60
        return when {
            h > 0 && rem > 0 -> "${h}h ${rem}m"
            h > 0 -> "${h}h"
            else -> "${rem}m"
        }
    }

    fun applyRemoteAdConfig(
        enabled: Boolean,
        url: String,
        steps: List<Int>,
        unlockMin: Int,
        syncMin: Int,
        nextAdAtMs: Long,
        forceLock: Boolean,
        freeTrialMin: Int = freeTrialMinutes.intValue,
    ) {
        adEnabled.value = enabled
        if (url.startsWith("https://")) adUrl.value = url
        val cleanSteps = steps.map { it.coerceIn(5, 180) }.takeIf { it.isNotEmpty() } ?: stepDurations.toList()
        stepDurations.clear()
        stepDurations.addAll(cleanSteps)
        adWatchSeconds.intValue = cleanSteps.sum()
        unlockMinutes.intValue = unlockMin.coerceIn(5, 14400)
        freeTrialMinutes.intValue = freeTrialMin.coerceIn(5, 14400)
        syncIntervalMinutes.intValue = syncMin.coerceIn(15, 1440)
        nextAdAfterMs.longValue = nextAdAtMs
        backendForceLock.value = forceLock
        prefs?.edit()
            ?.putBoolean("adEnabled", enabled)
            ?.putString("adUrl", adUrl.value)
            ?.putString("stepDurations", cleanSteps.joinToString(","))
            ?.putInt("adWatchSeconds", adWatchSeconds.intValue)
            ?.putInt("unlockMinutes", unlockMinutes.intValue)
            ?.putInt("freeTrialMinutes", freeTrialMinutes.intValue)
            ?.putInt("syncIntervalMinutes", syncIntervalMinutes.intValue)
            ?.putLong("nextAdAfterMs", nextAdAtMs)
            ?.putBoolean("backendForceLock", forceLock)
            ?.apply()
    }

    fun applyServerDeviceState(serverUnlockedUntilMs: Long, forceLock: Boolean) {
        // Server is the authoritative source of truth — survives Clear Data & Uninstall/Reinstall!
        unlockedUntilMs.longValue = serverUnlockedUntilMs.coerceAtLeast(0L)
        backendForceLock.value = forceLock
        prefs?.edit()
            ?.putLong("unlockedUntilMs", unlockedUntilMs.longValue)
            ?.putBoolean("backendForceLock", forceLock)
            ?.apply()
    }

    fun markReleaseSeen(code: Int) {
        lastSeenVersionCode.intValue = code
        prefs?.edit()?.putInt("lastSeenVersionCode", code)?.apply()
    }

    fun markNotifSeen(id: String) {
        if (!seenNotifIds.contains(id)) {
            seenNotifIds.add(id)
            prefs?.edit()?.putStringSet("seenNotifIds", seenNotifIds.toSet())?.apply()
        }
    }
}
