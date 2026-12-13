package com.livebridge.hdr.ui.theme

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialExpressiveTheme
import androidx.compose.material3.MaterialShapes
import androidx.compose.material3.MotionScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.material3.toShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.platform.LocalContext

/** 低版本（Android 11 及以下）没有动态取色时的品牌主色。 */
private val BrandPrimary = Color(0xFF1B5E7A)

private val LightColors: ColorScheme = lightColorScheme(
    primary = BrandPrimary,
    onPrimary = Color.White,
    primaryContainer = Color(0xFFA9D6EA),
    onPrimaryContainer = Color(0xFF003544),
    secondary = Color(0xFF4F626B),
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFD2E6F0),
    onSecondaryContainer = Color(0xFF0B1E26),
    tertiary = Color(0xFF5F5B7D),
    onTertiary = Color.White,
    tertiaryContainer = Color(0xFFE5DFFF),
    onTertiaryContainer = Color(0xFF1B1735),
    background = Color(0xFFFBF8F3),
    onBackground = Color(0xFF1A1C1D),
    surface = Color(0xFFFBF8F3),
    onSurface = Color(0xFF1A1C1D),
    surfaceVariant = Color(0xFFDCE4E8),
    onSurfaceVariant = Color(0xFF40484C),
    outline = Color(0xFF70787C),
    error = Color(0xFFBA1A1A),
)

private val DarkColors: ColorScheme = darkColorScheme(
    primary = Color(0xFF8ECFF0),
    onPrimary = Color(0xFF003544),
    primaryContainer = Color(0xFF004D63),
    onPrimaryContainer = Color(0xFFC4E7F7),
    secondary = Color(0xFFB6CAD4),
    onSecondary = Color(0xFF21333B),
    secondaryContainer = Color(0xFF374952),
    onSecondaryContainer = Color(0xFFD2E6F0),
    tertiary = Color(0xFFC9C3EA),
    onTertiary = Color(0xFF302C4D),
    tertiaryContainer = Color(0xFF464265),
    onTertiaryContainer = Color(0xFFE5DFFF),
    background = Color(0xFF101415),
    onBackground = Color(0xFFE0E3E4),
    surface = Color(0xFF101415),
    onSurface = Color(0xFFE0E3E4),
    surfaceVariant = Color(0xFF40484C),
    onSurfaceVariant = Color(0xFFBFC8CC),
    outline = Color(0xFF899196),
    error = Color(0xFFFFB4AB),
)

/**
 * 应用主题：M3 Expressive + 弹性动效；Android 12+ 跟随系统动态取色，
 * 低版本用青蓝主色（seed #1B5E7A）。
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun LiveBridgeTheme(content: @Composable () -> Unit) {
    val dark = isSystemInDarkTheme()
    val context = LocalContext.current
    val scheme = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        if (dark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
    } else {
        if (dark) DarkColors else LightColors
    }
    MaterialExpressiveTheme(
        colorScheme = scheme,
        motionScheme = MotionScheme.expressive(),
        content = content,
    )
}

/** 界面上的视觉焦点：MaterialShapes 的异形圆角多边形。 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun expressiveBlobShape(): Shape = MaterialShapes.Cookie9Sided.toShape()
