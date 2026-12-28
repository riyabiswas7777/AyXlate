package ayx.translate

import android.content.Context
import android.content.SharedPreferences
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
    val partnerLang = mutableStateOf("es")
    val autoDetectSource = mutableStateOf(true)
    val autoTranslate = mutableStateOf(true)
    val floatingPillEnabled = mutableStateOf(true)
    val darkMode = mutableStateOf(true)
    val paletteId = mutableStateOf("mono_oled")
    val loadingShapeSet = mutableIntStateOf(0)
    val loadingShapesOn = mutableStateOf(true)
    val uiLang = mutableStateOf("en")

    // Backend-driven ad-watch unlock state (default 60s / 1 min)
    val adEnabled = mutableStateOf(true)
    val adUrl = mutableStateOf("https://imayx.in/ayxlate/unlock")
    val adWatchSeconds = mutableIntStateOf(60)
    val unlockMinutes = mutableIntStateOf(60)
    val unlockedUntilMs = mutableLongStateOf(0L)
    val nextAdAfterMs = mutableLongStateOf(0L)
    val totalAdsWatched = mutableIntStateOf(0)
    val backendForceLock = mutableStateOf(false)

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
            p.edit()
                .putBoolean("initialized", true)
                .putStringSet("enabledApps", seed)
                .putLong("unlockedUntilMs", System.currentTimeMillis() + 30L * 60L * 1000L) // 30-min welcome trial
                .apply()
        }

        enabledApps.clear()
        enabledApps.addAll(p.getStringSet("enabledApps", emptySet()).orEmpty().sorted())
        myLang.value = p.getString("myLang", "en") ?: "en"
        partnerLang.value = p.getString("partnerLang", "es") ?: "es"
        autoDetectSource.value = p.getBoolean("autoDetectSource", true)
        autoTranslate.value = p.getBoolean("autoTranslate", true)
        floatingPillEnabled.value = p.getBoolean("floatingPillEnabled", true)
        darkMode.value = p.getBoolean("darkMode", true)
        paletteId.value = p.getString("paletteId", "mono_oled") ?: "mono_oled"
        loadingShapeSet.intValue = p.getInt("loadingShapeSet", 0)
        loadingShapesOn.value = p.getBoolean("loadingShapesOn", true)
        uiLang.value = p.getString("uiLang", detectDefaultUiLang()) ?: "en"

        adEnabled.value = p.getBoolean("adEnabled", true)
        adUrl.value = p.getString("adUrl", "https://imayx.in/ayxlate/unlock") ?: "https://imayx.in/ayxlate/unlock"
        val storedWatch = p.getInt("adWatchSeconds", 60).coerceIn(5, 300)
        // One-time bump from old 15s default to 60s (1 min)
        if (p.getInt("adWatchSecMigratedV2", 0) == 0) {
            val bumped = if (storedWatch <= 15) 60 else storedWatch
            adWatchSeconds.intValue = bumped
            p.edit().putInt("adWatchSeconds", bumped).putInt("adWatchSecMigratedV2", 1).apply()
        } else {
            adWatchSeconds.intValue = storedWatch
        }
        unlockMinutes.intValue = p.getInt("unlockMinutes", 60).coerceIn(5, 1440)
        unlockedUntilMs.longValue = p.getLong("unlockedUntilMs", 0L)
        nextAdAfterMs.longValue = p.getLong("nextAdAfterMs", 0L)
        totalAdsWatched.intValue = p.getInt("totalAdsWatched", 0)
        backendForceLock.value = p.getBoolean("backendForceLock", false)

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
    }

    fun setPartnerLang(code: String) {
        partnerLang.value = code
        prefs?.edit()?.putString("partnerLang", code)?.apply()
    }

    fun swapLanguages() {
        val a = myLang.value
        val b = partnerLang.value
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

    fun grantAdUnlock(extraMinutes: Int = unlockMinutes.intValue) {
        val now = System.currentTimeMillis()
        val until = maxOf(unlockedUntilMs.longValue, now) + extraMinutes.coerceIn(5, 1440) * 60_000L
        unlockedUntilMs.longValue = until
        backendForceLock.value = false
        totalAdsWatched.intValue += 1
        prefs?.edit()
            ?.putLong("unlockedUntilMs", until)
            ?.putBoolean("backendForceLock", false)
            ?.putInt("totalAdsWatched", totalAdsWatched.intValue)
            ?.apply()
    }

    fun applyRemoteAdConfig(
        enabled: Boolean,
        url: String,
        watchSec: Int,
        unlockMin: Int,
        nextAdAtMs: Long,
        forceLock: Boolean,
    ) {
        adEnabled.value = enabled
        if (url.startsWith("https://") || url.startsWith("http://")) adUrl.value = url
        adWatchSeconds.intValue = watchSec.coerceIn(5, 300)
        unlockMinutes.intValue = unlockMin.coerceIn(5, 1440)
        nextAdAfterMs.longValue = nextAdAtMs
        backendForceLock.value = forceLock
        prefs?.edit()
            ?.putBoolean("adEnabled", enabled)
            ?.putString("adUrl", adUrl.value)
            ?.putInt("adWatchSeconds", adWatchSeconds.intValue)
            ?.putInt("unlockMinutes", unlockMinutes.intValue)
            ?.putLong("nextAdAfterMs", nextAdAtMs)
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
