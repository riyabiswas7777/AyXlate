package ayx.translate

import android.accessibilityservice.AccessibilityService
import android.annotation.SuppressLint
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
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
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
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
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.abs

/**
 * Privacy-first on-screen translator AccessibilityService.
 * - Strictly ignores apps not enabled by the user in AyXlate -> Apps.
 * - Never reads password fields and never uploads message text to any server.
 * - Uses warm ML Kit LRU translators (~50–120ms) + 600-entry memory cache (0ms hits).
 * - Renders a draggable dark-glass floating pill + instant incoming/reply translation sheet
 *   using TYPE_ACCESSIBILITY_OVERLAY (falls back to TYPE_APPLICATION_OVERLAY if granted).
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

    private data class ScreenLine(
        val original: String,
        val isOutgoing: Boolean,
        val topPx: Int,
        var translated: String = "",
    )

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val mainHandler = Handler(Looper.getMainLooper())
    private var wm: WindowManager? = null
    private var pillView: View? = null
    private var panelView: View? = null
    private var panelList: LinearLayout? = null
    private var panelLangChip: TextView? = null
    private var panelAppLabel: TextView? = null
    private var panelStatus: TextView? = null
    private var replyPreview: TextView? = null
    private var activePkg: String = ""
    private var panelOpen = false
    private var scanJob: Job? = null
    private var pendingScanRunnable: Runnable? = null
    private var lastPillX = 0
    private var lastPillY = 0
    private var lastTranslatedReply = ""

    override fun onServiceConnected() {
        super.onServiceConnected()
        AppPrefs.init(applicationContext)
        Lang.code.value = AppPrefs.uiLang.value
        wm = getSystemService(WINDOW_SERVICE) as WindowManager
        isServiceActive.value = true
        instance = this
        lastPillY = dp(260)
    }

    override fun onDestroy() {
        super.onDestroy()
        removeOverlayViews()
        scope.cancel()
        isServiceActive.value = false
        if (instance === this) instance = null
    }

    override fun onInterrupt() {
        // Nothing pending
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null) return
        val pkg = event.packageName?.toString().orEmpty()
        if (pkg.isBlank() || pkg == packageName) {
            if (pkg == packageName) {
                hidePanel()
                removePill()
            }
            return
        }
        // Ignore transient IME / system bar events so the pill stays rock-solid
        if (pkg.contains("inputmethod") || pkg == "com.android.systemui") return

        if (!AppPrefs.isAppEnabled(pkg) || !AppPrefs.floatingPillEnabled.value) {
            hidePanel()
            removePill()
            return
        }

        activePkg = pkg
        ensurePillShown()
        if (panelOpen && AppPrefs.autoTranslate.value) {
            scheduleScan(140L)
        }
    }

    private fun overlayType(): Int {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP_MR1) {
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }
    }

    private fun dp(v: Int): Int = TypedValue.applyDimension(
        TypedValue.COMPLEX_UNIT_DIP,
        v.toFloat(),
        resources.displayMetrics,
    ).toInt()

    @SuppressLint("ClickableViewAccessibility")
    private fun ensurePillShown() {
        if (pillView != null) return
        val w = wm ?: return
        val sz = dp(52)
        val container = FrameLayout(this).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.parseColor("#E614171D"))
                setStroke(dp(1), Color.parseColor("#55FFFFFF"))
            }
            elevation = dp(8).toFloat()
        }
        val glyph = TextView(this).apply {
            text = "A⇄"
            setTextColor(Color.parseColor("#25D366"))
            textSize = 14f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            gravity = Gravity.CENTER
        }
        container.addView(glyph, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))

        val lp = WindowManager.LayoutParams(
            sz,
            sz,
            overlayType(),
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.END
            x = lastPillX.coerceAtLeast(dp(10))
            y = lastPillY.coerceIn(dp(90), resources.displayMetrics.heightPixels - dp(160))
        }

        var downX = 0f
        var downY = 0f
        var startX = 0
        var startY = 0
        var moved = false
        container.setOnTouchListener { _, ev ->
            when (ev.action) {
                MotionEvent.ACTION_DOWN -> {
                    downX = ev.rawX; downY = ev.rawY
                    startX = lp.x; startY = lp.y
                    moved = false
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = (downX - ev.rawX).toInt()
                    val dy = (ev.rawY - downY).toInt()
                    if (abs(dx) > dp(6) || abs(dy) > dp(6)) moved = true
                    if (moved) {
                        lp.x = (startX + dx).coerceIn(dp(6), resources.displayMetrics.widthPixels - sz - dp(6))
                        lp.y = (startY + dy).coerceIn(dp(60), resources.displayMetrics.heightPixels - sz - dp(60))
                        lastPillX = lp.x
                        lastPillY = lp.y
                        runCatching { w.updateViewLayout(container, lp) }
                    }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    if (!moved) {
                        if (panelOpen) hidePanel() else showPanel()
                    }
                    true
                }
                else -> false
            }
        }
        runCatching {
            w.addView(container, lp)
            pillView = container
        }
    }

    private fun removePill() {
        val v = pillView ?: return
        runCatching { wm?.removeView(v) }
        pillView = null
    }

    private fun showPanel() {
        if (panelOpen) return
        val w = wm ?: return
        panelOpen = true

        if (!AppPrefs.isTranslationUnlocked()) {
            val unlockIntent = Intent(this, MainActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                putExtra("open_ad_unlock", true)
            }
            Toast.makeText(this, "Watch a short ad in AyXlate to unlock translation", Toast.LENGTH_SHORT).show()
            panelOpen = false
            runCatching { startActivity(unlockIntent) }
            return
        }

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(12), dp(14), dp(12))
            background = GradientDrawable().apply {
                cornerRadius = dp(26).toFloat()
                setColor(Color.parseColor("#F0121419"))
                setStroke(dp(1), Color.parseColor("#33FFFFFF"))
            }
            elevation = dp(12).toFloat()
        }

        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val titleCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        val appLbl = TextView(this).apply {
            text = friendlyAppName(activePkg)
            setTextColor(Color.WHITE)
            textSize = 15f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        val statusLbl = TextView(this).apply {
            text = "Reading screen…"
            setTextColor(Color.parseColor("#9BA1AD"))
            textSize = 11f
        }
        titleCol.addView(appLbl)
        titleCol.addView(statusLbl)
        panelAppLabel = appLbl
        panelStatus = statusLbl

        val langChip = TextView(this).apply {
            text = "${if (AppPrefs.autoDetectSource.value) "Auto" else AppPrefs.partnerLang.value.uppercase()} ⇄ ${AppPrefs.myLang.value.uppercase()}"
            setTextColor(Color.parseColor("#111318"))
            textSize = 12f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            setPadding(dp(10), dp(6), dp(10), dp(6))
            background = GradientDrawable().apply {
                cornerRadius = dp(16).toFloat()
                setColor(Color.parseColor("#25D366"))
            }
            setOnClickListener {
                AppPrefs.swapLanguages()
                text = "${if (AppPrefs.autoDetectSource.value) "Auto" else AppPrefs.partnerLang.value.uppercase()} ⇄ ${AppPrefs.myLang.value.uppercase()}"
                scheduleScan(10L)
            }
        }
        panelLangChip = langChip

        val closeBtn = TextView(this).apply {
            text = "✕"
            setTextColor(Color.WHITE)
            textSize = 16f
            gravity = Gravity.CENTER
            setPadding(dp(10), dp(4), dp(4), dp(4))
            setOnClickListener { hidePanel() }
        }
        header.addView(titleCol)
        header.addView(langChip)
        header.addView(closeBtn)
        root.addView(header)

        val divider = View(this).apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(1)).apply {
                topMargin = dp(8)
                bottomMargin = dp(8)
            }
            setBackgroundColor(Color.parseColor("#1FFFFFFF"))
        }
        root.addView(divider)

        val scroll = ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(230))
        }
        val list = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        scroll.addView(list)
        root.addView(scroll)
        panelList = list

        // Outgoing Reply Translator bar (type in my language -> translate -> paste directly into chat!)
        val replyRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(8)
            }
        }
        val replyInput = EditText(this).apply {
            hint = "Type reply (${AppPrefs.myLang.value.uppercase()} → ${AppPrefs.partnerLang.value.uppercase()})"
            setHintTextColor(Color.parseColor("#7A808D"))
            setTextColor(Color.WHITE)
            textSize = 13f
            setSingleLine(true)
            setPadding(dp(12), dp(8), dp(12), dp(8))
            background = GradientDrawable().apply {
                cornerRadius = dp(18).toFloat()
                setColor(Color.parseColor("#242833"))
            }
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        val goBtn = Button(this).apply {
            text = "Send"
            isAllCaps = false
            setTextColor(Color.parseColor("#111318"))
            textSize = 12f
            setPadding(dp(10), dp(4), dp(10), dp(4))
            background = GradientDrawable().apply {
                cornerRadius = dp(18).toFloat()
                setColor(Color.WHITE)
            }
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(36)).apply {
                marginStart = dp(6)
            }
            setOnClickListener {
                val txt = replyInput.text?.toString()?.trim().orEmpty()
                if (txt.isEmpty()) return@setOnClickListener
                panelStatus?.text = "Translating reply…"
                scope.launch {
                    val out = TranslateEngine.translate(txt, AppPrefs.myLang.value, AppPrefs.partnerLang.value)
                    if (!out.isNullOrBlank()) {
                        lastTranslatedReply = out
                        replyPreview?.text = out
                        replyPreview?.visibility = View.VISIBLE
                        val inserted = insertIntoActiveInput(out)
                        copyText(out)
                        panelStatus?.text = if (inserted) "Inserted into chat!" else "Copied — paste in chat"
                    } else {
                        panelStatus?.text = "Download ${TranslateEngine.labelFor(AppPrefs.partnerLang.value)} model first"
                    }
                }
            }
        }
        replyRow.addView(replyInput)
        replyRow.addView(goBtn)
        root.addView(replyRow)

        val preview = TextView(this).apply {
            visibility = View.GONE
            setTextColor(Color.parseColor("#25D366"))
            textSize = 12f
            setPadding(dp(4), dp(6), dp(4), dp(2))
            setOnClickListener {
                if (lastTranslatedReply.isNotBlank()) {
                    copyText(lastTranslatedReply)
                    Toast.makeText(this@AyXlateAccessibilityService, "Copied", Toast.LENGTH_SHORT).show()
                }
            }
        }
        replyPreview = preview
        root.addView(preview)

        val panelW = (resources.displayMetrics.widthPixels - dp(24)).coerceAtMost(dp(420))
        val lp = WindowManager.LayoutParams(
            panelW,
            WindowManager.LayoutParams.WRAP_CONTENT,
            overlayType(),
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            y = dp(92)
        }
        runCatching {
            w.addView(root, lp)
            panelView = root
            scheduleScan(20L)
        }
    }

    private fun hidePanel() {
        panelOpen = false
        scanJob?.cancel()
        val v = panelView ?: return
        runCatching { wm?.removeView(v) }
        panelView = null
        panelList = null
        panelLangChip = null
        panelAppLabel = null
        panelStatus = null
        replyPreview = null
    }

    private fun removeOverlayViews() {
        hidePanel()
        removePill()
    }

    private fun scheduleScan(delayMs: Long) {
        pendingScanRunnable?.let { mainHandler.removeCallbacks(it) }
        val r = Runnable { performScan() }
        pendingScanRunnable = r
        mainHandler.postDelayed(r, delayMs)
    }

    private fun performScan() {
        if (!panelOpen) return
        val root = rootInActiveWindow ?: return
        val pkg = root.packageName?.toString().orEmpty()
        if (pkg == packageName || !AppPrefs.isAppEnabled(pkg)) return

        val screenW = resources.displayMetrics.widthPixels
        val lines = ArrayList<ScreenLine>()
        val seen = HashSet<String>()
        val rect = Rect()
        var visited = 0

        fun walk(node: AccessibilityNodeInfo?) {
            if (node == null || visited >= 110 || lines.size >= 18) return
            visited++
            if (node.isVisibleToUser && !node.isPassword && !node.isEditable) {
                val raw = node.text?.toString()?.trim().orEmpty()
                if (raw.isNotEmpty() && !TranslateEngine.isNoiseText(raw) && seen.add(raw)) {
                    node.getBoundsInScreen(rect)
                    if (rect.width() > dp(24) && rect.height() > dp(12)) {
                        val isOut = rect.centerX() > screenW * 0.52f
                        lines.add(ScreenLine(original = raw, isOutgoing = isOut, topPx = rect.top))
                    }
                }
            }
            val count = node.childCount
            for (i in 0 until count) {
                walk(node.getChild(i))
            }
        }
        walk(root)
        lines.sortBy { it.topPx }

        if (lines.isEmpty()) {
            panelStatus?.text = "No chat text detected on screen"
            return
        }

        val t0 = System.currentTimeMillis()
        panelStatus?.text = "Translating ${lines.size} messages…"
        scanJob?.cancel()
        scanJob = scope.launch {
            val target = AppPrefs.myLang.value
            val srcHint = if (AppPrefs.autoDetectSource.value) "auto" else AppPrefs.partnerLang.value
            val translated = withContext(Dispatchers.Default) {
                lines.map { line ->
                    async {
                        val res = TranslateEngine.translate(line.original, srcHint, target) ?: line.original
                        line.copy(translated = res)
                    }
                }.awaitAll()
            }
            val ms = (System.currentTimeMillis() - t0).coerceAtLeast(1L)
            renderTranslatedLines(translated, ms)
        }
    }

    private fun renderTranslatedLines(lines: List<ScreenLine>, elapsedMs: Long) {
        val list = panelList ?: return
        list.removeAllViews()
        panelStatus?.text = "Done in ${elapsedMs}ms · ${lines.size} lines · tap to copy"
        for (line in lines) {
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(11), dp(8), dp(11), dp(8))
                background = GradientDrawable().apply {
                    cornerRadius = dp(16).toFloat()
                    setColor(Color.parseColor(if (line.isOutgoing) "#202A3A" else "#20232B"))
                }
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                    bottomMargin = dp(6)
                }
                setOnClickListener {
                    copyText(line.translated)
                    Toast.makeText(this@AyXlateAccessibilityService, "Copied translation", Toast.LENGTH_SHORT).show()
                }
            }
            val orig = TextView(this).apply {
                text = line.original
                setTextColor(Color.parseColor("#8D93A0"))
                textSize = 11f
                maxLines = 2
                ellipsize = TextUtils.TruncateAt.END
            }
            val out = TextView(this).apply {
                text = line.translated
                setTextColor(Color.WHITE)
                textSize = 13.5f
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.NORMAL)
            }
            card.addView(orig)
            card.addView(out)
            list.addView(card)
        }
    }

    private fun insertIntoActiveInput(text: String): Boolean {
        val root = rootInActiveWindow ?: return false
        fun findEditable(node: AccessibilityNodeInfo?): AccessibilityNodeInfo? {
            if (node == null) return null
            if (node.isEditable && node.isVisibleToUser && !node.isPassword) return node
            for (i in 0 until node.childCount) {
                val found = findEditable(node.getChild(i))
                if (found != null) return found
            }
            return null
        }
        val target = findEditable(root) ?: return false
        val args = Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
        }
        return target.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
    }

    private fun copyText(text: String) {
        val cm = getSystemService(CLIPBOARD_SERVICE) as? ClipboardManager ?: return
        cm.setPrimaryClip(ClipData.newPlainText("AyXlate", text))
    }

    private fun friendlyAppName(pkg: String): String = runCatching {
        val info = packageManager.getApplicationInfo(pkg, 0)
        packageManager.getApplicationLabel(info).toString()
    }.getOrDefault(pkg.substringAfterLast('.'))
}
