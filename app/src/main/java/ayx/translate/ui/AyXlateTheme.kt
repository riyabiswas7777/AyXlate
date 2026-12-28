package ayx.translate.ui

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import ayx.translate.AppPrefs

data class AppPalette(
    val id: String,
    val name: String,
    val primaryDark: Color,
    val primaryLight: Color,
    val secondaryDark: Color,
    val bgDark: Color,
    val sheetDark: Color,
    val cardDark: Color,
)

val AYX_TRANSLATE_PALETTES = listOf(
    AppPalette("mono_oled", "Mono OLED", Color(0xFFFFFFFF), Color(0xFF141518), Color(0xFF25D366), Color(0xFF000000), Color(0xFF0B0C0F), Color(0xFF17191E)),
    AppPalette("emerald_pulse", "Emerald Pulse", Color(0xFF25D366), Color(0xFF0E7A3E), Color(0xFF7DD3FC), Color(0xFF000000), Color(0xFF070C09), Color(0xFF121C16)),
    AppPalette("midnight_gold", "Midnight Gold", Color(0xFFF5C542), Color(0xFF8C6200), Color(0xFF9FB3C8), Color(0xFF000000), Color(0xFF0B0A07), Color(0xFF1A160E)),
    AppPalette("crimson_noir", "Crimson Noir", Color(0xFFFF5A67), Color(0xFFA61C28), Color(0xFF9FA8DA), Color(0xFF000000), Color(0xFF0C0708), Color(0xFF1D1013)),
    AppPalette("cyber_mint", "Cyber Mint", Color(0xFF3EE6C8), Color(0xFF00796B), Color(0xFF82B1FF), Color(0xFF000000), Color(0xFF060C0B), Color(0xFF0E1B19)),
    AppPalette("nordic_slate", "Nordic Slate", Color(0xFF88C0D0), Color(0xFF3B607A), Color(0xFFB48EAD), Color(0xFF000000), Color(0xFF0B0F14), Color(0xFF161D25)),
    AppPalette("velvet_plum", "Velvet Plum", Color(0xFFE08BFF), Color(0xFF7B2D8E), Color(0xFFFF9BB4), Color(0xFF000000), Color(0xFF0E0810), Color(0xFF1E1222)),
    AppPalette("amber_ember", "Amber Ember", Color(0xFFFB923C), Color(0xFFB45309), Color(0xFFFDA4AF), Color(0xFF000000), Color(0xFF0E0A06), Color(0xFF20160D)),
    AppPalette("arctic_ice", "Arctic Ice", Color(0xFF7DD3FC), Color(0xFF0284C7), Color(0xFFA5B4FC), Color(0xFF000000), Color(0xFF060B10), Color(0xFF0F1922)),
    AppPalette("jade_moss", "Jade Moss", Color(0xFF81C784), Color(0xFF2E7D32), Color(0xFFBCAAA4), Color(0xFF000000), Color(0xFF070C08), Color(0xFF131D14)),
)

fun currentPalette(): AppPalette =
    AYX_TRANSLATE_PALETTES.firstOrNull { it.id == AppPrefs.paletteId.value } ?: AYX_TRANSLATE_PALETTES.first()

@Composable
fun AyXlateTheme(content: @Composable () -> Unit) {
    val dark = AppPrefs.darkMode.value
    val p = currentPalette()
    val scheme: ColorScheme = if (dark) {
        darkColorScheme(
            primary = p.primaryDark,
            onPrimary = if (p.id == "mono_oled") Color(0xFF0B0C0F) else Color(0xFF080A0D),
            secondary = p.secondaryDark,
            background = p.bgDark,
            surface = p.sheetDark,
            surfaceContainer = p.cardDark,
            surfaceContainerHigh = Color(0xFF20232B),
            onBackground = Color(0xFFF4F6FA),
            onSurface = Color(0xFFF4F6FA),
            onSurfaceVariant = Color(0xFFA5ABB8),
        )
    } else {
        lightColorScheme(
            primary = p.primaryLight,
            onPrimary = Color.White,
            secondary = Color(0xFF0E7A3E),
            background = Color(0xFF101216),
            surface = Color(0xFFF6F7FA),
            surfaceContainer = Color(0xFFECEFF4),
            surfaceContainerHigh = Color(0xFFE1E5EC),
            onBackground = Color.White,
            onSurface = Color(0xFF12151C),
            onSurfaceVariant = Color(0xFF5A6270),
        )
    }
    MaterialTheme(colorScheme = scheme, content = content)
}
