package ayx.translate

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.widget.Toast
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Apps
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.LockOpen
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Translate
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import ayx.translate.ui.AdUnlockDialog
import ayx.translate.ui.AppsPickerScreen
import ayx.translate.ui.AyXlateSplash
import ayx.translate.ui.AyXlateTheme
import ayx.translate.ui.HomeScreen
import ayx.translate.ui.LanguagePickerDialog
import ayx.translate.ui.ModelsScreen
import ayx.translate.ui.QuickTranslateDialog
import ayx.translate.ui.SettingsScreen
import ayx.translate.ui.WhatsNewDialog

class MainActivity : ComponentActivity() {
    private val notifPerm = registerForActivityResult(ActivityResultContracts.RequestPermission()) {}
    private val openAdFromIntent = mutableStateOf(false)
    private var lastDevSyncAtMs = 0L

    override fun onCreate(savedInstanceState: Bundle?) {
        installSplashScreen()
        super.onCreate(savedInstanceState)
        AppGuard.verify(applicationContext)
        enableEdgeToEdge()
        AppPrefs.init(applicationContext)
        VoiceManager.refreshDownloaded(applicationContext)
        Lang.code.value = AppPrefs.uiLang.value
        BackendClient.ensureChannel(applicationContext)
        BackendClient.scheduleBackgroundSync(applicationContext, AppPrefs.syncIntervalMinutes.intValue)

        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            notifPerm.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
        handleIncomingIntent(intent)

        setContent {
            AyXlateTheme {
                var showSplash by remember { mutableStateOf(true) }
                Box(Modifier.fillMaxSize().background(Color(0xFF000000))) {
                    AyXlateRootApp(openAdFromIntent)
                    if (showSplash) {
                        AyXlateSplash { showSplash = false }
                    }
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        AppGuard.verify(applicationContext)
        val pendingSid = AppPrefs.pendingSessionId.value
        val now = System.currentTimeMillis()
        lifecycleScope.launch {
            if (pendingSid.isNotBlank()) {
                val res = BackendClient.verifyUnlockSession(applicationContext, pendingSid)
                if (res.verified) {
                    Toast.makeText(applicationContext, res.message, Toast.LENGTH_LONG).show()
                }
            }
            if (now - lastDevSyncAtMs >= 60_000L) {
                lastDevSyncAtMs = now
                BackendClient.syncDeviceState(applicationContext)
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIncomingIntent(intent)
    }

    private fun handleIncomingIntent(intent: Intent?) {
        if (intent == null) return
        if (intent.getBooleanExtra("open_ad_unlock", false)) {
            openAdFromIntent.value = true
        }
        val data: Uri? = intent.data
        if (data != null && data.scheme == AppGuard.unlockScheme() && data.host == "unlock") {
            val sid = data.getQueryParameter("sid").orEmpty().ifBlank { AppPrefs.pendingSessionId.value }
            val code = data.getQueryParameter("code").orEmpty()
            if (sid.isNotBlank()) {
                lifecycleScope.launch {
                    val res = BackendClient.verifyUnlockSession(applicationContext, sid, code)
                    Toast.makeText(applicationContext, res.message, Toast.LENGTH_LONG).show()
                }
            }
        }
    }
}

private data class NavTab(val id: Int, val label: String, val icon: ImageVector)

@Composable
private fun AyXlateRootApp(openAdFromIntent: androidx.compose.runtime.MutableState<Boolean>) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    var tab by remember { mutableIntStateOf(0) }
    var showAdUnlock by remember { mutableStateOf(false) }
    var showQuickTest by remember { mutableStateOf(false) }
    var showWhatsNew by remember { mutableStateOf(false) }
    var showLangs by remember { mutableStateOf(false) }
    val homeListState = remember { LazyListState() }

    LaunchedEffect(Unit) {
        TranslateEngine.refreshDownloadedModels()
        BackendClient.syncAll(ctx)
        val rel = BackendClient.latestRelease.value
        if (rel != null && rel.versionCode > BuildConfig.VERSION_CODE && rel.versionCode > AppPrefs.lastSeenVersionCode.intValue) {
            showWhatsNew = true
        }
    }
    LaunchedEffect(openAdFromIntent.value) {
        if (openAdFromIntent.value) {
            showAdUnlock = true
            openAdFromIntent.value = false
        }
    }

    val tabs = listOf(
        NavTab(0, "Home", Icons.Filled.Home),
        NavTab(1, "Apps", Icons.Filled.Apps),
        NavTab(2, "Models", Icons.Filled.Language),
        NavTab(3, "Settings", Icons.Filled.Settings),
    )

    val title = when (tab) {
        1 -> Lang.t("Apps")
        2 -> Lang.t("Models")
        3 -> Lang.t("Settings")
        else -> "Screen Translate"
    }

    // Exact Round-40 Frame: pure black top header frame above a 40.dp rounded content sheet.
    Box(Modifier.fillMaxSize().background(Color(0xFF000000))) {
        Column(Modifier.fillMaxSize()) {
            // Solid-top centered pill header matching WhatsAyX Round-40 style
            val leftSrc = remember { MutableInteractionSource() }
            val leftPressed by leftSrc.collectIsPressedAsState()
            val leftScale by animateFloatAsState(if (leftPressed) 0.90f else 1f, spring(0.72f, 520f), label = "hdrLeft")
            val rightSrc = remember { MutableInteractionSource() }
            val rightPressed by rightSrc.collectIsPressedAsState()
            val rightScale by animateFloatAsState(if (rightPressed) 0.90f else 1f, spring(0.72f, 520f), label = "hdrRight")
            var sheetEntered by remember { mutableStateOf(false) }
            LaunchedEffect(Unit) { sheetEntered = true }
            val sheetOffsetY by animateDpAsState(if (sheetEntered) 0.dp else 18.dp, spring(0.84f, 340f), label = "sheetY")
            val sheetAlpha by animateFloatAsState(if (sheetEntered) 1f else 0f, tween(280), label = "sheetA")

            Row(
                Modifier
                    .fillMaxWidth()
                    .background(Color(0xFF000000))
                    .statusBarsPadding()
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Surface(
                    onClick = { showQuickTest = true },
                    interactionSource = leftSrc,
                    shape = CircleShape,
                    color = Color(0xFF000000),
                    border = BorderStroke(1.dp, Color.White.copy(alpha = 0.12f)),
                    modifier = Modifier.size(44.dp).graphicsLayer { scaleX = leftScale; scaleY = leftScale },
                ) {
                    Image(
                        painter = painterResource(R.drawable.ic_brand_logo),
                        contentDescription = "Screen Translate",
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize().clip(CircleShape),
                    )
                }
                Box(
                    Modifier.weight(1f).padding(horizontal = 10.dp).height(44.dp)
                        .clip(RoundedCornerShape(22.dp))
                        .background(Color(0xFF14171D))
                        .border(1.dp, Color.White.copy(alpha = 0.08f), RoundedCornerShape(22.dp)),
                    contentAlignment = Alignment.Center,
                ) {
                    AnimatedContent(
                        targetState = title,
                        transitionSpec = {
                            (fadeIn(tween(180)) + scaleIn(tween(220), initialScale = 0.92f)) togetherWith
                                (fadeOut(tween(120)) + scaleOut(tween(120), targetScale = 0.95f)) using
                                SizeTransform(clip = false)
                        },
                        label = "hdrTitle",
                    ) { t ->
                        Text(t, color = Color.White, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
                Surface(
                    onClick = {
                        if (AppPrefs.isTranslationUnlocked()) {
                            runCatching { ctx.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
                        } else showAdUnlock = true
                    },
                    interactionSource = rightSrc,
                    shape = CircleShape,
                    color = Color(0xFF171A20),
                    border = BorderStroke(1.dp, Color.White.copy(alpha = 0.09f)),
                    modifier = Modifier.size(44.dp).graphicsLayer { scaleX = rightScale; scaleY = rightScale },
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(Icons.Filled.LockOpen, "unlock", tint = if (AppPrefs.isTranslationUnlocked()) Color.White else Color(0xFF25D366), modifier = Modifier.size(20.dp))
                    }
                }
            }

            // 40.dp Rounded Top-Corner Sheet Body
            Surface(
                shape = RoundedCornerShape(topStart = 40.dp, topEnd = 40.dp),
                color = MaterialTheme.colorScheme.surface,
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .graphicsLayer {
                        translationY = sheetOffsetY.toPx()
                        alpha = sheetAlpha
                    },
            ) {
                AnimatedContent(
                    targetState = tab,
                    transitionSpec = {
                        val dir = if (targetState >= initialState) 1 else -1
                        val ease = CubicBezierEasing(0.18f, 0.90f, 0.20f, 1f)
                        (slideInHorizontally(tween(260, easing = ease)) { (dir * it * 0.20f).toInt() } +
                            scaleIn(tween(260, easing = ease), initialScale = 0.97f) +
                            fadeIn(tween(220, easing = ease))) togetherWith
                            (slideOutHorizontally(tween(190, easing = ease)) { (-dir * it * 0.14f).toInt() } +
                                scaleOut(tween(190, easing = ease), targetScale = 0.985f) +
                                fadeOut(tween(140, easing = ease))) using
                            SizeTransform(clip = true)
                    },
                    label = "ayxlateTab",
                ) { activeTab ->
                    when (activeTab) {
                        1 -> AppsPickerScreen()
                        2 -> ModelsScreen()
                        3 -> SettingsScreen(
                            onOpenAdUnlock = { showAdUnlock = true },
                            onOpenWhatsNew = { showWhatsNew = true },
                            onOpenLanguages = { showLangs = true },
                        )
                        else -> HomeScreen(
                            listState = homeListState,
                            onOpenApps = { tab = 1 },
                            onOpenModels = { tab = 2 },
                            onOpenSettings = { tab = 3 },
                            onOpenAdUnlock = { showAdUnlock = true },
                            onOpenQuickTest = { showQuickTest = true },
                            onOpenWhatsNew = { showWhatsNew = true },
                            onOpenLanguages = { showLangs = true },
                        )
                    }
                }
            }
        }

        // Floating rounded glass bottom navigation bar
        Surface(
            shape = CircleShape,
            color = Color(0xE614171D),
            border = BorderStroke(1.dp, Color.White.copy(alpha = 0.12f)),
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(horizontal = 20.dp, vertical = 14.dp)
                .fillMaxWidth()
                .height(64.dp),
        ) {
            Row(
                Modifier.fillMaxSize().padding(horizontal = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                tabs.forEach { t ->
                    val sel = tab == t.id
                    val tabSrc = remember { MutableInteractionSource() }
                    val tabPressed by tabSrc.collectIsPressedAsState()
                    val bgH by animateDpAsState(if (sel) 50.dp else 44.dp, spring(0.74f, 440f), label = "navH")
                    val pillColor by animateColorAsState(if (sel) Color.White else Color.Transparent, tween(210), label = "navCol")
                    val fgColor by animateColorAsState(if (sel) Color(0xFF101318) else Color.White.copy(alpha = 0.72f), tween(200), label = "navFg")
                    val tabScale by animateFloatAsState(if (tabPressed) 0.90f else if (sel) 1.02f else 1f, spring(0.72f, 520f), label = "navScale")
                    Box(
                        Modifier
                            .weight(1f)
                            .height(bgH)
                            .graphicsLayer { scaleX = tabScale; scaleY = tabScale }
                            .clip(CircleShape)
                            .background(pillColor)
                            .clickable(interactionSource = tabSrc, indication = null) { tab = t.id },
                        contentAlignment = Alignment.Center,
                    ) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Icon(t.icon, t.label, tint = fgColor, modifier = Modifier.size(20.dp))
                            Text(
                                Lang.t(t.label),
                                color = fgColor,
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = if (sel) FontWeight.Bold else FontWeight.Medium,
                                maxLines = 1,
                            )
                        }
                    }
                }
            }
        }
    }

    if (showAdUnlock) AdUnlockDialog { showAdUnlock = false }
    if (showQuickTest) QuickTranslateDialog { showQuickTest = false }
    if (showLangs) LanguagePickerDialog { showLangs = false }
    if (showWhatsNew) {
        WhatsNewDialog(release = BackendClient.latestRelease.value) {
            BackendClient.latestRelease.value?.let { AppPrefs.markReleaseSeen(it.versionCode) }
            showWhatsNew = false
        }
    }
}
