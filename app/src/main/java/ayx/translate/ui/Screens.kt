package ayx.translate.ui

import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.Drawable
import android.net.Uri
import android.provider.Settings
import android.widget.Toast
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccessibilityNew
import androidx.compose.material.icons.filled.Apps
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.LockOpen
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material.icons.filled.SystemUpdate
import androidx.compose.material.icons.filled.Translate
import androidx.compose.material.icons.filled.Tune
import ayx.translate.VoiceManager
import androidx.compose.material.icons.filled.RecordVoiceOver
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import ayx.translate.AppPrefs
import ayx.translate.AyXlateAccessibilityService
import ayx.translate.BackendClient
import ayx.translate.BuildConfig
import ayx.translate.Lang
import ayx.translate.LangModelItem
import ayx.translate.R
import ayx.translate.ReleaseHighlight
import ayx.translate.RemoteRelease
import ayx.translate.TranslateEngine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val ACCENT_GREEN = Color(0xFF25D366)

data class InstalledAppEntry(
    val pkg: String,
    val label: String,
)

private fun drawableToBitmap(d: Drawable, px: Int = 96): ImageBitmap {
    val bmp = Bitmap.createBitmap(px, px, Bitmap.Config.ARGB_8888)
    val c = Canvas(bmp)
    d.setBounds(0, 0, px, px)
    d.draw(c)
    return bmp.asImageBitmap()
}

// ── Expressive Bento Card (exact monochrome tonal style + scroll-rotating watermark) ──

@Composable
fun AyXlateBentoCard(
    icon: ImageVector,
    title: String,
    sub: String?,
    badgeShape: BadgeShape,
    tone: Int,
    spin: Animatable<Float, *>,
    modifier: Modifier = Modifier,
    middle: (@Composable () -> Unit)? = null,
    onClick: () -> Unit,
) {
    val dark = AppPrefs.darkMode.value
    val (container, content) = if (dark) {
        when (tone % 3) {
            1 -> Color(0xFF6B6D72) to Color.White
            2 -> Color(0xFFDADCDF) to Color(0xFF141517)
            else -> Color(0xFF3E4044) to Color(0xFFF3F4F6)
        }
    } else {
        when (tone % 3) {
            1 -> Color(0xFFCFD4DC) to Color(0xFF15181C)
            2 -> Color(0xFF1F2227) to Color.White
            else -> Color(0xFFEAECEF) to Color(0xFF15181C)
        }
    }
    val tint = lerp(container, content, 0.14f)
    val backdrop = lerp(container, content, 0.10f)
    val shape = remember(badgeShape) { ayxBadgeShape(badgeShape) }
    val src = remember { MutableInteractionSource() }
    val pressed by src.collectIsPressedAsState()
    val scale by animateFloatAsState(if (pressed) 0.95f else 1f, spring(0.72f, 500f), label = "bcScale")
    val corner by animateDpAsState(if (pressed) 18.dp else 28.dp, spring(0.75f, 460f), label = "bcCorner")
    val turn by animateFloatAsState(if (pressed) 24f else 0f, spring(0.7f, 280f), label = "bcTurn")

    Box(
        modifier
            .graphicsLayer { scaleX = scale; scaleY = scale }
            .clip(RoundedCornerShape(corner.coerceAtLeast(0.dp)))
            .background(container)
            .drawWithCache {
                val d = 112.dp.toPx()
                val outline = shape.createOutline(Size(d, d), layoutDirection, this)
                val x = if (layoutDirection == LayoutDirection.Rtl) -d * 0.4f else size.width - d * 0.6f
                val y = -d * 0.36f
                onDrawBehind {
                    translate(x, y) {
                        rotate(spin.value + turn, Offset(d * 0.5f, d * 0.5f)) {
                            drawOutline(outline, backdrop)
                        }
                    }
                }
            }
            .clickable(interactionSource = src, indication = LocalIndication.current, role = Role.Button, onClick = onClick),
    ) {
        Column(
            Modifier.fillMaxSize().padding(horizontal = 14.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            Box(Modifier.size(40.dp).background(tint, shape), contentAlignment = Alignment.Center) {
                Icon(icon, null, tint = content, modifier = Modifier.size(22.dp))
            }
            if (middle != null) middle()
            Column(Modifier.padding(top = 6.dp)) {
                Text(Lang.t(title), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, color = content, maxLines = 2, overflow = TextOverflow.Ellipsis)
                if (!sub.isNullOrBlank()) {
                    Text(sub, style = MaterialTheme.typography.bodySmall, color = content.copy(alpha = 0.78f), maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}

// ── HOME TAB ─────────────────────────────────────────────────────────────────

@Composable
fun HomeScreen(
    listState: LazyListState,
    onOpenApps: () -> Unit,
    onOpenModels: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenAdUnlock: () -> Unit,
    onOpenQuickTest: () -> Unit,
    onOpenWhatsNew: () -> Unit,
    onOpenLanguages: () -> Unit,
) {
    val ctx = LocalContext.current
    val spin = remember { Animatable(0f) }
    LaunchedEffect(listState) {
        snapshotFlow { listState.firstVisibleItemIndex * 180f + listState.firstVisibleItemScrollOffset * 0.45f }
            .collectLatest { px ->
                spin.animateTo(px * 0.16f, spring(Spring.DampingRatioNoBouncy, 26f))
            }
    }

    val accOn = AyXlateAccessibilityService.isAccessibilityEnabled(ctx)
    var nowMs by remember { mutableStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) {
        while (true) {
            nowMs = System.currentTimeMillis()
            delay(1000L)
        }
    }
    val unlocked = !AppPrefs.adEnabled.value || (!AppPrefs.backendForceLock.value && nowMs < AppPrefs.unlockedUntilMs.longValue)
    val liveClock = AppPrefs.formatLiveCountdown(nowMs)
    val appCount = AppPrefs.enabledApps.size
    val dlCount = TranslateEngine.downloadedCodes.size
    val scheme = MaterialTheme.colorScheme

    LazyColumn(
        state = listState,
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 14.dp, bottom = 112.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        // Live Status Hero Card
        item(key = "hero_status") {
            Surface(
                shape = RoundedCornerShape(30.dp),
                color = scheme.surfaceContainer,
                border = BorderStroke(1.dp, scheme.onSurface.copy(alpha = 0.08f)),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        AyXlateHeroMorphEmblem(
                            badgeSizeDp = 58,
                            color = if (accOn && unlocked) Color(0xFF000000) else scheme.onSurface.copy(alpha = 0.14f),
                        ) {
                            Image(
                                painter = painterResource(R.drawable.ic_brand_logo),
                                contentDescription = "Screen Translate",
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.size(50.dp).clip(CircleShape),
                            )
                        }
                        Column(Modifier.weight(1f)) {
                            Text(
                                when {
                                    !accOn -> Lang.t("Setup needed")
                                    !unlocked -> Lang.t("Locked")
                                    else -> Lang.t("Active")
                                },
                                style = MaterialTheme.typography.titleLarge,
                                fontWeight = FontWeight.Bold,
                                color = scheme.onSurface,
                            )
                            Text(
                                when {
                                    !accOn -> "Enable Accessibility to show floating pill in selected apps"
                                    !unlocked -> "Watch a quick ad to unlock instant translation"
                                    AppPrefs.adEnabled.value -> "$liveClock left · ${TranslateEngine.labelFor(AppPrefs.partnerLang.value)} → ${TranslateEngine.labelFor(AppPrefs.myLang.value)}"
                                    else -> "Unlimited · ${TranslateEngine.labelFor(AppPrefs.partnerLang.value)} → ${TranslateEngine.labelFor(AppPrefs.myLang.value)}"
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = scheme.onSurfaceVariant,
                            )
                        }
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = {
                                if (!accOn) {
                                    runCatching { ctx.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
                                } else if (!unlocked) {
                                    onOpenAdUnlock()
                                } else {
                                    onOpenQuickTest()
                                }
                            },
                            shape = CircleShape,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = if (accOn && unlocked) ACCENT_GREEN else scheme.primary,
                                contentColor = Color(0xFF0B0E11),
                            ),
                            modifier = Modifier.weight(1f).height(46.dp),
                        ) {
                            Icon(
                                if (!accOn) Icons.Filled.AccessibilityNew else if (!unlocked) Icons.Filled.PlayArrow else Icons.Filled.Speed,
                                null,
                                modifier = Modifier.size(18.dp),
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(
                                if (!accOn) Lang.t("Enable Accessibility") else if (!unlocked) Lang.t("Watch ad to unlock") else Lang.t("Quick Translate"),
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
        }

        // Row 1: Tall Models Card + Selected Apps & Ad Unlock stacked right
        item(key = "bento_r1") {
            Row(Modifier.fillMaxWidth().height(244.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                AyXlateBentoCard(
                    icon = Icons.Filled.Language,
                    title = "Language Models",
                    sub = "$dlCount downloaded · ~0.1s offline",
                    badgeShape = BadgeShape.COOKIE_9,
                    tone = 1,
                    spin = spin,
                    modifier = Modifier.weight(1f).fillMaxHeight(),
                    middle = {
                        Row(horizontalArrangement = Arrangement.spacedBy((-6).dp)) {
                            listOf(Color.White, Color(0xFFCBCED3), ACCENT_GREEN).forEach { dot ->
                                Box(Modifier.size(26.dp).background(Color.Black.copy(alpha = 0.22f), CircleShape).padding(2.dp).background(dot, CircleShape))
                            }
                        }
                    },
                    onClick = onOpenModels,
                )
                Column(Modifier.weight(1f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    AyXlateBentoCard(
                        icon = Icons.Filled.Apps,
                        title = "Selected Apps",
                        sub = "$appCount enabled",
                        badgeShape = BadgeShape.CLOVER_4,
                        tone = 0,
                        spin = spin,
                        modifier = Modifier.fillMaxWidth().weight(1f),
                        onClick = onOpenApps,
                    )
                    AyXlateBentoCard(
                        icon = Icons.Filled.LockOpen,
                        title = "Ad Unlock",
                        sub = if (unlocked) (if (AppPrefs.adEnabled.value) "$liveClock left" else "Unlimited") else "3-step unlock",
                        badgeShape = BadgeShape.COOKIE_6,
                        tone = 2,
                        spin = spin,
                        modifier = Modifier.fillMaxWidth().weight(1f),
                        onClick = onOpenAdUnlock,
                    )
                }
            }
        }

        // Row 2: Wide Quick Translate sandbox
        item(key = "bento_r2") {
            AyXlateBentoCard(
                icon = Icons.Filled.AutoAwesome,
                title = "Quick Translate",
                sub = "Test instant on-device translation before opening chat",
                badgeShape = BadgeShape.COOKIE_12,
                tone = 0,
                spin = spin,
                modifier = Modifier.fillMaxWidth().heightIn(min = 112.dp),
                onClick = onOpenQuickTest,
            )
        }

        // Row 3: App Language | Updates
        item(key = "bento_r3") {
            Row(Modifier.fillMaxWidth().height(132.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                AyXlateBentoCard(
                    icon = Icons.Filled.Translate,
                    title = "App Language",
                    sub = Lang.currentName(),
                    badgeShape = BadgeShape.SUNNY,
                    tone = 2,
                    spin = spin,
                    modifier = Modifier.weight(1f).fillMaxHeight(),
                    onClick = onOpenLanguages,
                )
                AyXlateBentoCard(
                    icon = Icons.Filled.SystemUpdate,
                    title = "Updates",
                    sub = "v${BuildConfig.VERSION_NAME}",
                    badgeShape = BadgeShape.PENTAGON,
                    tone = 1,
                    spin = spin,
                    modifier = Modifier.weight(1f).fillMaxHeight(),
                    onClick = onOpenWhatsNew,
                )
            }
        }

        // Row 4: Appearance / Settings shortcut (heightIn prevents subtitle clipping!)
        item(key = "bento_r4") {
            AyXlateBentoCard(
                icon = Icons.Filled.Palette,
                title = "Appearance",
                sub = "Theme, 10 palettes & 8 morphing loading shapes",
                badgeShape = BadgeShape.FLOWER,
                tone = 0,
                spin = spin,
                modifier = Modifier.fillMaxWidth().heightIn(min = 118.dp),
                onClick = onOpenSettings,
            )
        }
    }
}

// ── APPS TAB (pick ANY installed app on the device!) ─────────────────────────

@Composable
fun AppsPickerScreen() {
    val ctx = LocalContext.current
    var query by remember { mutableStateOf("") }
    val apps by produceState<List<InstalledAppEntry>>(emptyList()) {
        value = withContext(Dispatchers.IO) {
            val pm = ctx.packageManager
            pm.getInstalledApplications(0)
                .filter { info ->
                    info.packageName != ctx.packageName &&
                        ((info.flags and ApplicationInfo.FLAG_SYSTEM) == 0 ||
                            pm.getLaunchIntentForPackage(info.packageName) != null)
                }
                .map { info -> InstalledAppEntry(info.packageName, pm.getApplicationLabel(info).toString()) }
                .distinctBy { it.pkg }
                .sortedWith(compareByDescending<InstalledAppEntry> { AppPrefs.isAppEnabled(it.pkg) }.thenBy { it.label.lowercase() })
        }
    }
    val filtered = remember(apps, query) {
        val q = query.trim().lowercase()
        if (q.isEmpty()) apps else apps.filter { it.label.lowercase().contains(q) || it.pkg.lowercase().contains(q) }
    }

    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        Spacer(Modifier.height(10.dp))
        OutlinedTextField(
            value = query,
            onValueChange = { query = it },
            placeholder = { Text(Lang.t("Search apps")) },
            leadingIcon = { Icon(Icons.Filled.Search, null) },
            singleLine = true,
            shape = RoundedCornerShape(22.dp),
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(8.dp))
        Text(
            "${AppPrefs.enabledApps.size} apps selected · Floating pill appears only in enabled apps",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 4.dp, vertical = 4.dp),
        )
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(top = 6.dp, bottom = 112.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            items(filtered, key = { it.pkg }) { app ->
                val enabled = AppPrefs.isAppEnabled(app.pkg)
                val iconBmp by produceState<ImageBitmap?>(null, app.pkg) {
                    value = withContext(Dispatchers.IO) {
                        runCatching { drawableToBitmap(ctx.packageManager.getApplicationIcon(app.pkg)) }.getOrNull()
                    }
                }
                Surface(
                    shape = RoundedCornerShape(22.dp),
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    modifier = Modifier.fillMaxWidth().clickable { AppPrefs.setAppEnabled(app.pkg, !enabled) },
                ) {
                    Row(Modifier.padding(horizontal = 14.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        if (iconBmp != null) {
                            Image(iconBmp!!, app.label, modifier = Modifier.size(40.dp).clip(RoundedCornerShape(12.dp)))
                        } else {
                            Box(Modifier.size(40.dp).clip(RoundedCornerShape(12.dp)).background(MaterialTheme.colorScheme.surfaceContainerHigh))
                        }
                        Column(Modifier.weight(1f)) {
                            Text(app.label, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(app.pkg, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        Switch(checked = enabled, onCheckedChange = { AppPrefs.setAppEnabled(app.pkg, it) })
                    }
                }
            }
        }
    }
}

// ── MODELS TAB (59 offline ML Kit neural language models) ────────────────────

@Composable
fun ModelsScreen() {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var query by remember { mutableStateOf("") }
    LaunchedEffect(Unit) { TranslateEngine.refreshDownloadedModels() }

    val models = remember(query, TranslateEngine.downloadedCodes.size, AppPrefs.myLang.value, AppPrefs.partnerLang.value) {
        val q = query.trim().lowercase()
        val filtered = if (q.isEmpty()) TranslateEngine.allModels
        else TranslateEngine.allModels
            .filter { it.displayName.lowercase().contains(q) || it.nativeName.lowercase().contains(q) || it.code.lowercase().contains(q) }
            .sortedWith(
                compareBy<LangModelItem> {
                    when {
                        it.code.lowercase() == q -> 0
                        it.displayName.lowercase().startsWith(q) -> 1
                        it.nativeName.lowercase().startsWith(q) -> 2
                        else -> 3
                    }
                }.thenBy { it.displayName },
            )
        if (q.isEmpty()) {
            filtered.sortedWith(
                compareByDescending<LangModelItem> {
                    it.code == AppPrefs.myLang.value || it.code == AppPrefs.partnerLang.value
                }.thenByDescending {
                    TranslateEngine.downloadedCodes[it.code] == true
                }.thenBy { it.displayName },
            )
        } else filtered
    }

    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        Spacer(Modifier.height(10.dp))
        // Language pair selector card (Column prevents helper text from overlapping the row!)
        Surface(
            shape = RoundedCornerShape(24.dp),
            color = MaterialTheme.colorScheme.surfaceContainer,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(Modifier.fillMaxWidth().padding(14.dp)) {
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text("Me (I read)", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(
                            TranslateEngine.labelFor(AppPrefs.myLang.value),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Surface(
                        onClick = {
                            AppPrefs.swapLanguages()
                            TranslateEngine.prewarmPairAsync(AppPrefs.myLang.value, AppPrefs.partnerLang.value)
                            AyXlateAccessibilityService.instance?.onLanguagePairChanged()
                        },
                        shape = CircleShape,
                        color = if (AppPrefs.partnerLang.value == "auto") MaterialTheme.colorScheme.surfaceContainerHigh else ACCENT_GREEN,
                        modifier = Modifier.size(40.dp),
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                Icons.Filled.SwapHoriz,
                                "swap",
                                tint = if (AppPrefs.partnerLang.value == "auto") MaterialTheme.colorScheme.onSurfaceVariant else Color(0xFF0B0E11),
                            )
                        }
                    }
                    Column(Modifier.weight(1f), horizontalAlignment = Alignment.End) {
                        Text("Other", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(
                            TranslateEngine.labelFor(AppPrefs.partnerLang.value),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                Spacer(Modifier.height(10.dp))
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        if (AppPrefs.partnerLang.value == "auto") {
                            "Any language on screen → ${TranslateEngine.labelFor(AppPrefs.myLang.value)}"
                        } else {
                            "Two-way: ${TranslateEngine.labelFor(AppPrefs.myLang.value)} ⇄ ${TranslateEngine.labelFor(AppPrefs.partnerLang.value)}"
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(1f).padding(end = 8.dp),
                    )
                    Surface(
                        onClick = {
                            AppPrefs.setPartnerLang("auto")
                            AyXlateAccessibilityService.instance?.onLanguagePairChanged()
                        },
                        shape = CircleShape,
                        color = if (AppPrefs.partnerLang.value == "auto") ACCENT_GREEN else MaterialTheme.colorScheme.surfaceContainerHigh,
                    ) {
                        Text(
                            if (AppPrefs.partnerLang.value == "auto") "Any ✓" else "Set Any",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            color = if (AppPrefs.partnerLang.value == "auto") Color(0xFF0B0E11) else MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                        )
                    }
                }
            }
        }
        Spacer(Modifier.height(8.dp))
        OutlinedTextField(
            value = query,
            onValueChange = { query = it },
            placeholder = { Text(Lang.t("Search languages")) },
            leadingIcon = { Icon(Icons.Filled.Search, null) },
            singleLine = true,
            shape = RoundedCornerShape(22.dp),
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(6.dp))
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(top = 6.dp, bottom = 112.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            items(models, key = { it.code }) { m ->
                val ready = TranslateEngine.downloadedCodes[m.code] == true
                val busy = TranslateEngine.downloadingCodes[m.code] == true
                val isMine = AppPrefs.myLang.value == m.code
                val isPartner = AppPrefs.partnerLang.value == m.code
                Surface(
                    shape = RoundedCornerShape(22.dp),
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    border = if (isMine || isPartner) BorderStroke(1.dp, ACCENT_GREEN.copy(alpha = 0.65f)) else null,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(Modifier.padding(horizontal = 14.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Column(Modifier.weight(1f)) {
                            Text("${m.displayName} (${m.code.uppercase()})", style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
                            Text(
                                buildString {
                                    append(m.nativeName)
                                    append(" · ~30 MB")
                                    if (ready) append(" · ${Lang.t("Ready offline")}")
                                    if (isMine) append(" · Me")
                                    if (isPartner) append(" · Other")
                                },
                                style = MaterialTheme.typography.labelSmall,
                                color = if (ready) ACCENT_GREEN else MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        if (busy) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                AyXlateLoadingIndicator(size = 20.dp, color = ACCENT_GREEN)
                                Text("~30 MB…", style = MaterialTheme.typography.labelSmall, color = ACCENT_GREEN, fontWeight = FontWeight.SemiBold)
                            }
                        } else if (ready) {
                            Surface(
                                onClick = {
                                    AppPrefs.setMyLang(m.code)
                                    TranslateEngine.prewarmPairAsync(AppPrefs.myLang.value, AppPrefs.partnerLang.value)
                                    AyXlateAccessibilityService.instance?.onLanguagePairChanged()
                                },
                                shape = CircleShape,
                                color = if (isMine) ACCENT_GREEN else MaterialTheme.colorScheme.surfaceContainerHigh,
                            ) {
                                Text(
                                    if (isMine) "Me ✓" else "Me",
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    color = if (isMine) Color(0xFF0B0E11) else MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.padding(horizontal = 11.dp, vertical = 6.dp),
                                )
                            }
                            Surface(
                                onClick = {
                                    if (isMine) {
                                        Toast.makeText(ctx, "Already selected as Me", Toast.LENGTH_SHORT).show()
                                    } else {
                                        AppPrefs.setPartnerLang(m.code)
                                        TranslateEngine.prewarmPairAsync(AppPrefs.myLang.value, AppPrefs.partnerLang.value)
                                        AyXlateAccessibilityService.instance?.onLanguagePairChanged()
                                    }
                                },
                                shape = CircleShape,
                                color = if (isPartner) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.surfaceContainerHigh,
                            ) {
                                Text(
                                    if (isPartner) "Other ✓" else "Other",
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    color = if (isPartner) MaterialTheme.colorScheme.surface else MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                )
                            }
                            Surface(
                                onClick = {
                                    scope.launch {
                                        val ok = TranslateEngine.deleteModel(m.code)
                                        Toast.makeText(ctx, if (ok) "Removed ${m.displayName}" else "Failed to remove", Toast.LENGTH_SHORT).show()
                                    }
                                },
                                shape = CircleShape,
                                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f),
                                modifier = Modifier.size(34.dp),
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(Icons.Filled.DeleteOutline, "delete", modifier = Modifier.size(17.dp))
                                }
                            }
                        } else {
                            Button(
                                onClick = {
                                    scope.launch {
                                        val ok = TranslateEngine.downloadModel(m.code)
                                        Toast.makeText(ctx, if (ok) "${m.displayName} ready offline!" else "Download failed — check network", Toast.LENGTH_SHORT).show()
                                    }
                                },
                                shape = CircleShape,
                                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                                modifier = Modifier.height(34.dp),
                            ) {
                                Icon(Icons.Filled.Download, null, modifier = Modifier.size(15.dp))
                                Spacer(Modifier.width(4.dp))
                                Text(Lang.t("Download"), style = MaterialTheme.typography.labelMedium)
                            }
                        }
                    }
                }
            }
        }
    }
}

// ── SETTINGS TAB ─────────────────────────────────────────────────────────────

@Composable
fun SettingsScreen(
    onOpenAdUnlock: () -> Unit,
    onOpenWhatsNew: () -> Unit,
    onOpenLanguages: () -> Unit,
) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val scheme = MaterialTheme.colorScheme
    val spin = remember { Animatable(0f) }
    val setListState = remember { LazyListState() }
    LaunchedEffect(setListState) {
        snapshotFlow { setListState.firstVisibleItemIndex * 180f + setListState.firstVisibleItemScrollOffset * 0.45f }
            .collectLatest { px ->
                spin.animateTo(px * 0.16f, spring(Spring.DampingRatioNoBouncy, 26f))
            }
    }
    var syncMsg by remember { mutableStateOf("") }
    var syncing by remember { mutableStateOf(false) }
    var expandedCard by remember { mutableStateOf<String?>(null) }
    val accOn = AyXlateAccessibilityService.isAccessibilityEnabled(ctx)
    var nowMs by remember { mutableStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) {
        while (true) {
            nowMs = System.currentTimeMillis()
            delay(1000L)
        }
    }
    val unlocked = !AppPrefs.adEnabled.value || (!AppPrefs.backendForceLock.value && nowMs < AppPrefs.unlockedUntilMs.longValue)
    val liveClock = AppPrefs.formatLiveCountdown(nowMs)

    // Expressive Bento Cards Settings matching Home style (alternating monochrome tones + smooth expand)!
    LazyColumn(
        state = setListState,
        modifier = Modifier.fillMaxSize().animateContentSize(spring(0.84f, 380f)),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 14.dp, bottom = 112.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item(key = "s_bento_1") {
            Row(Modifier.fillMaxWidth().height(132.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                AyXlateBentoCard(
                    icon = Icons.Filled.Translate,
                    title = "Translation",
                    sub = if (AppPrefs.autoDetectSource.value) "Auto-detect ON" else "Manual pair",
                    badgeShape = BadgeShape.COOKIE_9,
                    tone = 1,
                    spin = spin,
                    modifier = Modifier.weight(1f).fillMaxHeight(),
                    onClick = { expandedCard = if (expandedCard == "translation") null else "translation" },
                )
                AyXlateBentoCard(
                    icon = Icons.Filled.Palette,
                    title = "Appearance",
                    sub = currentPalette().name,
                    badgeShape = BadgeShape.FLOWER,
                    tone = 2,
                    spin = spin,
                    modifier = Modifier.weight(1f).fillMaxHeight(),
                    onClick = { expandedCard = if (expandedCard == "appearance") null else "appearance" },
                )
            }
        }
        if (expandedCard == "translation") {
            item(key = "s_exp_trans") {
                SettingsCard("Translation") {
                    ToggleRow("Auto-detect language", "Global auto detect (Any → Me) or two-way pair", AppPrefs.autoDetectSource.value) { AppPrefs.setAutoDetectSource(it) }
                    HorizontalDivider(color = scheme.onSurface.copy(alpha = 0.06f))
                    ToggleRow("Read text in images & videos (OCR)", "Reads Latin & Hindi text inside photos/videos (Android 11+)", AppPrefs.ocrEnabled.value) {
                        AppPrefs.setOcrEnabled(it)
                        AyXlateAccessibilityService.instance?.onLanguagePairChanged()
                    }
                    HorizontalDivider(color = scheme.onSurface.copy(alpha = 0.06f))
                    ToggleRow("Auto-refresh on scroll", "Re-translates smoothly when scrolling stops", AppPrefs.autoTranslate.value) { AppPrefs.setAutoTranslate(it) }
                    HorizontalDivider(color = scheme.onSurface.copy(alpha = 0.06f))
                    ToggleRow("Floating bubble", "Steady pill in selected apps (tap = live translate, hold = reply)", AppPrefs.floatingPillEnabled.value) { AppPrefs.setFloatingPillEnabled(it) }
                    HorizontalDivider(color = scheme.onSurface.copy(alpha = 0.06f))
                    // Adjustable screen overlay text size, box color & opacity with live preview chip!
                    val txtScale = AppPrefs.overlayTextScale.floatValue
                    val pct = (txtScale * 100f).toInt()
                    val alphaPct = AppPrefs.chipAlphaPct.intValue
                    val curBgLong = AppPrefs.chipBgColorArgb.longValue
                    val curTxtLong = AppPrefs.chipTextColorArgb.longValue
                    val previewBg = Color(AppPrefs.resolvedChipBgColor())
                    val previewTxt = Color(curTxtLong.toInt())
                    val chipPresets = remember {
                        listOf(
                            Triple("White", 0xFFFCFCFEL, 0xFF111318L),
                            Triple("AMOLED", 0xFF12141AL, 0xFFFFFFFFL),
                            Triple("Emerald", 0xFF25D366L, 0xFF08100BL),
                            Triple("Amber", 0xFFFFE082L, 0xFF1B1404L),
                            Triple("Sky", 0xFFCFE9FFL, 0xFF0A1D2EL),
                            Triple("Rose", 0xFFFFD6E0L, 0xFF2B0E18L),
                            Triple("Lavender", 0xFFE4D7FFL, 0xFF1E1333L),
                            Triple("Slate", 0xFF2B3240L, 0xFFFFFFFFL),
                            Triple("Mint", 0xFFCFFFE5L, 0xFF082417L),
                            Triple("Crimson", 0xFF8B1E2DL, 0xFFFFFFFFL),
                        )
                    }
                    Column(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Text("Box color", style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f))
                            Text(
                                chipPresets.firstOrNull { it.second == curBgLong }?.first ?: "Custom",
                                style = MaterialTheme.typography.labelLarge,
                                color = ACCENT_GREEN,
                            )
                        }
                        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            chipPresets.forEach { (name, bgArgb, txtArgb) ->
                                val sel = curBgLong == bgArgb
                                Surface(
                                    onClick = {
                                        AppPrefs.setChipStyle(bgArgb, txtArgb)
                                        AyXlateAccessibilityService.instance?.onStyleChanged()
                                    },
                                    shape = RoundedCornerShape(14.dp),
                                    color = if (sel) ACCENT_GREEN.copy(alpha = 0.20f) else scheme.surfaceContainerHigh,
                                    border = BorderStroke(if (sel) 1.8.dp else 0.8.dp, if (sel) ACCENT_GREEN else scheme.onSurface.copy(alpha = 0.12f)),
                                ) {
                                    Row(Modifier.padding(horizontal = 10.dp, vertical = 7.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                        Box(
                                            Modifier.size(15.dp).clip(CircleShape).background(Color(bgArgb.toInt()))
                                                .border(0.8.dp, scheme.onSurface.copy(alpha = 0.25f), CircleShape),
                                        )
                                        Text(name, style = MaterialTheme.typography.labelMedium, maxLines = 1)
                                    }
                                }
                            }
                        }
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Text("Box opacity", style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f))
                            Text("$alphaPct%", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold, color = ACCENT_GREEN)
                        }
                        Slider(
                            value = alphaPct.toFloat(),
                            onValueChange = {
                                AppPrefs.setChipAlphaPct(it.toInt())
                                AyXlateAccessibilityService.instance?.onStyleChanged()
                            },
                            valueRange = 40f..100f,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Text("Screen text size", style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f))
                            Text("$pct%", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold, color = ACCENT_GREEN)
                        }
                        Slider(
                            value = txtScale,
                            onValueChange = {
                                AppPrefs.setOverlayTextScale(it)
                                AyXlateAccessibilityService.instance?.onStyleChanged()
                            },
                            valueRange = 0.75f..1.80f,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = previewBg,
                            border = BorderStroke(1.dp, Color(0x2A808080)),
                        ) {
                            Text(
                                "Preview: नमस्ते दोस्त!",
                                color = previewTxt,
                                fontSize = androidx.compose.ui.unit.TextUnit(12f * txtScale, androidx.compose.ui.unit.TextUnitType.Sp),
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                            )
                        }
                    }
                    HorizontalDivider(color = scheme.onSurface.copy(alpha = 0.06f))
                    Row(Modifier.fillMaxWidth().clickable {
                        TranslateEngine.clearCache()
                        Toast.makeText(ctx, "Cache cleared", Toast.LENGTH_SHORT).show()
                    }.padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("Clear memory cache", style = MaterialTheme.typography.bodyLarge)
                            Text("${TranslateEngine.cacheSize()} cached phrases", style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant)
                        }
                        Icon(Icons.Filled.DeleteOutline, null, tint = scheme.onSurfaceVariant)
                    }
                }
            }
        }
        if (expandedCard == "appearance") {
            item(key = "s_exp_app") {
                SettingsCard("Appearance") {
                    ToggleRow("Dark OLED theme", "Pure black frame with rounded 40dp sheet", AppPrefs.darkMode.value) { AppPrefs.setDarkMode(it) }
                    Spacer(Modifier.height(8.dp))
                    Text("Palette", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.height(6.dp))
                    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        AYX_TRANSLATE_PALETTES.forEach { pal ->
                            val sel = AppPrefs.paletteId.value == pal.id
                            Surface(
                                onClick = { AppPrefs.setPalette(pal.id) },
                                shape = RoundedCornerShape(14.dp),
                                color = if (sel) pal.primaryDark.copy(alpha = 0.22f) else scheme.surfaceContainerHigh,
                                border = BorderStroke(if (sel) 1.8.dp else 0.8.dp, if (sel) pal.primaryDark else scheme.onSurface.copy(alpha = 0.1f)),
                            ) {
                                Row(Modifier.padding(horizontal = 10.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Box(Modifier.size(14.dp).clip(CircleShape).background(pal.primaryDark))
                                    Text(pal.name, style = MaterialTheme.typography.labelMedium, maxLines = 1)
                                }
                            }
                        }
                    }
                    Spacer(Modifier.height(10.dp))
                    ToggleRow("Loading shapes", "Expressive morphing polygon loaders", AppPrefs.loadingShapesOn.value) { AppPrefs.setLoadingShapesOn(it) }
                    Spacer(Modifier.height(6.dp))
                    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        AyXlateLoadingShapes.names.forEachIndexed { idx, name ->
                            val sel = AppPrefs.loadingShapeSet.intValue == idx
                            Surface(
                                onClick = { AppPrefs.setLoadingShapeSet(idx) },
                                shape = RoundedCornerShape(14.dp),
                                color = if (sel) scheme.primary.copy(alpha = 0.18f) else scheme.surfaceContainerHigh,
                            ) {
                                Column(Modifier.padding(horizontal = 12.dp, vertical = 8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                                    AyXlateLoadingIndicator(size = 24.dp, setOverride = idx, color = if (sel) scheme.primary else scheme.onSurface)
                                    Spacer(Modifier.height(4.dp))
                                    Text(name, style = MaterialTheme.typography.labelSmall)
                                }
                            }
                        }
                    }
                }
            }
        }
        item(key = "s_bento_2") {
            Row(Modifier.fillMaxWidth().height(132.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                AyXlateBentoCard(
                    icon = Icons.Filled.LockOpen,
                    title = "Ad Unlock",
                    sub = if (unlocked) (if (AppPrefs.adEnabled.value) "$liveClock left" else "Unlimited") else "3-step browser unlock",
                    badgeShape = BadgeShape.COOKIE_6,
                    tone = 0,
                    spin = spin,
                    modifier = Modifier.weight(1f).fillMaxHeight(),
                    onClick = onOpenAdUnlock,
                )
                AyXlateBentoCard(
                    icon = Icons.Filled.Language,
                    title = "App Language",
                    sub = Lang.currentName(),
                    badgeShape = BadgeShape.SUNNY,
                    tone = 1,
                    spin = spin,
                    modifier = Modifier.weight(1f).fillMaxHeight(),
                    onClick = onOpenLanguages,
                )
            }
        }
        item(key = "s_bento_3") {
            Row(Modifier.fillMaxWidth().height(132.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                AyXlateBentoCard(
                    icon = Icons.Filled.SystemUpdate,
                    title = "Updates",
                    sub = "v${BuildConfig.VERSION_NAME} · What's New",
                    badgeShape = BadgeShape.PENTAGON,
                    tone = 2,
                    spin = spin,
                    modifier = Modifier.weight(1f).fillMaxHeight(),
                    onClick = onOpenWhatsNew,
                )
                AyXlateBentoCard(
                    icon = Icons.Filled.AccessibilityNew,
                    title = "Accessibility",
                    sub = if (accOn) "Service ON" else "Tap to enable",
                    badgeShape = BadgeShape.CLOVER_4,
                    tone = 0,
                    spin = spin,
                    modifier = Modifier.weight(1f).fillMaxHeight(),
                    onClick = { runCatching { ctx.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) } },
                )
            }
        }
        item(key = "s_sync") {
            SettingsCard("Backend Sync") {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Column(Modifier.weight(1f)) {
                        Text("Ad schedule, releases & alerts", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                        Text(syncMsg.ifBlank { "Auto-syncs every ${AppPrefs.formatDuration(AppPrefs.syncIntervalMinutes.intValue)}" }, style = MaterialTheme.typography.labelSmall, color = if (syncMsg.isNotBlank()) ACCENT_GREEN else scheme.onSurfaceVariant)
                    }
                    OutlinedButton(onClick = {
                        scope.launch {
                            syncing = true
                            val ok = BackendClient.syncAll(ctx)
                            syncing = false
                            syncMsg = if (ok) "Synced successfully" else "Backend offline — using saved config"
                        }
                    }, shape = CircleShape) {
                        if (syncing) AyXlateLoadingIndicator(size = 18.dp) else Text("Sync")
                    }
                }
            }
        }
        item(key = "s_bento_4") {
            val activeVoiceLabel = when {
                AppPrefs.voiceEngine.value == "neural" && VoiceManager.globalReady.value && VoiceManager.supertonicReady.value -> "HD Global 41"
                AppPrefs.voiceEngine.value == "neural" && VoiceManager.supertonicReady.value -> "Global 31 Langs"
                AppPrefs.voiceEngine.value == "neural" && VoiceManager.globalReady.value ->
                    if (AppPrefs.voiceGender.value == "male") "HD Studio · Male" else "HD Studio · Female"
                AppPrefs.voiceEngine.value == "neural" && VoiceManager.bnReady.value -> "HD Bengali Pack"
                AppPrefs.voiceEngine.value == "neural" -> "HD Pack (Setup)"
                else -> "Google Default"
            }
            Row(Modifier.fillMaxWidth().height(132.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                AyXlateBentoCard(
                    icon = Icons.Filled.RecordVoiceOver,
                    title = "Voice",
                    sub = activeVoiceLabel,
                    badgeShape = BadgeShape.COOKIE_9,
                    tone = 0,
                    spin = spin,
                    modifier = Modifier.weight(1f).fillMaxHeight(),
                    onClick = {
                        VoiceManager.refreshDownloaded(ctx)
                        expandedCard = if (expandedCard == "voice") null else "voice"
                    },
                )
                AyXlateBentoCard(
                    icon = Icons.Filled.Security,
                    title = "Privacy",
                    sub = "On-device · Never uploads",
                    badgeShape = BadgeShape.COOKIE_12,
                    tone = 1,
                    spin = spin,
                    modifier = Modifier.weight(1f).fillMaxHeight(),
                    onClick = { Toast.makeText(ctx, "All translations run locally on your device", Toast.LENGTH_SHORT).show() },
                )
            }
        }
        if (expandedCard == "voice") {
            item(key = "s_exp_voice") {
                SettingsCard("Voice Playback") {
                    val curEngine = AppPrefs.voiceEngine.value
                    val curGender = AppPrefs.voiceGender.value
                    val speed = AppPrefs.voiceSpeed.floatValue
                    val usedMb = VoiceManager.downloadedSizeMb(ctx)
                    val kokoroReady = VoiceManager.globalReady.value
                    val superReady = VoiceManager.supertonicReady.value
                    val bnReady = VoiceManager.bnReady.value
                    val dlProg = VoiceManager.downloadProgress.floatValue
                    val stProg = VoiceManager.supertonicProgress.floatValue
                    val bnProg = VoiceManager.bnDownloadProgress.floatValue
                    val legacyMb = VoiceManager.legacySizeMb.value
                    var showMoreLangs by remember { mutableStateOf(false) }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf("google" to "Google Default", "neural" to "HD Human Pack").forEach { (id, label) ->
                            val sel = curEngine == id
                            Surface(
                                onClick = { AppPrefs.setVoiceEngine(id) },
                                shape = CircleShape,
                                color = if (sel) ACCENT_GREEN else scheme.surfaceContainerHigh,
                                border = BorderStroke(1.dp, if (sel) ACCENT_GREEN else scheme.onSurface.copy(alpha = 0.12f)),
                                modifier = Modifier.weight(1f).height(42.dp),
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Text(
                                        label,
                                        color = if (sel) Color(0xFF0A0D10) else scheme.onSurface,
                                        style = MaterialTheme.typography.labelLarge,
                                        fontWeight = if (sel) FontWeight.Bold else FontWeight.Medium,
                                        maxLines = 1,
                                    )
                                }
                            }
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    if (curEngine == "google") {
                        // STRICT Google-only controls (zero downloadable GitHub pack UI here!).
                        Text(
                            "Built-in device voice (0 MB extra). One Google engine speaks every installed language offline.",
                            style = MaterialTheme.typography.bodySmall,
                            color = scheme.onSurfaceVariant,
                        )
                        Spacer(Modifier.height(6.dp))
                        OutlinedButton(
                            onClick = { showMoreLangs = !showMoreLangs },
                            shape = CircleShape,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Icon(if (showMoreLangs) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore, null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(if (showMoreLangs) "Hide Regional Packs" else "More Global Languages (UR, ML, FA, GU, NE, SW, KA, KK)")
                        }
                        if (showMoreLangs) {
                            Spacer(Modifier.height(6.dp))
                            VoiceManager.extraPacks.forEach { ep ->
                                val ready = VoiceManager.extraReady[ep.id] == true
                                val epProg = VoiceManager.extraProgress[ep.id] ?: -1f
                                Surface(
                                    shape = RoundedCornerShape(16.dp),
                                    color = if (ready) ACCENT_GREEN.copy(alpha = 0.10f) else scheme.surfaceContainerHigh,
                                    border = BorderStroke(if (ready) 1.2.dp else 0.7.dp, if (ready) ACCENT_GREEN else scheme.onSurface.copy(alpha = 0.08f)),
                                    modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp),
                                ) {
                                    Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                            Column(Modifier.weight(1f)) {
                                                Text(ep.title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
                                                Text("${ep.sizeMb} MB · ${ep.subtitle}", style = MaterialTheme.typography.labelSmall, color = scheme.onSurfaceVariant)
                                            }
                                            if (epProg >= 0f) {
                                                Text("${(epProg * 100f).toInt()}%", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold, color = ACCENT_GREEN)
                                            } else if (ready) {
                                                val epPlaying = VoiceManager.isSpeaking(ep.sampleText)
                                                Surface(
                                                    onClick = { VoiceManager.speak(ctx, ep.sampleText, ep.langCode, forceEngine = ep.id) },
                                                    shape = CircleShape,
                                                    color = ACCENT_GREEN.copy(alpha = 0.20f),
                                                    modifier = Modifier.size(30.dp),
                                                ) {
                                                    Box(contentAlignment = Alignment.Center) {
                                                        Icon(if (epPlaying) Icons.Filled.Stop else Icons.Filled.PlayArrow, null, tint = ACCENT_GREEN, modifier = Modifier.size(15.dp))
                                                    }
                                                }
                                                Icon(
                                                    Icons.Filled.DeleteOutline,
                                                    "delete_ep",
                                                    tint = scheme.onSurfaceVariant,
                                                    modifier = Modifier.size(20.dp).clickable {
                                                        VoiceManager.deleteExtraPack(ctx, ep.id)
                                                        Toast.makeText(ctx, "Removed ${ep.title}", Toast.LENGTH_SHORT).show()
                                                    },
                                                )
                                            } else {
                                                Button(
                                                    onClick = {
                                                        VoiceManager.downloadExtraPack(ctx, ep) { _, msg ->
                                                            Toast.makeText(ctx, msg, Toast.LENGTH_SHORT).show()
                                                        }
                                                    },
                                                    shape = CircleShape,
                                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                                    modifier = Modifier.height(30.dp),
                                                ) {
                                                    Text("${ep.sizeMb} MB", style = MaterialTheme.typography.labelSmall)
                                                }
                                            }
                                        }
                                        if (epProg >= 0f) {
                                            LinearProgressIndicator(
                                                progress = { epProg.coerceIn(0.02f, 1f) },
                                                color = ACCENT_GREEN,
                                                trackColor = scheme.onSurface.copy(alpha = 0.12f),
                                                modifier = Modifier.fillMaxWidth().height(4.dp).clip(CircleShape),
                                            )
                                        }
                                    }
                                }
                            }
                        }
                        Spacer(Modifier.height(8.dp))
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Text("Voice speed", style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f))
                            Text("%.1fx".format(speed), style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold, color = ACCENT_GREEN)
                        }
                        Slider(
                            value = speed,
                            onValueChange = { AppPrefs.setVoiceSpeed(it) },
                            valueRange = 0.6f..1.6f,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            val gSample = when (AppPrefs.myLang.value) {
                                "bn" -> "হ্যালো, এটি গুগল ভয়েস"
                                "hi" -> "नमस्ते, यह गूगल आवाज़ है"
                                "es" -> "Hola, esta es la voz de Google"
                                else -> "Hello, this is Google default voice"
                            }
                            val gPlaying = VoiceManager.isSpeaking(gSample)
                            OutlinedButton(
                                onClick = {
                                    VoiceManager.speak(ctx, gSample, AppPrefs.myLang.value, forceEngine = "google")
                                },
                                shape = CircleShape,
                                modifier = Modifier.weight(1f),
                            ) {
                                Icon(if (gPlaying) Icons.Filled.Stop else Icons.Filled.PlayArrow, null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text(if (gPlaying) "Stop" else "Test voice")
                            }
                            Button(
                                onClick = {
                                    runCatching {
                                        ctx.startActivity(Intent("com.android.tts.engine.INSTALL_TTS_DATA").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                                    }.onFailure {
                                        Toast.makeText(ctx, "Google TTS voice installer not available", Toast.LENGTH_SHORT).show()
                                    }
                                },
                                shape = CircleShape,
                                modifier = Modifier.weight(1.2f),
                            ) {
                                Text("Install HD Voices", maxLines = 1)
                            }
                        }
                    } else {
                        // STRICT HD Human Pack controls (zero Google installer button here!).
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                "Global Neural Voice Packs (41 langs)",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.weight(1f),
                            )
                            Text("$usedMb MB used", style = MaterialTheme.typography.labelSmall, color = scheme.onSurfaceVariant)
                        }
                        Spacer(Modifier.height(6.dp))
                        // 1. Kokoro v1.0 FP32 Studio Pack (334 MB — EN, HI, ES, FR, IT, JA, PT, ZH)
                        Surface(
                            shape = RoundedCornerShape(18.dp),
                            color = if (kokoroReady) ACCENT_GREEN.copy(alpha = 0.12f) else scheme.surfaceContainerHigh,
                            border = BorderStroke(
                                if (kokoroReady) 1.4.dp else 0.8.dp,
                                if (kokoroReady) ACCENT_GREEN else scheme.onSurface.copy(alpha = 0.10f),
                            ),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Column(Modifier.weight(1f)) {
                                        Text("Kokoro v1.0 FP32 · Studio Pack", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Bold)
                                        Text(
                                            "${VoiceManager.KOKORO_SIZE_MB} MB · 53 natural voices · EN, HI, ES, FR, IT, JA, PT, ZH",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = scheme.onSurfaceVariant,
                                        )
                                    }
                                    if (dlProg >= 0f) {
                                        Text("${(dlProg * 100f).toInt()}%", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold, color = ACCENT_GREEN)
                                    } else if (kokoroReady) {
                                        Icon(
                                            Icons.Filled.DeleteOutline,
                                            "delete",
                                            tint = scheme.onSurfaceVariant,
                                            modifier = Modifier.size(22.dp).clickable {
                                                VoiceManager.deleteKokoroModel(ctx)
                                                Toast.makeText(ctx, "Removed Kokoro Studio Pack", Toast.LENGTH_SHORT).show()
                                            },
                                        )
                                    } else {
                                        Button(
                                            onClick = {
                                                VoiceManager.downloadKokoroModel(ctx) { _, msg ->
                                                    Toast.makeText(ctx, msg, Toast.LENGTH_SHORT).show()
                                                }
                                            },
                                            shape = CircleShape,
                                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                                            modifier = Modifier.height(34.dp),
                                        ) {
                                            Icon(Icons.Filled.Download, null, modifier = Modifier.size(15.dp))
                                            Spacer(Modifier.width(4.dp))
                                            Text("${VoiceManager.KOKORO_SIZE_MB} MB", style = MaterialTheme.typography.labelMedium)
                                        }
                                    }
                                }
                                if (dlProg >= 0f) {
                                    LinearProgressIndicator(
                                        progress = { dlProg.coerceIn(0.02f, 1f) },
                                        color = ACCENT_GREEN,
                                        trackColor = scheme.onSurface.copy(alpha = 0.12f),
                                        modifier = Modifier.fillMaxWidth().height(5.dp).clip(CircleShape),
                                    )
                                }
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    listOf("female" to "Female", "male" to "Male").forEach { (g, gLabel) ->
                                        val gSel = curGender == g
                                        Surface(
                                            onClick = { AppPrefs.setVoiceGender(g) },
                                            shape = CircleShape,
                                            color = if (gSel) scheme.onSurface else scheme.surfaceContainer,
                                            modifier = Modifier.weight(1f).height(36.dp),
                                        ) {
                                            Box(contentAlignment = Alignment.Center) {
                                                Text(
                                                    gLabel,
                                                    color = if (gSel) scheme.surface else scheme.onSurface,
                                                    style = MaterialTheme.typography.labelMedium,
                                                    fontWeight = FontWeight.Bold,
                                                )
                                            }
                                        }
                                    }
                                    if (kokoroReady) {
                                        val sampleLang = if (AppPrefs.myLang.value in VoiceManager.kokoroLangs) AppPrefs.myLang.value else "en"
                                        val sampleTxt = when (sampleLang) {
                                            "hi" -> "नमस्ते, यह कोकोरो स्टूडियो असली आवाज़ है"
                                            "es" -> "Hola, esta es una voz de estudio natural"
                                            "fr" -> "Bonjour, ceci est une voix naturelle"
                                            "it" -> "Ciao, questa è una voce naturale"
                                            "pt" -> "Olá, esta é uma voz natural"
                                            else -> "Hello, this is the Kokoro studio human voice"
                                        }
                                        val playing = VoiceManager.isSpeaking(sampleTxt)
                                        Surface(
                                            onClick = {
                                                VoiceManager.speak(ctx, sampleTxt, sampleLang, forceEngine = "kokoro")
                                            },
                                            shape = CircleShape,
                                            color = ACCENT_GREEN.copy(alpha = 0.20f),
                                            modifier = Modifier.size(36.dp),
                                        ) {
                                            Box(contentAlignment = Alignment.Center) {
                                                Icon(
                                                    if (playing) Icons.Filled.Stop else Icons.Filled.PlayArrow,
                                                    "sample",
                                                    tint = ACCENT_GREEN,
                                                    modifier = Modifier.size(18.dp),
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                        Spacer(Modifier.height(8.dp))
                        // 2. Supertonic 3 Global 31-Language Pack (123 MB — AR, DE, RU, KO, TR, ID, VI, PL, NL, UK + 21 more)
                        Surface(
                            shape = RoundedCornerShape(18.dp),
                            color = if (superReady) ACCENT_GREEN.copy(alpha = 0.12f) else scheme.surfaceContainerHigh,
                            border = BorderStroke(
                                if (superReady) 1.4.dp else 0.8.dp,
                                if (superReady) ACCENT_GREEN else scheme.onSurface.copy(alpha = 0.10f),
                            ),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Column(Modifier.weight(1f)) {
                                        Text("Global 31-Lang Pack · Supertonic 3", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Bold)
                                        Text(
                                            "${VoiceManager.SUPERTONIC_SIZE_MB} MB · AR, DE, RU, KO, TR, ID, VI, NL, PL, UK, RO, SV, CS, EL, HU + 16 more",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = scheme.onSurfaceVariant,
                                        )
                                    }
                                    if (stProg >= 0f) {
                                        Text("${(stProg * 100f).toInt()}%", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold, color = ACCENT_GREEN)
                                    } else if (superReady) {
                                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                                            val stLang = if (AppPrefs.myLang.value in VoiceManager.supertonicLangs) AppPrefs.myLang.value else "ar"
                                            val stSample = when (stLang) {
                                                "ar" -> "مرحبا، هذا صوت عالمي طبيعي"
                                                "hi" -> "नमस्ते, यह ग्लोबल आवाज़ है"
                                                "de" -> "Hallo, dies ist eine natürliche Stimme"
                                                "ru" -> "Привет, это естественный голос"
                                                "ko" -> "안녕하세요, 자연스러운 음성입니다"
                                                else -> "Hello, this is a global human voice"
                                            }
                                            val stPlaying = VoiceManager.isSpeaking(stSample)
                                            Surface(
                                                onClick = { VoiceManager.speak(ctx, stSample, stLang, forceEngine = "supertonic") },
                                                shape = CircleShape,
                                                color = ACCENT_GREEN.copy(alpha = 0.20f),
                                                modifier = Modifier.size(32.dp),
                                            ) {
                                                Box(contentAlignment = Alignment.Center) {
                                                    Icon(if (stPlaying) Icons.Filled.Stop else Icons.Filled.PlayArrow, "sample_st", tint = ACCENT_GREEN, modifier = Modifier.size(16.dp))
                                                }
                                            }
                                            Icon(
                                                Icons.Filled.DeleteOutline,
                                                "delete_st",
                                                tint = scheme.onSurfaceVariant,
                                                modifier = Modifier.size(22.dp).clickable {
                                                    VoiceManager.deleteSupertonicModel(ctx)
                                                    Toast.makeText(ctx, "Removed Global 31-Lang Pack", Toast.LENGTH_SHORT).show()
                                                },
                                            )
                                        }
                                    } else {
                                        Button(
                                            onClick = {
                                                VoiceManager.downloadSupertonicModel(ctx) { _, msg ->
                                                    Toast.makeText(ctx, msg, Toast.LENGTH_SHORT).show()
                                                }
                                            },
                                            shape = CircleShape,
                                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                                            modifier = Modifier.height(34.dp),
                                        ) {
                                            Icon(Icons.Filled.Download, null, modifier = Modifier.size(15.dp))
                                            Spacer(Modifier.width(4.dp))
                                            Text("${VoiceManager.SUPERTONIC_SIZE_MB} MB", style = MaterialTheme.typography.labelMedium)
                                        }
                                    }
                                }
                                if (stProg >= 0f) {
                                    LinearProgressIndicator(
                                        progress = { stProg.coerceIn(0.02f, 1f) },
                                        color = ACCENT_GREEN,
                                        trackColor = scheme.onSurface.copy(alpha = 0.12f),
                                        modifier = Modifier.fillMaxWidth().height(5.dp).clip(CircleShape),
                                    )
                                }
                            }
                        }
                        Spacer(Modifier.height(8.dp))
                        // 3. Bengali FP32 Add-on (103 MB)
                        Surface(
                            shape = RoundedCornerShape(18.dp),
                            color = if (bnReady) ACCENT_GREEN.copy(alpha = 0.12f) else scheme.surfaceContainerHigh,
                            border = BorderStroke(
                                if (bnReady) 1.4.dp else 0.8.dp,
                                if (bnReady) ACCENT_GREEN else scheme.onSurface.copy(alpha = 0.10f),
                            ),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Column(Modifier.weight(1f)) {
                                        Text("Bengali (BN) · HD Add-on", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Bold)
                                        Text(
                                            "${VoiceManager.BN_SIZE_MB} MB · Coqui VITS FP32 · Natural Female voice",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = scheme.onSurfaceVariant,
                                        )
                                    }
                                    if (bnProg >= 0f) {
                                        Text("${(bnProg * 100f).toInt()}%", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold, color = ACCENT_GREEN)
                                    } else if (bnReady) {
                                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                                            val bnSample = "হ্যালো, এটি বাংলা ন্যাচারাল ভয়েস"
                                            val bnPlaying = VoiceManager.isSpeaking(bnSample)
                                            Surface(
                                                onClick = { VoiceManager.speak(ctx, bnSample, "bn", forceEngine = "bn") },
                                                shape = CircleShape,
                                                color = ACCENT_GREEN.copy(alpha = 0.20f),
                                                modifier = Modifier.size(32.dp),
                                            ) {
                                                Box(contentAlignment = Alignment.Center) {
                                                    Icon(if (bnPlaying) Icons.Filled.Stop else Icons.Filled.PlayArrow, "sample_bn", tint = ACCENT_GREEN, modifier = Modifier.size(16.dp))
                                                }
                                            }
                                            Icon(
                                                Icons.Filled.DeleteOutline,
                                                "delete_bn",
                                                tint = scheme.onSurfaceVariant,
                                                modifier = Modifier.size(22.dp).clickable {
                                                    VoiceManager.deleteBnModel(ctx)
                                                    Toast.makeText(ctx, "Removed Bengali HD Voice", Toast.LENGTH_SHORT).show()
                                                },
                                            )
                                        }
                                    } else {
                                        Button(
                                            onClick = {
                                                VoiceManager.downloadBnModel(ctx) { _, msg ->
                                                    Toast.makeText(ctx, msg, Toast.LENGTH_SHORT).show()
                                                }
                                            },
                                            shape = CircleShape,
                                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                                            modifier = Modifier.height(34.dp),
                                        ) {
                                            Icon(Icons.Filled.Download, null, modifier = Modifier.size(15.dp))
                                            Spacer(Modifier.width(4.dp))
                                            Text("${VoiceManager.BN_SIZE_MB} MB", style = MaterialTheme.typography.labelMedium)
                                        }
                                    }
                                }
                                if (bnProg >= 0f) {
                                    LinearProgressIndicator(
                                        progress = { bnProg.coerceIn(0.02f, 1f) },
                                        color = ACCENT_GREEN,
                                        trackColor = scheme.onSurface.copy(alpha = 0.12f),
                                        modifier = Modifier.fillMaxWidth().height(5.dp).clip(CircleShape),
                                    )
                                }
                            }
                        }
                        Spacer(Modifier.height(6.dp))
                        OutlinedButton(
                            onClick = { showMoreLangs = !showMoreLangs },
                            shape = CircleShape,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Icon(if (showMoreLangs) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore, null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(if (showMoreLangs) "Hide Regional Packs" else "More Global Languages (UR, ML, FA, GU, NE, SW, KA, KK)")
                        }
                        if (showMoreLangs) {
                            Spacer(Modifier.height(6.dp))
                            VoiceManager.extraPacks.forEach { ep ->
                                val ready = VoiceManager.extraReady[ep.id] == true
                                val epProg = VoiceManager.extraProgress[ep.id] ?: -1f
                                Surface(
                                    shape = RoundedCornerShape(16.dp),
                                    color = if (ready) ACCENT_GREEN.copy(alpha = 0.10f) else scheme.surfaceContainerHigh,
                                    border = BorderStroke(if (ready) 1.2.dp else 0.7.dp, if (ready) ACCENT_GREEN else scheme.onSurface.copy(alpha = 0.08f)),
                                    modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp),
                                ) {
                                    Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                            Column(Modifier.weight(1f)) {
                                                Text(ep.title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
                                                Text("${ep.sizeMb} MB · ${ep.subtitle}", style = MaterialTheme.typography.labelSmall, color = scheme.onSurfaceVariant)
                                            }
                                            if (epProg >= 0f) {
                                                Text("${(epProg * 100f).toInt()}%", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold, color = ACCENT_GREEN)
                                            } else if (ready) {
                                                val epPlaying = VoiceManager.isSpeaking(ep.sampleText)
                                                Surface(
                                                    onClick = { VoiceManager.speak(ctx, ep.sampleText, ep.langCode, forceEngine = ep.id) },
                                                    shape = CircleShape,
                                                    color = ACCENT_GREEN.copy(alpha = 0.20f),
                                                    modifier = Modifier.size(30.dp),
                                                ) {
                                                    Box(contentAlignment = Alignment.Center) {
                                                        Icon(if (epPlaying) Icons.Filled.Stop else Icons.Filled.PlayArrow, null, tint = ACCENT_GREEN, modifier = Modifier.size(15.dp))
                                                    }
                                                }
                                                Icon(
                                                    Icons.Filled.DeleteOutline,
                                                    "delete_ep",
                                                    tint = scheme.onSurfaceVariant,
                                                    modifier = Modifier.size(20.dp).clickable {
                                                        VoiceManager.deleteExtraPack(ctx, ep.id)
                                                        Toast.makeText(ctx, "Removed ${ep.title}", Toast.LENGTH_SHORT).show()
                                                    },
                                                )
                                            } else {
                                                Button(
                                                    onClick = {
                                                        VoiceManager.downloadExtraPack(ctx, ep) { _, msg ->
                                                            Toast.makeText(ctx, msg, Toast.LENGTH_SHORT).show()
                                                        }
                                                    },
                                                    shape = CircleShape,
                                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                                    modifier = Modifier.height(30.dp),
                                                ) {
                                                    Text("${ep.sizeMb} MB", style = MaterialTheme.typography.labelSmall)
                                                }
                                            }
                                        }
                                        if (epProg >= 0f) {
                                            LinearProgressIndicator(
                                                progress = { epProg.coerceIn(0.02f, 1f) },
                                                color = ACCENT_GREEN,
                                                trackColor = scheme.onSurface.copy(alpha = 0.12f),
                                                modifier = Modifier.fillMaxWidth().height(4.dp).clip(CircleShape),
                                            )
                                        }
                                    }
                                }
                            }
                        }
                        Spacer(Modifier.height(8.dp))
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Text("Voice speed", style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f))
                            Text("%.1fx".format(speed), style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold, color = ACCENT_GREEN)
                        }
                        Slider(
                            value = speed,
                            onValueChange = { AppPrefs.setVoiceSpeed(it) },
                            valueRange = 0.6f..1.6f,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Text(
                            "Priority: Kokoro FP32 (8 studio langs) → Supertonic 3 (31 global langs) → BN/regional add-ons → Google fallback (TA/TE/TH/MR). Repeat taps play in 0ms.",
                            style = MaterialTheme.typography.labelSmall,
                            color = scheme.onSurfaceVariant,
                        )
                        if (legacyMb > 0) {
                            Spacer(Modifier.height(6.dp))
                            OutlinedButton(
                                onClick = {
                                    val freed = VoiceManager.cleanLegacyPacks(ctx)
                                    Toast.makeText(ctx, "Freed $freed MB of old voice packs", Toast.LENGTH_SHORT).show()
                                },
                                shape = CircleShape,
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Text("Clean old voice packs ($legacyMb MB)")
                            }
                        }
                        if (VoiceManager.downloadError.value.isNotBlank()) {
                            Spacer(Modifier.height(4.dp))
                            Text(VoiceManager.downloadError.value, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.labelSmall)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SettingsCard(title: String, content: @Composable () -> Unit) {
    Surface(
        shape = RoundedCornerShape(26.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.onSurface.copy(alpha = 0.06f)),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(Lang.t(title), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
            Spacer(Modifier.height(4.dp))
            content()
        }
    }
}

@Composable
private fun ToggleRow(title: String, desc: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(end = 10.dp)) {
            Text(title, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
            Text(desc, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(checked = checked, onCheckedChange = onChange)
    }
}

// ── DIALOGS ──────────────────────────────────────────────────────────────────

@Composable
fun QuickTranslateDialog(onDismiss: () -> Unit) {
    val scope = rememberCoroutineScope()
    var input by remember { mutableStateOf("") }
    var output by remember { mutableStateOf("") }
    var latency by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }

    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(
            shape = RoundedCornerShape(28.dp),
            color = MaterialTheme.colorScheme.surfaceContainer,
            modifier = Modifier.fillMaxWidth().widthIn(max = 420.dp).padding(horizontal = 18.dp),
        ) {
            Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(Lang.t("Quick Translate"), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                    TextButton(onClick = { AppPrefs.swapLanguages() }) {
                        Text("${TranslateEngine.labelFor(AppPrefs.myLang.value)} ⇄ ${TranslateEngine.labelFor(AppPrefs.partnerLang.value)}")
                    }
                }
                OutlinedTextField(
                    value = input,
                    onValueChange = { input = it },
                    placeholder = { Text("Type any sentence…") },
                    minLines = 2,
                    shape = RoundedCornerShape(18.dp),
                    modifier = Modifier.fillMaxWidth(),
                )
                Button(
                    enabled = !busy && input.isNotBlank(),
                    shape = CircleShape,
                    modifier = Modifier.fillMaxWidth().height(48.dp),
                    onClick = {
                        busy = true
                        val t0 = System.currentTimeMillis()
                        scope.launch {
                            val res = TranslateEngine.translate(input, if (AppPrefs.autoDetectSource.value) "auto" else AppPrefs.myLang.value, AppPrefs.partnerLang.value)
                            latency = "${System.currentTimeMillis() - t0}ms"
                            output = res ?: "Could not translate — download language model first in Models tab."
                            busy = false
                        }
                    },
                ) {
                    if (busy) AyXlateLoadingIndicator(size = 20.dp, color = MaterialTheme.colorScheme.onPrimary)
                    else Text(Lang.t("Translate"), fontWeight = FontWeight.Bold)
                }
                if (output.isNotBlank()) {
                    Surface(shape = RoundedCornerShape(18.dp), color = MaterialTheme.colorScheme.surfaceContainerHigh, modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(output, style = MaterialTheme.typography.bodyLarge)
                            Text("Translated on-device in $latency", style = MaterialTheme.typography.labelSmall, color = ACCENT_GREEN)
                        }
                    }
                }
                TextButton(onClick = onDismiss, modifier = Modifier.align(Alignment.End)) { Text(Lang.t("Done")) }
            }
        }
    }
}

@Composable
fun AdUnlockDialog(onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val steps = AppPrefs.stepDurations.toList().ifEmpty { listOf(30, 20, 30) }
    val stepsLabel = steps.joinToString(" → ") { "${it}s" }
    val totalSec = steps.sum()
    val rewardLabel = AppPrefs.formatDuration(AppPrefs.unlockMinutes.intValue)
    val pendingSid = AppPrefs.pendingSessionId.value
    var busy by remember { mutableStateOf(false) }
    var statusText by remember { mutableStateOf("") }
    var nowMs by remember { mutableStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) {
        while (true) {
            nowMs = System.currentTimeMillis()
            delay(1000L)
        }
    }
    val activeNow = !AppPrefs.adEnabled.value || (!AppPrefs.backendForceLock.value && nowMs < AppPrefs.unlockedUntilMs.longValue)
    val liveClock = AppPrefs.formatLiveCountdown(nowMs)

    LaunchedEffect(AppPrefs.unlockedUntilMs.longValue) {
        if (AppPrefs.isTranslationUnlocked() && pendingSid.isNotBlank()) {
            onDismiss()
        }
    }

    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(
            shape = RoundedCornerShape(30.dp),
            color = MaterialTheme.colorScheme.surfaceContainer,
            modifier = Modifier.fillMaxWidth().widthIn(max = 420.dp).padding(horizontal = 18.dp),
        ) {
            Column(Modifier.padding(22.dp), verticalArrangement = Arrangement.spacedBy(12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                AyXlateHeroMorphEmblem(badgeSizeDp = 72, color = ACCENT_GREEN.copy(alpha = 0.22f), fast = busy) {
                    Icon(Icons.Filled.LockOpen, null, tint = ACCENT_GREEN, modifier = Modifier.size(30.dp))
                }
                Text(Lang.t("Ad Unlock"), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                if (activeNow && AppPrefs.adEnabled.value) {
                    Surface(shape = CircleShape, color = ACCENT_GREEN.copy(alpha = 0.16f)) {
                        Text(
                            "Live timer: $liveClock left",
                            color = ACCENT_GREEN,
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp),
                        )
                    }
                }
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text("${steps.size}-Step Browser Verification ($totalSec s)", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
                        Text("Steps: $stepsLabel  ·  Reward: +$rewardLabel", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text("New install free trial: ${AppPrefs.formatDuration(AppPrefs.freeTrialMinutes.intValue)} (backend-managed)", style = MaterialTheme.typography.labelSmall, color = ACCENT_GREEN)
                    }
                }
                Text(
                    statusText.ifBlank {
                        if (pendingSid.isNotBlank()) "Complete all ${steps.size} steps in your browser. Timer adds automatically when verified (with notification)."
                        else "Opens securely in your browser. Once all ${steps.size} steps finish, backend verifies & unlocks +$rewardLabel automatically."
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = if (statusText.startsWith("Unlocked")) ACCENT_GREEN else MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Button(
                    enabled = !busy,
                    shape = CircleShape,
                    colors = ButtonDefaults.buttonColors(containerColor = ACCENT_GREEN, contentColor = Color(0xFF0A0D10)),
                    modifier = Modifier.fillMaxWidth().height(50.dp),
                    onClick = {
                        scope.launch {
                            busy = true
                            if (pendingSid.isBlank()) {
                                val start = BackendClient.startUnlockSession(ctx)
                                if (start.ok) {
                                    statusText = "Browser opened — finish all ${start.stepDurations.size} steps and return here."
                                    runCatching {
                                        ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(start.launchUrl)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                                    }.onFailure {
                                        statusText = "Could not open browser"
                                    }
                                } else {
                                    statusText = start.error
                                }
                            } else {
                                val res = BackendClient.verifyUnlockSession(ctx, pendingSid)
                                statusText = res.message
                                if (res.verified) {
                                    Toast.makeText(ctx, res.message, Toast.LENGTH_LONG).show()
                                    busy = false
                                    onDismiss()
                                    return@launch
                                }
                            }
                            busy = false
                        }
                    },
                ) {
                    if (busy) AyXlateLoadingIndicator(size = 20.dp, color = Color(0xFF0A0D10))
                    else Text(
                        if (pendingSid.isBlank()) "Start ${steps.size}-Step Unlock" else "Verify & Unlock (+$rewardLabel)",
                        fontWeight = FontWeight.Bold,
                    )
                }
                if (pendingSid.isNotBlank()) {
                    TextButton(onClick = { AppPrefs.setPendingSession(""); statusText = "" }) {
                        Text("Restart session")
                    }
                }
                TextButton(onClick = onDismiss) { Text("Close") }
            }
        }
    }
}

@Composable
fun LanguagePickerDialog(onDismiss: () -> Unit) {
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(
            shape = RoundedCornerShape(28.dp),
            color = MaterialTheme.colorScheme.surfaceContainer,
            modifier = Modifier.fillMaxWidth().widthIn(max = 400.dp).heightIn(max = 520.dp).padding(horizontal = 20.dp),
        ) {
            Column(Modifier.padding(18.dp)) {
                Text(Lang.t("App Language"), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(10.dp))
                LazyColumn(verticalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.weight(1f, fill = false)) {
                    items(Lang.languages, key = { it.first }) { (code, name) ->
                        val sel = Lang.code.value == code
                        Row(
                            Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp))
                                .background(if (sel) MaterialTheme.colorScheme.primary.copy(alpha = 0.16f) else Color.Transparent)
                                .clickable { AppPrefs.setUiLang(code); onDismiss() }
                                .padding(horizontal = 14.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(name, style = MaterialTheme.typography.bodyLarge, fontWeight = if (sel) FontWeight.Bold else FontWeight.Normal, modifier = Modifier.weight(1f))
                            if (sel) Icon(Icons.Filled.Check, null, tint = MaterialTheme.colorScheme.primary)
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun WhatsNewDialog(release: RemoteRelease? = null, onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var checking by remember { mutableStateOf(false) }
    var expanded by remember { mutableStateOf(false) }
    val version = release?.versionName ?: BuildConfig.VERSION_NAME
    val hasNewer = release != null && release.versionCode > BuildConfig.VERSION_CODE
    val items = remember(release) {
        release?.highlights?.takeIf { it.isNotEmpty() } ?: listOf(
            ReleaseHighlight("0.1s offline translation", "59 downloadable ML Kit language models with warm client pool.", "speed"),
            ReleaseHighlight("Works on any selected app", "WhatsApp, WhatsApp Business, Telegram, Instagram & more.", "spark"),
            ReleaseHighlight("Floating glass pill & reply bar", "Translate incoming chats and paste replies straight back.", "theme"),
            ReleaseHighlight("18 app languages & Bento UI", "Exact Round-40 frame with morphing Expressive loading shapes.", "update"),
            ReleaseHighlight("Privacy-first Accessibility", "Zero message uploads, ignores passwords, selected apps only.", "security"),
        )
    }

    Dialog(onDismissRequest = { if (release?.forceUpdate != true || !hasNewer) onDismiss() }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(
            shape = RoundedCornerShape(30.dp),
            color = Color(0xFF141518),
            modifier = Modifier.fillMaxWidth().widthIn(max = 420.dp).padding(horizontal = 16.dp),
        ) {
            Column(Modifier.verticalScroll(rememberScrollState()).animateContentSize(spring(0.85f, 380f))) {
                Box(
                    Modifier.fillMaxWidth().padding(10.dp).height(160.dp).clip(RoundedCornerShape(24.dp)).background(Color(0xFFC5C7CC)),
                ) {
                    Surface(shape = CircleShape, color = if (hasNewer) ACCENT_GREEN else Color(0xFF191B1F), modifier = Modifier.align(Alignment.TopStart).padding(12.dp)) {
                        Text(if (hasNewer) "New build" else "Stable", color = Color.White, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp))
                    }
                    Box(Modifier.align(Alignment.Center)) {
                        AyXlateHeroMorphEmblem(badgeSizeDp = 96, color = Color(0xFF000000), fast = checking) {
                            Image(
                                painter = painterResource(R.drawable.ic_brand_logo),
                                contentDescription = "Screen Translate",
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.size(80.dp).clip(CircleShape),
                            )
                        }
                    }
                }
                Column(Modifier.padding(horizontal = 22.dp, vertical = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(if (hasNewer) "Update available" else "You're up to date", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold, color = Color.White)
                    Text("Screen Translate v$version · by iMAYX", style = MaterialTheme.typography.bodyMedium, color = Color.White.copy(alpha = 0.68f))
                    val vis = if (expanded) items else items.take(3)
                    vis.forEachIndexed { i, h ->
                        val shape = when (i % 3) { 0 -> BadgeShape.COOKIE_9; 1 -> BadgeShape.CLOVER_4; else -> BadgeShape.PENTAGON }
                        val icon = when (h.icon) {
                            "speed" -> Icons.Filled.Speed
                            "security" -> Icons.Filled.Security
                            "theme" -> Icons.Filled.Palette
                            "update" -> Icons.Filled.SystemUpdate
                            else -> Icons.Filled.AutoAwesome
                        }
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            Box(Modifier.size(42.dp).clip(ayxBadgeShape(shape)).background(Color(0xFF3E4148)), contentAlignment = Alignment.Center) {
                                Icon(icon, null, tint = Color.White, modifier = Modifier.size(20.dp))
                            }
                            Column(Modifier.weight(1f)) {
                                Text(h.title, color = Color.White, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                                if (expanded && h.desc.isNotBlank()) Text(h.desc, color = Color.White.copy(alpha = 0.65f), style = MaterialTheme.typography.bodySmall)
                            }
                        }
                    }
                    if (items.size > 3) {
                        Row(Modifier.clickable { expanded = !expanded }.padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text(if (expanded) "Show less" else "See all changes (${items.size})", color = Color.White, fontWeight = FontWeight.SemiBold)
                            Icon(if (expanded) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore, null, tint = Color.White)
                        }
                    }
                    Button(
                        onClick = {
                            if (hasNewer && release != null) {
                                runCatching { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(release.apkUrl))) }
                            } else onDismiss()
                        },
                        shape = CircleShape,
                        colors = ButtonDefaults.buttonColors(containerColor = Color.White, contentColor = Color(0xFF141518)),
                        modifier = Modifier.fillMaxWidth().height(52.dp),
                    ) {
                        Text(if (hasNewer) "Download update" else Lang.t("Done"), fontWeight = FontWeight.SemiBold)
                    }
                    TextButton(
                        onClick = {
                            scope.launch {
                                checking = true
                                val res = BackendClient.fetchRelease()
                                delay(260L)
                                checking = false
                                Toast.makeText(ctx, if (res != null && res.versionCode > BuildConfig.VERSION_CODE) "Update v${res.versionName} available" else "You're up to date", Toast.LENGTH_SHORT).show()
                            }
                        },
                        modifier = Modifier.align(Alignment.CenterHorizontally),
                    ) {
                        Text("Check again", color = Color.White.copy(alpha = 0.85f))
                    }
                }
            }
        }
    }
}
