package ayx.translate

import android.accessibilityservice.AccessibilityService
import android.annotation.SuppressLint
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.text.TextUtils
import android.util.TypedValue
import android.view.Display
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.compose.runtime.mutableStateOf
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume
import kotlin.math.abs

/**
 * Live In-Place Screen Translator AccessibilityService:
 * - Reads BOTH node.text and node.contentDescription (unlocks Facebook, Instagram, Threads, WhatsApp, Telegram).
 * - Filters strictly to user-enabled apps, ignores passwords, timestamps, URLs & unchanged proper names (e.g. "Raju").
 * - Auto-detects language BOTH ways:
 *     * If detected != myLang -> translates to myLang.
 *     * If detected == myLang -> translates to partnerLang (so English screens still translate when EN <-> HI is picked!).
 * - Renders soft frosted-white rounded translation chips directly over each detected text box
 *   using a pass-through FLAG_NOT_TOUCHABLE overlay (never blocks scrolling or taps!).
 * - Smoothly fades chips out while scrolling and fades fresh chips back in 220ms after scroll stops.
 * - Steady non-blinking draggable floating pill: tap = toggle live screen translate, long-press = reply translator.
 */
class AyXlateAccessibilityService : AccessibilityService() {

    companion object {
        val isServiceActive = mutableStateOf(false)
        @Volatile var instance: AyXlateAccessibilityService? = null

        fun isAccessibilityEnabled(ctx: android.content.Context): Boolean {
            if (isServiceActive.value) return true
            val enabled = runCatching {
                Settings.Secure.getString(ctx.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES)
            }.getOrNull().orEmpty()
            return enabled.contains("${ctx.packageName}/${AyXlateAccessibilityService::class.java.name}")
        }
    }

    private data class TextBlock(
        val original: String,
        val rect: Rect,
        val isLarge: Boolean,
        val hasOwnText: Boolean = true,
        val translated: String = "",
    )

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val mainHandler = Handler(Looper.getMainLooper())
    private var wm: WindowManager? = null
    private var pillView: FrameLayout? = null
    private val pillViews = LinkedHashSet<View>()
    private var pillAddedAtMs = 0L
    private var pillIcon: ImageView? = null
    private var pillGlyph: TextView? = null
    private var pillLp: WindowManager.LayoutParams? = null
    private var liveCanvas: FrameLayout? = null
    private data class InlineActionRef(
        val text: String,
        val screenRect: Rect,
        val playIcon: ImageView,
        val copyIcon: ImageView,
        val chipTxtColor: Int,
    )
    private val hitPool = ArrayList<View>(16)
    private val hitLpPool = ArrayList<WindowManager.LayoutParams>(16)
    private val hitRefs = ArrayList<InlineActionRef>(16)
    private var replySheet: View? = null
    private var activePkg: String = ""
    private var liveOn = false
    private var scanJob: Job? = null
    private var pendingScanRunnable: Runnable? = null
    private var hidePillRunnable: Runnable? = null
    private var lastPillX = 0
    private var lastPillY = 0
    private var touchSlopPx = 0
    private var lastTranslatedReply = ""
    private var lastChipSignature = ""
    private var notifiedDownloadingModel = false
    @Volatile private var lastForeignLang = ""
    @Volatile private var sawPendingModelThisScan = false
    private var emptyAutoHintShownThisToggle = false
    private var lastOcrAtMs = 0L
    private var ocrAllowedThisScan = true
    @Volatile private var ocrBusy = false
    private var lastRenderedItems: List<TextBlock> = emptyList()
    private val ignoredSystemPkgs = setOf(
        "com.android.systemui",
        "android",
        "com.google.android.gms",
        "com.google.android.permissioncontroller",
        "com.google.android.providers.media",
        "com.google.android.apps.wellbeing",
    )

    private var notifiedMissingRomanModel = false
    private fun realScreenSize(): Pair<Int, Int> {
        val w = wm ?: return resources.displayMetrics.widthPixels to resources.displayMetrics.heightPixels
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val b = w.maximumWindowMetrics.bounds
            b.width().coerceAtLeast(1) to b.height().coerceAtLeast(1)
        } else {
            val dm = android.util.DisplayMetrics()
            @Suppress("DEPRECATION")
            w.defaultDisplay?.getRealMetrics(dm)
            dm.widthPixels.coerceAtLeast(1) to dm.heightPixels.coerceAtLeast(1)
        }
    }

    private fun isIgnoredPackage(pkg: String): Boolean {
        if (pkg.isBlank() || pkg in ignoredSystemPkgs) return true
        val l = pkg.lowercase()
        return l.contains("inputmethod") || l.contains("keyboard") || l.contains("gboard") || l.contains("honeyboard")
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        AppGuard.verify(applicationContext)
        AppPrefs.init(applicationContext)
        Lang.code.value = AppPrefs.uiLang.value
        wm = getSystemService(WINDOW_SERVICE) as WindowManager
        touchSlopPx = maxOf(ViewConfiguration.get(this).scaledTouchSlop, dp(14))
        isServiceActive.value = true
        instance = this
        lastPillX = dp(10)
        lastPillY = dp(240)
        val initPkg = runCatching { rootInActiveWindow?.packageName?.toString().orEmpty() }.getOrDefault("")
        if (initPkg.isNotBlank() && initPkg != packageName && AppPrefs.floatingPillEnabled.value && AppPrefs.isAppEnabled(initPkg)) {
            activePkg = initPkg
            ensurePillShown()
        }
        // Refresh already-downloaded models only (never silently downloads extra models!).
        TranslateEngine.prewarmPairAsync(AppPrefs.myLang.value, AppPrefs.partnerLang.value)
    }

    private fun isLauncherPackage(pkg: String): Boolean {
        val l = pkg.lowercase()
        return l.contains("launcher") || l.contains("trebuchet") || l.contains("home") && l.contains("android")
    }

    private fun forceHideEverything() {
        cancelRemovePill()
        hideReplySheet()
        clearLiveChips(immediate = true)
        liveOn = false
        lastChipSignature = ""
        activePkg = ""
        scanJob?.cancel()
        pendingScanRunnable?.let { mainHandler.removeCallbacks(it) }
        removePill()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        val v = pillView ?: return
        val lp = pillLp ?: return
        val sz = lp.width.coerceAtLeast(dp(50))
        lp.x = lastPillX.coerceIn(dp(6), (resources.displayMetrics.widthPixels - sz - dp(6)).coerceAtLeast(dp(6)))
        lp.y = lastPillY.coerceIn(dp(72), (resources.displayMetrics.heightPixels - sz - dp(72)).coerceAtLeast(dp(72)))
        lastPillX = lp.x
        lastPillY = lp.y
        runCatching { wm?.updateViewLayout(v, lp) }
    }

    override fun onDestroy() {
        super.onDestroy()
        TranslateEngine.onModelDownloadStarted = null
        TranslateEngine.onModelDownloadComplete = null
        VoiceManager.release()
        removeAllOverlays()
        scope.cancel()
        isServiceActive.value = false
        if (instance === this) instance = null
    }

    override fun onInterrupt() {}

    fun onLanguagePairChanged() {
        mainHandler.post {
            notifiedDownloadingModel = false
            emptyAutoHintShownThisToggle = false
            lastChipSignature = ""
            ocrAllowedThisScan = true
            if (liveOn) {
                fadeOutChips()
                scheduleScan(80L)
            }
        }
    }

    fun onStyleChanged() {
        mainHandler.post {
            if (liveOn && lastRenderedItems.isNotEmpty()) {
                renderLiveChips(lastRenderedItems, animateFade = false)
            }
        }
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null) return
        val pkg = event.packageName?.toString().orEmpty()
        val cls = event.className?.toString().orEmpty()
        // CRITICAL: Never let Toasts (including our OWN app's Toast!) kill the pill or reset liveOn!
        if (cls.contains("Toast", ignoreCase = true) || isIgnoredPackage(pkg)) return

        if (pkg == packageName) {
            // Only hide when the user genuinely returns to Screen Translate's fullscreen MainActivity!
            if (event.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED &&
                event.isFullScreen &&
                cls.contains("MainActivity", ignoreCase = true)
            ) {
                forceHideEverything()
            }
            return
        }

        if (!AppPrefs.floatingPillEnabled.value) {
            forceHideEverything()
            return
        }

        if (!AppPrefs.isAppEnabled(pkg)) {
            // Only hide when switching to a FULLSCREEN non-enabled app or Home Launcher!
            if (event.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED &&
                (event.isFullScreen || isLauncherPackage(pkg))
            ) {
                forceHideEverything()
            }
            return
        }

        cancelRemovePill()
        activePkg = pkg
        ensurePillShown()

        if (!liveOn) return

        when (event.eventType) {
            AccessibilityEvent.TYPE_VIEW_SCROLLED -> {
                lastChipSignature = ""
                ocrAllowedThisScan = true
                fadeOutChips(immediate = true)
                scheduleScan(360L)
            }
            AccessibilityEvent.TYPE_VIEW_CLICKED -> {
                lastChipSignature = ""
                ocrAllowedThisScan = true
                scheduleScan(260L)
            }
            AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED -> {
                if (event.isFullScreen) {
                    lastChipSignature = ""
                    ocrAllowedThisScan = true
                    fadeOutChips(immediate = true)
                    scheduleScan(320L)
                }
            }
            AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED -> {
                // Never cancel an in-flight translation wave on animated content ticks!
                if (scanJob?.isActive != true) {
                    ocrAllowedThisScan = false
                    scheduleScan(550L)
                }
            }
        }
    }

    private fun overlayType(): Int =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP_MR1) {
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }

    private fun dp(v: Int): Int = TypedValue.applyDimension(
        TypedValue.COMPLEX_UNIT_DIP,
        v.toFloat(),
        resources.displayMetrics,
    ).toInt()

    private fun dpF(v: Float): Float = TypedValue.applyDimension(
        TypedValue.COMPLEX_UNIT_DIP,
        v,
        resources.displayMetrics,
    )

    private fun cancelRemovePill() {
        hidePillRunnable?.let { mainHandler.removeCallbacks(it) }
        hidePillRunnable = null
    }

    private fun scheduleRemovePill(delayMs: Long) {
        cancelRemovePill()
        val r = Runnable {
            removePill()
        }
        hidePillRunnable = r
        mainHandler.postDelayed(r, delayMs)
    }

    private fun updatePillAppearance() {
        val bg = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(if (liveOn) Color.parseColor("#F525D366") else Color.parseColor("#FF000000"))
            setStroke(dp(1), if (liveOn) Color.parseColor("#E6FFFFFF") else Color.parseColor("#55FFFFFF"))
        }
        pillView?.background = bg
        if (liveOn) {
            pillIcon?.visibility = View.GONE
            pillGlyph?.visibility = View.VISIBLE
            pillGlyph?.setTextColor(Color.parseColor("#08100B"))
            pillGlyph?.text = "ON"
        } else {
            pillIcon?.visibility = View.VISIBLE
            pillGlyph?.visibility = View.GONE
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun ensurePillShown() {
        if (!AppPrefs.floatingPillEnabled.value) {
            forceHideEverything()
            return
        }
        val existing = pillView
        if (existing != null) {
            val attaching = System.currentTimeMillis() - pillAddedAtMs < 1500L
            if (existing.isAttachedToWindow || attaching) {
                existing.visibility = View.VISIBLE
                existing.alpha = 0.96f
                return
            }
            removePill()
        }
        val w = wm ?: return
        if (pillViews.isNotEmpty()) removePill()
        val sz = dp(50)
        val container = FrameLayout(this).apply {
            elevation = dp(10).toFloat()
            alpha = 0.96f
            clipToOutline = true
        }
        val logo = ImageView(this).apply {
            setImageResource(R.drawable.ic_brand_logo)
            scaleType = ImageView.ScaleType.CENTER_CROP
            setPadding(dp(2), dp(2), dp(2), dp(2))
        }
        val glyph = TextView(this).apply {
            text = "ON"
            textSize = 13f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            gravity = Gravity.CENTER
            visibility = View.GONE
        }
        container.addView(logo, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        container.addView(glyph, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        pillView = container
        pillIcon = logo
        pillGlyph = glyph
        pillAddedAtMs = System.currentTimeMillis()
        updatePillAppearance()

        val maxW = (resources.displayMetrics.widthPixels - sz - dp(6)).coerceAtLeast(dp(6))
        val maxH = (resources.displayMetrics.heightPixels - sz - dp(80)).coerceAtLeast(dp(80))
        val lp = WindowManager.LayoutParams(
            sz,
            sz,
            overlayType(),
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.END
            x = lastPillX.coerceIn(dp(6), maxW)
            y = lastPillY.coerceIn(dp(80), maxH)
        }
        pillLp = lp

        var downX = 0f
        var downY = 0f
        var startX = 0
        var startY = 0
        var moved = false
        var longFired = false
        val longPressRunnable = Runnable {
            if (!moved) {
                longFired = true
                showReplySheet()
            }
        }

        container.setOnTouchListener { _, ev ->
            when (ev.action) {
                MotionEvent.ACTION_DOWN -> {
                    downX = ev.rawX; downY = ev.rawY
                    startX = lp.x; startY = lp.y
                    moved = false
                    longFired = false
                    container.animate().scaleX(0.90f).scaleY(0.90f).setDuration(90L).start()
                    mainHandler.postDelayed(longPressRunnable, 480L)
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = (downX - ev.rawX).toInt()
                    val dy = (ev.rawY - downY).toInt()
                    val slop = if (touchSlopPx > 0) touchSlopPx else dp(14)
                    if (abs(dx) > slop || abs(dy) > slop) {
                        moved = true
                        mainHandler.removeCallbacks(longPressRunnable)
                    }
                    if (moved) {
                        lp.x = (startX + dx).coerceIn(dp(4), resources.displayMetrics.widthPixels - sz - dp(4))
                        lp.y = (startY + dy).coerceIn(dp(60), resources.displayMetrics.heightPixels - sz - dp(60))
                        lastPillX = lp.x
                        lastPillY = lp.y
                        runCatching { w.updateViewLayout(container, lp) }
                    }
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    mainHandler.removeCallbacks(longPressRunnable)
                    container.animate().scaleX(1f).scaleY(1f).setDuration(140L).start()
                    if (!moved && !longFired && ev.action == MotionEvent.ACTION_UP) {
                        toggleLiveTranslate()
                    }
                    true
                }
                else -> false
            }
        }
        val added = runCatching {
            w.addView(container, lp)
            pillViews.add(container)
            true
        }.getOrDefault(false)
        if (!added) {
            pillView = null
            pillIcon = null
            pillGlyph = null
            pillLp = null
            pillAddedAtMs = 0L
        }
    }

    private fun removePill() {
        val toRemove = ArrayList<View>(pillViews)
        pillView?.let { if (!toRemove.contains(it)) toRemove.add(it) }
        for (v in toRemove) {
            runCatching { wm?.removeViewImmediate(v) }
                .onFailure { runCatching { wm?.removeView(v) } }
        }
        pillViews.clear()
        pillView = null
        pillIcon = null
        pillGlyph = null
        pillLp = null
        pillAddedAtMs = 0L
    }

    private fun toggleLiveTranslate() {
        if (!liveOn) {
            if (!AppPrefs.isTranslationUnlocked()) {
                val unlockIntent = Intent(this, MainActivity::class.java).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                    putExtra("open_ad_unlock", true)
                }
                Toast.makeText(this, "Watch a 1-min ad in browser via Screen Translate to unlock", Toast.LENGTH_SHORT).show()
                runCatching { startActivity(unlockIntent) }
                return
            }
            liveOn = true
            lastChipSignature = ""
            notifiedDownloadingModel = false
            sawPendingModelThisScan = false
            emptyAutoHintShownThisToggle = false
            ocrAllowedThisScan = true
            updatePillAppearance()
            ensureLiveCanvas()
            scheduleScan(20L)
        } else {
            liveOn = false
            lastChipSignature = ""
            updatePillAppearance()
            scanJob?.cancel()
            pendingScanRunnable?.let { mainHandler.removeCallbacks(it) }
            clearLiveChips(immediate = false)
        }
    }

    private fun ensureLiveCanvas() {
        if (liveCanvas != null) return
        val w = wm ?: return
        val canvas = FrameLayout(this)
        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            overlayType(),
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
                fitInsetsTypes = 0
            } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }
        runCatching {
            w.addView(canvas, lp)
            liveCanvas = canvas
            // Keep the draggable floating pill ABOVE liveCanvas so chips never cover the ON button!
            val pv = pillView
            val plp = pillLp
            if (pv != null && plp != null) {
                runCatching { w.removeViewImmediate(pv) }
                runCatching {
                    w.addView(pv, plp)
                    pillViews.clear()
                    pillViews.add(pv)
                }
            }
        }
    }

    private fun hideHitTargets() {
        hitRefs.clear()
        for (v in hitPool) {
            if (v.visibility != View.GONE) v.visibility = View.GONE
        }
    }

    private fun destroyHitPool() {
        hitRefs.clear()
        val w = wm
        for (v in hitPool) {
            runCatching { w?.removeViewImmediate(v) }
        }
        hitPool.clear()
        hitLpPool.clear()
    }

    private fun removeLiveCanvas() {
        destroyHitPool()
        val v = liveCanvas ?: return
        runCatching { wm?.removeView(v) }
        liveCanvas = null
    }

    private fun fadeOutChips(immediate: Boolean = false) {
        hideHitTargets()
        val c = liveCanvas ?: return
        if (c.childCount == 0 && c.visibility != View.VISIBLE) return
        c.animate().cancel()
        if (immediate) {
            c.visibility = View.INVISIBLE
            c.alpha = 0f
            return
        }
        c.animate().alpha(0f).setDuration(90L).withEndAction {
            c.removeAllViews()
        }.start()
    }

    private fun clearLiveChips(immediate: Boolean) {
        hideHitTargets()
        val c = liveCanvas ?: return
        c.animate().cancel()
        if (immediate) {
            c.removeAllViews()
            c.alpha = 1f
            c.visibility = View.VISIBLE
        } else {
            c.animate().alpha(0f).setDuration(130L).withEndAction {
                c.removeAllViews()
                c.alpha = 1f
                c.visibility = View.VISIBLE
            }.start()
        }
    }

    private fun scheduleScan(delayMs: Long) {
        pendingScanRunnable?.let { mainHandler.removeCallbacks(it) }
        val r = Runnable { performLiveScan() }
        pendingScanRunnable = r
        mainHandler.postDelayed(r, delayMs)
    }

    private val uiNoiseDescriptions = setOf(
        "back", "search", "camera", "menu", "home", "notifications", "notification",
        "profile picture", "cover photo", "navigate up", "more options", "close",
        "add", "double tap to activate", "edit", "share", "like", "comment", "react", "reacts",
        "mute", "unmute", "mute audio", "mute sound", "sound on", "sound off",
        "audio on", "audio off", "write a comment", "write a comment...", "write a comment…",
        "add a comment", "add a comment...", "type a message", "search facebook",
        "like button", "reply button", "comment button", "share button",
    )

    private val talkBackSkipPhrases = listOf(
        "profile picture", "profile photo", "cover photo",
        "more for ", "more options", "comment on ", "share post",
        "react to ", "double tap", "double-tap", "tap and hold", "press and hold",
        "to react", "reaction tray", "change reaction", "reactions:", "reaction:",
        "to activate", "reply to ", "go to profile", "view profile",
        "open menu", "like button", "share button", "reply button", "comment button",
        "send button", "close button", "more button", ", button", " button.", " button,",
        "sticker,", "avatar is ", "unseen story", "'s story", ", story,", "story, active",
        "mute audio", "mute sound", "unmute", "sound on", "sound off", "audio on", "audio off",
        "play video", "pause video", "send a gift", "shared with:", "may be an image",
        "open photo", "open video", "expand photo", "view full photo", "featured collection",
        "photo description", "write a comment", "add a comment", "view comments",
        "double tap and hold", "to show reaction",
    )

    private val photoOfRe = Regex("""photo\s+\d+\s+of\s+\d+""", RegexOption.IGNORE_CASE)

    private fun normalizeForFilter(s: String): String =
        s.replace('\u00A0', ' ')
            .replace('\u2010', '-')
            .replace('\u2011', '-')
            .replace('\u2012', '-')
            .replace('\u2013', '-')
            .replace('\u2014', '-')
            .replace('\u2015', '-')
            .lowercase()
            .trim()

    private val activeAgoRe = Regex("""active\s+\d+\s*(m|h|d|min|mins|minute|minutes|hr|hrs|hour|hours|day|days)\s+ago""", RegexOption.IGNORE_CASE)

    private fun isNameFollowRow(s: String): Boolean {
        val l = s.lowercase()
        return (l.endsWith(" · follow") || l.endsWith(" • follow") || l.endsWith(" · following") || l.endsWith(" • following")) && s.length <= 44
    }

    private val tabPosSuffixRe = Regex(""",\s*(tab\s+)?\d+\s+of\s+\d+.*$""", RegexOption.IGNORE_CASE)
    private val selectedSuffixRe = Regex(""",\s*(selected|not selected|new).*$""", RegexOption.IGNORE_CASE)

    /**
     * Strictly rejects screen-reader-only descriptions on buttons, stickers, avatars, stories & nav tabs
     * REGARDLESS of length (while keeping all real post/comment text untouched!).
     */
    private fun cleanTalkBackDescription(desc: String, r: Rect): String? {
        val d = desc.trim()
        if (d.isEmpty()) return null
        val lower = normalizeForFilter(d)
        // Never chip top-bar nav icons or small action buttons carrying verbose TalkBack hints.
        if (r.top < dp(122) && lower.contains("tab ") && lower.contains(" of ")) return null
        if (r.width() <= dp(48) && r.height() <= dp(48) && d.length > 18) return null
        if (talkBackSkipPhrases.any { lower.contains(it) }) return null
        if (photoOfRe.containsMatchIn(lower)) return null
        if (activeAgoRe.containsMatchIn(lower)) return null
        // Skip hidden off-header accessibility descriptions that bleed onto sticky top tabs!
        if (r.top < dp(138) && r.height() >= dp(60)) return null
        if (lower.endsWith(" button") || (lower.startsWith("open ") && lower.contains("story"))) return null
        if (Regex("""^tab\s+\d+""", RegexOption.IGNORE_CASE).containsMatchIn(lower)) return null
        val stripped = d
            .replace(tabPosSuffixRe, "")
            .replace(selectedSuffixRe, "")
            .trim()
        val normStripped = normalizeForFilter(stripped)
        if (stripped.length <= 2 || normStripped in uiNoiseDescriptions) return null
        return stripped
    }

    private fun shouldSkipNodeText(s: String): Boolean {
        if (TranslateEngine.isNoiseText(s)) return true
        if (s.length <= 2) return true
        val lower = normalizeForFilter(s)
        if (lower in uiNoiseDescriptions || lower.startsWith("double tap")) return true
        if (talkBackSkipPhrases.any { lower.contains(it) }) return true
        if (activeAgoRe.containsMatchIn(lower)) return true
        if (isNameFollowRow(s)) return true
        if (s.startsWith("@") && !s.contains(' ')) return true
        if (Regex("""^[A-Za-z0-9._-]+$""").matches(s) && s.contains('.')) return true
        return false
    }

    private fun currentPillRect(): Rect? {
        val pv = pillView ?: return null
        if (pv.width <= 0 || pv.visibility != View.VISIBLE) return null
        val loc = IntArray(2)
        pv.getLocationOnScreen(loc)
        return Rect(loc[0] - dp(6), loc[1] - dp(6), loc[0] + pv.width + dp(6), loc[1] + pv.height + dp(6))
    }

    private fun isCenteredProfileHeading(raw: String, r: Rect, screenW: Int): Boolean {
        if (raw.contains(' ') || raw.length !in 2..18) return false
        if (!raw[0].isUpperCase() || !raw.all { it.isLetter() }) return false
        // Skip standalone centered profile name headings (e.g. "Raju" on Facebook profile).
        val centered = abs(r.centerX() - screenW / 2) <= dp(80)
        return centered && r.height() >= dp(18)
    }

    private fun isTopBarIconNoise(r: Rect): Boolean =
        r.top < dp(122) && r.width() <= dp(54) && r.height() <= dp(54)

    private fun overlapRatio(a: Rect, b: Rect): Float {
        val left = maxOf(a.left, b.left)
        val top = maxOf(a.top, b.top)
        val right = minOf(a.right, b.right)
        val bottom = minOf(a.bottom, b.bottom)
        if (right <= left || bottom <= top) return 0f
        val inter = (right - left).toFloat() * (bottom - top).toFloat()
        val smaller = minOf(a.width().toFloat() * a.height().toFloat(), b.width().toFloat() * b.height().toFloat())
        return if (smaller <= 0f) 0f else inter / smaller
    }

    private fun performLiveScan() {
        if (!liveOn) return
        val root = rootInActiveWindow ?: return
        val pkg = root.packageName?.toString().orEmpty()
        if (pkg == packageName || !AppPrefs.isAppEnabled(pkg)) return

        val (screenW, screenH) = realScreenSize()
        val minY = dp(4)
        val maxY = screenH

        val rawBlocks = ArrayList<TextBlock>()
        val seenKey = HashSet<String>()
        val rect = Rect()
        val pillRect = currentPillRect()

        // Unlimited visible-screen traversal (no node/block count caps — depth guard only prevents infinite cycles).
        fun walk(node: AccessibilityNodeInfo?, depth: Int) {
            if (node == null || depth > 80) return
            if (node.isVisibleToUser && !node.isPassword && !node.isEditable) {
                node.getBoundsInScreen(rect)
                val cls = node.className?.toString().orEmpty()
                val ownText = node.text?.takeIf { it.isNotBlank() }?.toString()?.trim().orEmpty()
                val isIconWidget = cls.contains("ImageButton") || cls.contains("Switch") || cls.contains("CheckBox")
                val descText = if (ownText.isEmpty() && !isIconWidget && node.childCount <= 4) {
                    val rawDesc = node.contentDescription?.takeIf { it.isNotBlank() }?.toString()?.trim().orEmpty()
                    cleanTalkBackDescription(rawDesc, rect).orEmpty()
                } else ""
                val raw = ownText.ifEmpty { descText }
                if (raw.isNotEmpty() && !shouldSkipNodeText(raw)) {
                    val tooTallContainer = ownText.isEmpty() && rect.height() > dp(160)
                    // Never drop a full-width row just because the floating ON button overlaps its right margin!
                    val buriedUnderPill = pillRect != null &&
                        Rect.intersects(pillRect, rect) &&
                        rect.left >= pillRect.left - dp(6) &&
                        rect.right <= pillRect.right + dp(6)
                    val underStickyHeaderDesc = ownText.isEmpty() && rect.top < dp(138)
                    if (!tooTallContainer && !buriedUnderPill && !underStickyHeaderDesc && !isTopBarIconNoise(rect) &&
                        rect.width() >= dp(18) && rect.height() >= dp(10) &&
                        rect.bottom > minY && rect.top < maxY && rect.right > 0 && rect.left < screenW &&
                        !isCenteredProfileHeading(raw, rect, screenW)
                    ) {
                        val key = "${rect.top / 16}|${rect.left / 24}|$raw"
                        if (seenKey.add(key)) {
                            rawBlocks.add(
                                TextBlock(
                                    original = raw,
                                    rect = Rect(rect),
                                    isLarge = rect.height() >= dp(30),
                                    hasOwnText = ownText.isNotEmpty(),
                                ),
                            )
                        }
                    }
                }
            }
            val count = node.childCount
            for (i in 0 until count) {
                val child = node.getChild(i) ?: continue
                walk(child, depth + 1)
            }
        }
        walk(root, 0)

        // Strict deduplication: keep exact single best node per visual text box (kills double/stacked chips!).
        val blocks = ArrayList<TextBlock>(rawBlocks.size)
        val prioritized = rawBlocks.sortedWith(
            compareByDescending<TextBlock> { it.hasOwnText && it.rect.height() <= dp(120) }
                .thenByDescending { if (it.hasOwnText) it.original.length else 0 }
                .thenBy { it.rect.width().toLong() * it.rect.height().toLong() },
        )
        for (candidate in prioritized) {
            val collides = blocks.any { existing ->
                val ov = overlapRatio(existing.rect, candidate.rect)
                ov > 0.45f || (ov > 0.28f && (
                    existing.original.contains(candidate.original, ignoreCase = true) ||
                        candidate.original.contains(existing.original, ignoreCase = true)
                    ))
            }
            if (!collides) blocks.add(candidate)
        }

        val wantOcr = Build.VERSION.SDK_INT >= Build.VERSION_CODES.R &&
            AppPrefs.ocrEnabled.value &&
            ocrAllowedThisScan &&
            !ocrBusy &&
            (System.currentTimeMillis() - lastOcrAtMs >= 2200L)

        if (blocks.isEmpty() && !wantOcr) {
            lastChipSignature = ""
            lastRenderedItems = emptyList()
            clearLiveChips(immediate = false)
            return
        }

        val my = AppPrefs.myLang.value
        val partner = AppPrefs.partnerLang.value
        val auto = AppPrefs.autoDetectSource.value
        if (!notifiedDownloadingModel &&
            (TranslateEngine.downloadedCodes[my] != true ||
                (partner != "auto" && TranslateEngine.downloadedCodes[partner] != true))
        ) {
            notifiedDownloadingModel = true
            val missing = if (TranslateEngine.downloadedCodes[my] != true) my else partner
            Toast.makeText(
                this,
                "Download ${TranslateEngine.labelFor(missing)} (~30 MB) in Models tab",
                Toast.LENGTH_SHORT,
            ).show()
        }

        sawPendingModelThisScan = false
        val doOcrNow = wantOcr
        ocrAllowedThisScan = false
        scanJob?.cancel()
        scanJob = scope.launch {
            val allBlocks = ArrayList<TextBlock>(blocks)
            val accumulated = ArrayList<TextBlock>(blocks.size + 16)

            // Capture raw image/video pixels BEFORE drawing chips (never reads our own chips!).
            val ocrDeferred = if (doOcrNow) {
                async { captureAndRecognizeScreenText(screenW, screenH, allBlocks) }
            } else null

            suspend fun translateList(list: List<TextBlock>): List<TextBlock> {
                val ordered = list.sortedWith(compareBy({ it.rect.top }, { it.rect.left }))
                val results = ArrayList<TextBlock>(ordered.size)
                for (chunk in ordered.chunked(24)) {
                    if (!liveOn) return results
                    val wave = withContext(Dispatchers.Default) {
                        chunk.map { blk ->
                            async {
                                withTimeoutOrNull(2500L) {
                                    val detected = if (auto || partner == "auto") {
                                        TranslateEngine.detectLanguage(blk.original) ?: TranslateEngine.inferScriptLang(blk.original)
                                    } else null
                                    val target: String
                                    val src: String
                                    if (partner == "auto") {
                                        if (detected == null || detected == my) return@withTimeoutOrNull null
                                        src = detected
                                        target = my
                                        lastForeignLang = detected
                                    } else {
                                        target = when {
                                            detected != null && detected != my -> my
                                            detected != null && detected == my && partner != my -> partner
                                            else -> my
                                        }
                                        src = detected ?: partner
                                    }
                                    if (src == target) return@withTimeoutOrNull null
                                    if (TranslateEngine.downloadedCodes[src] != true || TranslateEngine.downloadedCodes[target] != true) {
                                        sawPendingModelThisScan = true
                                        if (!notifiedMissingRomanModel && (src == "bn" || src == "hi") &&
                                            RomanTransliterator.isMostlyLatin(blk.original) &&
                                            TranslateEngine.downloadedCodes[src] != true
                                        ) {
                                            notifiedMissingRomanModel = true
                                            mainHandler.post {
                                                Toast.makeText(
                                                    this@AyXlateAccessibilityService,
                                                    "Download ${TranslateEngine.labelFor(src)} (~30 MB) in Models tab for Roman text",
                                                    Toast.LENGTH_LONG,
                                                ).show()
                                            }
                                        }
                                    }
                                    val out = TranslateEngine.translate(blk.original, src, target)?.trim().orEmpty()
                                    if (out.isEmpty() || out.equals(blk.original, ignoreCase = true)) null
                                    else blk.copy(translated = out)
                                }
                            }
                        }.awaitAll().filterNotNull()
                    }
                    results.addAll(wave)
                }
                return results
            }

            // Phase 1: fast AccessibilityNodeInfo scan -> ONE smooth render pass (zero chunk thrashing/lag!).
            val phase1 = translateList(blocks)
            if (!liveOn) return@launch
            if (phase1.isNotEmpty()) {
                accumulated.addAll(phase1)
                val sig = accumulated.joinToString("\n") { "${it.rect.left},${it.rect.top}:${it.translated}" }
                if (sig != lastChipSignature || (liveCanvas?.childCount ?: 0) == 0) {
                    lastChipSignature = sig
                    renderLiveChips(accumulated.toList(), animateFade = true)
                }
            }

            // Phase 2: merge OCR lines found inside images, cover photos & videos (strict dedup on REAL screen coords!).
            val ocrBlocks = ocrDeferred?.await().orEmpty()
            if (liveOn && ocrBlocks.isNotEmpty()) {
                val freshOcr = ocrBlocks.filter { ob ->
                    accumulated.none { ex ->
                        overlapRatio(ex.rect, ob.rect) > 0.25f ||
                            (abs(ex.rect.centerY() - ob.rect.centerY()) < dp(48) &&
                                ex.original.equals(ob.original, ignoreCase = true))
                    } && blocks.none { b ->
                        overlapRatio(b.rect, ob.rect) > 0.25f ||
                            (abs(b.rect.centerY() - ob.rect.centerY()) < dp(48) &&
                                b.original.equals(ob.original, ignoreCase = true))
                    }
                }
                if (freshOcr.isNotEmpty()) {
                    val phase2 = translateList(freshOcr)
                    if (liveOn && phase2.isNotEmpty()) {
                        accumulated.addAll(phase2)
                        val sig = accumulated.joinToString("\n") { "${it.rect.left},${it.rect.top}:${it.translated}" }
                        if (sig != lastChipSignature) {
                            lastChipSignature = sig
                            renderLiveChips(accumulated.toList(), animateFade = phase1.isEmpty())
                        }
                    }
                }
            }

            if (liveOn && accumulated.isEmpty() && partner == "auto" && !sawPendingModelThisScan && !emptyAutoHintShownThisToggle) {
                emptyAutoHintShownThisToggle = true
                Toast.makeText(
                    this@AyXlateAccessibilityService,
                    "Already in ${TranslateEngine.labelFor(my)} · Change Me language to translate",
                    Toast.LENGTH_LONG,
                ).show()
            }
        }
    }

    private suspend fun captureAndRecognizeScreenText(
        screenW: Int,
        screenH: Int,
        existingBlocks: List<TextBlock>,
    ): List<TextBlock> {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return emptyList()
        if (ocrBusy) return emptyList()
        ocrBusy = true
        lastOcrAtMs = System.currentTimeMillis()
        var bmp: Bitmap? = null
        try {
            val canvas = liveCanvas
            val wasVisible = canvas?.visibility == View.VISIBLE && canvas.childCount > 0 && canvas.alpha > 0.05f
            if (wasVisible) canvas?.visibility = View.INVISIBLE
            delay(60L)
            bmp = suspendCancellableCoroutine<Bitmap?> { cont ->
                runCatching {
                    takeScreenshot(
                        Display.DEFAULT_DISPLAY,
                        mainExecutor,
                        object : TakeScreenshotCallback {
                            override fun onSuccess(result: ScreenshotResult) {
                                val soft = runCatching {
                                    val hw = result.hardwareBuffer
                                    try {
                                        val wrapped = Bitmap.wrapHardwareBuffer(hw, result.colorSpace)
                                        val copy = wrapped?.copy(Bitmap.Config.ARGB_8888, false)
                                        wrapped?.recycle()
                                        if (copy != null && copy.width > 900) {
                                            val nh = (copy.height * (900f / copy.width)).toInt().coerceAtLeast(1)
                                            val scaled = Bitmap.createScaledBitmap(copy, 900, nh, true)
                                            if (scaled !== copy) copy.recycle()
                                            scaled
                                        } else copy
                                    } finally {
                                        hw.close()
                                    }
                                }.getOrNull()
                                if (cont.isActive) cont.resume(soft)
                            }
                            override fun onFailure(errorCode: Int) {
                                if (cont.isActive) cont.resume(null)
                            }
                        },
                    )
                }.onFailure {
                    if (cont.isActive) cont.resume(null)
                }
            }
            if (wasVisible) canvas?.visibility = View.VISIBLE
            val captured = bmp ?: return emptyList()
            val lines = OcrEngine.recognizeLines(applicationContext, captured, screenW, screenH)
            val pillRect = Rect()
            val hasPill = pillView?.let { pv ->
                val loc = IntArray(2)
                pv.getLocationOnScreen(loc)
                pillRect.set(loc[0] - dp(8), loc[1] - dp(8), loc[0] + pv.width + dp(8), loc[1] + pv.height + dp(8))
                pv.width > 0
            } ?: false
            return lines.mapNotNull { ob ->
                if (hasPill && Rect.intersects(pillRect, ob.screenRect) &&
                    ob.screenRect.left >= pillRect.left - dp(6) &&
                    ob.screenRect.right <= pillRect.right + dp(6)
                ) return@mapNotNull null
                if (isTopBarIconNoise(ob.screenRect)) return@mapNotNull null
                if (ob.text.length <= 2) return@mapNotNull null
                if (shouldSkipNodeText(ob.text)) return@mapNotNull null
                if (existingBlocks.any {
                        overlapRatio(it.rect, ob.screenRect) > 0.25f ||
                            (abs(it.rect.centerY() - ob.screenRect.centerY()) < dp(48) &&
                                it.original.equals(ob.text, ignoreCase = true))
                    }
                ) return@mapNotNull null
                if (isCenteredProfileHeading(ob.text, ob.screenRect, screenW)) return@mapNotNull null
                TextBlock(
                    original = ob.text,
                    rect = ob.screenRect,
                    isLarge = ob.screenRect.height() >= dp(30),
                    hasOwnText = true,
                )
            }
        } finally {
            liveCanvas?.visibility = View.VISIBLE
            bmp?.let { if (!it.isRecycled) it.recycle() }
            ocrBusy = false
        }
    }

    private fun renderLiveChips(items: List<TextBlock>, animateFade: Boolean = true) {
        lastRenderedItems = items
        ensureLiveCanvas()
        val canvas = liveCanvas ?: return
        val loc = IntArray(2)
        canvas.getLocationOnScreen(loc)
        val offX = loc[0]
        val offY = loc[1]
        val (screenW, screenH) = realScreenSize()

        val chipBg = AppPrefs.resolvedChipBgColor()
        val chipTxt = AppPrefs.resolvedChipTextColor()
        val isDarkChip = ((Color.red(chipBg) * 299 + Color.green(chipBg) * 587 + Color.blue(chipBg) * 114) / 1000) < 128
        val chipStroke = if (isDarkChip) Color.parseColor("#33FFFFFF") else Color.parseColor("#1F000000")

        canvas.animate().cancel()
        canvas.removeAllViews()
        canvas.visibility = View.VISIBLE
        hideHitTargets()
        if (animateFade) canvas.alpha = 0f else canvas.alpha = 1f

        val pillRect = currentPillRect()
        val sorted = items.sortedWith(compareByDescending<TextBlock> { it.hasOwnText }.thenBy { it.rect.top }.thenBy { it.rect.left })
        val placedRects = ArrayList<Rect>(sorted.size)
        val placedTexts = ArrayList<Pair<Int, String>>(sorted.size)
        val inlineActions = ArrayList<InlineActionRef>(16)
        val inlineCtrlW = dp(48)

        for (item in sorted) {
            val r = item.rect
            if (isTopBarIconNoise(r)) continue
            val buriedUnderPill = pillRect != null &&
                Rect.intersects(pillRect, r) &&
                r.left >= pillRect.left - dp(6) &&
                r.right <= pillRect.right + dp(6)
            if (buriedUnderPill) continue
            val normTxt = item.translated.trim().lowercase()
            // Never render duplicate translated phrase in the same vertical band!
            if (placedTexts.any { (cy, t) -> t == normTxt && abs(cy - r.centerY()) < dp(56) }) continue

            val padH = dp(7)
            val padV = dp(2)
            val baseSp = if (item.isLarge && item.original.length <= 26) 15.5f else 11.5f
            val textSp = (baseSp * AppPrefs.overlayTextScale.floatValue).coerceIn(8.5f, 24f)
            val tvTmp = TextView(this).apply { setTextSize(TypedValue.COMPLEX_UNIT_SP, textSp) }
            val singleTextW = tvTmp.paint.measureText(item.translated).toInt() + padH * 2 + dp(4)
            val shortSingle = item.translated.length <= 28 && r.height() <= dp(44) && !item.translated.contains('\n')

            val boxLeftBound = (r.left - offX).coerceIn(dp(4), (screenW - dp(40)).coerceAtLeast(dp(4)))
            // If this chip shares vertical band with the ON pill, clamp its right edge left of the ON pill
            // so "What's on your mind?" and "Not everyone asks..." translate cleanly instead of disappearing!
            val pillRowClamp = if (pillRect != null &&
                r.bottom > pillRect.top + offY &&
                r.top < pillRect.bottom + offY &&
                boxLeftBound < pillRect.left - offX - dp(40)
            ) {
                pillRect.left - offX - dp(6)
            } else {
                screenW - dp(4)
            }
            val maxAvailW = (pillRowClamp - boxLeftBound).coerceAtLeast(dp(40))

            // Put inline [▶ ⧉] on ALL readable chips that have space (skip only ultra-narrow sibling tabs like "रीलें/सभी").
            val showInlineActions = inlineActions.size < 16 &&
                item.translated.length >= 2 &&
                r.height() >= dp(12) &&
                maxAvailW >= dp(88) &&
                !(r.top < dp(140) && r.width() < dp(96))
            val extraIconW = if (showInlineActions) inlineCtrlW else 0

            // Hug actual text width tightly for short rows (NO more giant blank bars!),
            // and allow generous wrapped width/height for multi-line paragraphs so NO long text gets clipped!
            val desiredW = if (shortSingle) {
                (singleTextW + extraIconW).coerceIn(dp(28).coerceAtMost(maxAvailW), maxAvailW)
            } else {
                val baseW = maxOf(minOf(r.width(), maxAvailW), minOf(singleTextW + extraIconW, maxAvailW))
                baseW.coerceIn(dp(64).coerceAtMost(maxAvailW), maxAvailW)
            }

            // Only center genuinely narrow centered buttons/pills — NEVER center full-width author rows like "Raju"!
            val looksCentered = shortSingle && r.width() < (screenW * 0.55f).toInt() && (
                (r.width() > singleTextW + dp(36) && abs(r.centerX() - screenW / 2) <= dp(72)) ||
                    r.width() <= singleTextW + dp(16)
                )
            val leftPx = if (looksCentered) {
                (r.centerX() - offX - desiredW / 2).coerceIn(dp(4), (pillRowClamp - desiredW).coerceAtLeast(dp(4)))
            } else {
                boxLeftBound.coerceIn(dp(4), (pillRowClamp - desiredW).coerceAtLeast(dp(4)))
            }
            val targetH = r.height().coerceIn(dp(18), dp(36))

            val chipBox = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = GradientDrawable().apply {
                    cornerRadius = dpF(9f)
                    setColor(chipBg)
                    setStroke(dp(1), chipStroke)
                }
                setPadding(padH, padV, if (showInlineActions) dp(4) else padH, padV)
                minimumHeight = targetH
            }
            val labelTv = TextView(this).apply {
                text = item.translated
                setTextColor(chipTxt)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, textSp)
                typeface = Typeface.create(Typeface.DEFAULT, if (item.isLarge && item.original.length <= 26) Typeface.BOLD else Typeface.NORMAL)
                ellipsize = TextUtils.TruncateAt.END
                if (shortSingle) {
                    maxLines = 1
                    gravity = if (showInlineActions) Gravity.CENTER_VERTICAL or Gravity.START else Gravity.CENTER
                    layoutParams = LinearLayout.LayoutParams(
                        if (showInlineActions) 0 else LinearLayout.LayoutParams.WRAP_CONTENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                        if (showInlineActions) 1f else 0f,
                    )
                } else {
                    maxLines = 8
                    gravity = Gravity.CENTER_VERTICAL or Gravity.START
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                }
            }
            chipBox.addView(labelTv)

            var playIv: ImageView? = null
            var copyIv: ImageView? = null
            if (showInlineActions) {
                val div = View(this).apply {
                    setBackgroundColor(chipStroke)
                    layoutParams = LinearLayout.LayoutParams(dp(1), dp(14)).apply {
                        marginStart = dp(4)
                        marginEnd = dp(3)
                    }
                }
                playIv = ImageView(this).apply {
                    setImageResource(if (VoiceManager.isSpeaking(item.translated)) R.drawable.ic_chip_stop else R.drawable.ic_chip_play)
                    setColorFilter(if (VoiceManager.isSpeaking(item.translated)) Color.parseColor("#25D366") else chipTxt)
                    scaleType = ImageView.ScaleType.FIT_CENTER
                    setPadding(dp(3), dp(3), dp(3), dp(3))
                    layoutParams = LinearLayout.LayoutParams(dp(20), dp(20))
                }
                copyIv = ImageView(this).apply {
                    setImageResource(R.drawable.ic_chip_copy)
                    setColorFilter(chipTxt)
                    scaleType = ImageView.ScaleType.FIT_CENTER
                    setPadding(dp(3), dp(3), dp(3), dp(3))
                    layoutParams = LinearLayout.LayoutParams(dp(20), dp(20))
                }
                chipBox.addView(div)
                chipBox.addView(playIv)
                chipBox.addView(copyIv)
            }

            chipBox.measure(
                View.MeasureSpec.makeMeasureSpec(desiredW, if (showInlineActions || !shortSingle) View.MeasureSpec.EXACTLY else View.MeasureSpec.AT_MOST),
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED),
            )
            val finalW = chipBox.measuredWidth.coerceIn(dp(26), maxAvailW)
            val estH = chipBox.measuredHeight.coerceAtLeast(targetH)
            val finalLeft = if (looksCentered) {
                (r.centerX() - offX - finalW / 2).coerceIn(dp(4), (pillRowClamp - finalW).coerceAtLeast(dp(4)))
            } else {
                leftPx.coerceIn(dp(4), (pillRowClamp - finalW).coerceAtLeast(dp(4)))
            }
            val alignedTop = (r.centerY() - offY - estH / 2).coerceIn(dp(2), (screenH - estH - dp(2)).coerceAtLeast(dp(2)))
            val chipBounds = Rect(finalLeft, alignedTop, finalLeft + finalW, alignedTop + estH)
            // Strict non-overlap: never stack chips on top of each other!
            if (placedRects.any { overlapRatio(it, chipBounds) > 0.18f }) continue
            if (pillRect != null && Rect.intersects(pillRect, chipBounds)) continue
            placedRects.add(chipBounds)
            placedTexts.add(r.centerY() to normTxt)

            if (showInlineActions && playIv != null && copyIv != null) {
                val ctrlRight = chipBounds.right + offX - dp(2)
                val ctrlLeft = (ctrlRight - dp(46)).coerceAtLeast(chipBounds.left + offX)
                val ctrlScreen = Rect(ctrlLeft, chipBounds.top + offY, ctrlRight, chipBounds.bottom + offY)
                if (pillRect == null || !Rect.intersects(pillRect, ctrlScreen)) {
                    inlineActions.add(InlineActionRef(item.translated, ctrlScreen, playIv, copyIv, chipTxt))
                }
            }

            val lp = FrameLayout.LayoutParams(
                finalW,
                FrameLayout.LayoutParams.WRAP_CONTENT,
            ).apply {
                leftMargin = finalLeft
                topMargin = alignedTop
            }
            canvas.addView(chipBox, lp)
        }
        if (animateFade) {
            canvas.animate().alpha(1f).setDuration(110L).start()
        }
        syncInlineHitTargets(inlineActions)
    }

    /**
     * Reuses a fixed pool of transparent hit-target Views aligned pixel-for-pixel over the
     * inline [▶ | ⧉] icons INSIDE each chip box — zero addView/removeView churn on scroll!
     */
    @SuppressLint("ClickableViewAccessibility")
    private fun syncInlineHitTargets(refs: List<InlineActionRef>) {
        val w = wm ?: return
        hitRefs.clear()
        hitRefs.addAll(refs)
        for (i in refs.indices) {
            val ref = refs[i]
            val targetW = ref.screenRect.width().coerceAtLeast(dp(44))
            val targetH = ref.screenRect.height().coerceAtLeast(dp(24))
            if (i >= hitPool.size) {
                val hit = View(this).apply { setBackgroundColor(Color.TRANSPARENT) }
                val lp = WindowManager.LayoutParams(
                    targetW,
                    targetH,
                    overlayType(),
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                        WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                        WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                        WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                    PixelFormat.TRANSLUCENT,
                ).apply {
                    gravity = Gravity.TOP or Gravity.START
                    x = ref.screenRect.left
                    y = ref.screenRect.top
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                        layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
                        fitInsetsTypes = 0
                    } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                        layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
                    }
                }
                runCatching {
                    w.addView(hit, lp)
                    hitPool.add(hit)
                    hitLpPool.add(lp)
                }
            }
            if (i >= hitPool.size) break
            val hit = hitPool[i]
            val lp = hitLpPool[i]
            val moved = abs(lp.x - ref.screenRect.left) >= 4 || abs(lp.y - ref.screenRect.top) >= 4 || abs(lp.width - targetW) >= 4 || abs(lp.height - targetH) >= 4
            if (moved) {
                lp.x = ref.screenRect.left
                lp.y = ref.screenRect.top
                lp.width = targetW
                lp.height = targetH
                runCatching { w.updateViewLayout(hit, lp) }
            }
            hit.setOnTouchListener { v, ev ->
                if (ev.action == MotionEvent.ACTION_UP) {
                    val isPlay = ev.x < v.width * 0.5f
                    if (isPlay) {
                        val wasSpeaking = VoiceManager.isSpeaking(ref.text)
                        if (wasSpeaking) {
                            VoiceManager.stop()
                            ref.playIcon.setImageResource(R.drawable.ic_chip_play)
                            ref.playIcon.setColorFilter(ref.chipTxtColor)
                        } else {
                            ref.playIcon.setImageResource(R.drawable.ic_chip_stop)
                            ref.playIcon.setColorFilter(Color.parseColor("#25D366"))
                            VoiceManager.speak(this, ref.text, AppPrefs.myLang.value) {
                                mainHandler.post {
                                    ref.playIcon.setImageResource(R.drawable.ic_chip_play)
                                    ref.playIcon.setColorFilter(ref.chipTxtColor)
                                }
                            }
                        }
                    } else {
                        copyText(ref.text)
                        ref.copyIcon.setImageResource(R.drawable.ic_chip_check)
                        ref.copyIcon.clearColorFilter()
                        Toast.makeText(this, "Copied", Toast.LENGTH_SHORT).show()
                        mainHandler.postDelayed({
                            ref.copyIcon.setImageResource(R.drawable.ic_chip_copy)
                            ref.copyIcon.setColorFilter(ref.chipTxtColor)
                        }, 1100L)
                    }
                    true
                } else {
                    ev.action == MotionEvent.ACTION_DOWN
                }
            }
            if (hit.visibility != View.VISIBLE) hit.visibility = View.VISIBLE
        }
        for (i in refs.size until hitPool.size) {
            if (hitPool[i].visibility != View.GONE) hitPool[i].visibility = View.GONE
        }
    }

    // ── Compact Reply Translator sheet (opened via long-press on floating pill) ──

    private fun showReplySheet() {
        if (replySheet != null) return
        val w = wm ?: return
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(12), dp(14), dp(12))
            background = GradientDrawable().apply {
                cornerRadius = dp(24).toFloat()
                setColor(Color.parseColor("#F212151B"))
                setStroke(dp(1), Color.parseColor("#33FFFFFF"))
            }
            elevation = dp(12).toFloat()
        }
        val hdr = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val targetReplyLang = AppPrefs.partnerLang.value.takeIf { it != "auto" }
            ?: lastForeignLang.ifBlank { if (AppPrefs.myLang.value == "en") "hi" else "en" }
        val title = TextView(this).apply {
            text = "Reply (${AppPrefs.myLang.value.uppercase()} → ${targetReplyLang.uppercase()})"
            setTextColor(Color.WHITE)
            textSize = 14f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        val close = TextView(this).apply {
            text = "✕"
            setTextColor(Color.WHITE)
            textSize = 16f
            setPadding(dp(10), dp(2), dp(2), dp(2))
            setOnClickListener { hideReplySheet() }
        }
        hdr.addView(title); hdr.addView(close)
        root.addView(hdr)

        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(8) }
        }
        val input = EditText(this).apply {
            hint = "Type reply…"
            setHintTextColor(Color.parseColor("#8A909D"))
            setTextColor(Color.WHITE)
            textSize = 13f
            setSingleLine(true)
            setPadding(dp(12), dp(8), dp(12), dp(8))
            background = GradientDrawable().apply { cornerRadius = dp(18).toFloat(); setColor(Color.parseColor("#242833")) }
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        val status = TextView(this).apply {
            setTextColor(Color.parseColor("#25D366"))
            textSize = 12f
            visibility = View.GONE
            setPadding(dp(4), dp(6), dp(4), 0)
            setOnClickListener {
                if (lastTranslatedReply.isNotBlank()) copyText(lastTranslatedReply)
            }
        }
        val sendBtn = Button(this).apply {
            text = "Translate"
            isAllCaps = false
            setTextColor(Color.parseColor("#111318"))
            textSize = 12f
            background = GradientDrawable().apply { cornerRadius = dp(18).toFloat(); setColor(Color.parseColor("#25D366")) }
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(36)).apply { marginStart = dp(6) }
            setOnClickListener {
                val txt = input.text?.toString()?.trim().orEmpty()
                if (txt.isEmpty()) return@setOnClickListener
                scope.launch {
                    val out = TranslateEngine.translate(txt, AppPrefs.myLang.value, targetReplyLang)
                    if (!out.isNullOrBlank()) {
                        lastTranslatedReply = out
                        val pasted = insertIntoActiveInput(out)
                        copyText(out)
                        status.text = if (pasted) "Inserted: $out" else "Copied: $out"
                        status.visibility = View.VISIBLE
                    } else {
                        status.text = "Download ${TranslateEngine.labelFor(targetReplyLang)} model in Screen Translate"
                        status.visibility = View.VISIBLE
                    }
                }
            }
        }
        row.addView(input); row.addView(sendBtn)
        root.addView(row); root.addView(status)

        val lp = WindowManager.LayoutParams(
            (resources.displayMetrics.widthPixels - dp(24)).coerceAtMost(dp(410)),
            WindowManager.LayoutParams.WRAP_CONTENT,
            overlayType(),
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            y = dp(90)
        }
        runCatching {
            w.addView(root, lp)
            replySheet = root
        }
    }

    private fun hideReplySheet() {
        val v = replySheet ?: return
        runCatching { wm?.removeView(v) }
        replySheet = null
    }

    private fun removeAllOverlays() {
        cancelRemovePill()
        hideReplySheet()
        removeLiveCanvas()
        removePill()
    }

    private fun insertIntoActiveInput(text: String): Boolean {
        val root = rootInActiveWindow ?: return false
        fun findEditable(node: AccessibilityNodeInfo?): AccessibilityNodeInfo? {
            if (node == null) return null
            if (node.isEditable && node.isVisibleToUser && !node.isPassword) return node
            for (i in 0 until node.childCount) {
                val f = findEditable(node.getChild(i))
                if (f != null) return f
            }
            return null
        }
        val target = findEditable(root) ?: return false
        val args = Bundle().apply { putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text) }
        return target.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
    }

    private fun copyText(text: String) {
        val cm = getSystemService(CLIPBOARD_SERVICE) as? ClipboardManager ?: return
        cm.setPrimaryClip(ClipData.newPlainText("Screen Translate", text))
    }
}
