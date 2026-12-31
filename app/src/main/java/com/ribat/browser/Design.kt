// SPDX-License-Identifier: MPL-2.0
package com.ribat.browser

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import android.content.Context
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily

enum class ThemeMode(val label: Int) { DARK(R.string.dark), LIGHT(R.string.light), SYSTEM(R.string.system) }

class Appearance(context: Context) {
    private val prefs = context.getSharedPreferences("ribat.appearance", Context.MODE_PRIVATE)
    var theme by mutableStateOf(ThemeMode.entries.getOrNull(prefs.getInt("theme", 0)) ?: ThemeMode.DARK)
        private set
    var accent by mutableIntStateOf(prefs.getInt("accent", 0).coerceIn(0, 2))
        private set
    var top by mutableStateOf(prefs.getBoolean("top", false))
        private set
    var bold by mutableStateOf(prefs.getBoolean("bold", false))
        private set

    fun update(mode: ThemeMode = theme, color: Int = accent, above: Boolean = top, outlined: Boolean = bold) {
        theme = mode
        accent = color
        top = above
        bold = outlined
        prefs.edit().putInt("theme", mode.ordinal).putInt("accent", color)
            .putBoolean("top", above).putBoolean("bold", outlined).apply()
    }
}

val hues = listOf(Color(0xFF8098C4), Color(0xFF7FA58B), Color(0xFFC59950), Color(0xFFAE88AF), Color(0xFFC87F68))
fun hue(key: String) = hues[(key.hashCode() and Int.MAX_VALUE) % hues.size]
fun accents(dark: Boolean) = if (dark) listOf(Color(0xFFFF6B47), Color(0xFFFFAC60), Color(0xFF90B7FF))
    else listOf(Color(0xFFC4381A), Color(0xFF9B4608), Color(0xFF2756BB))

val Neo = staticCompositionLocalOf { false }
val Dark = staticCompositionLocalOf { true }
val ink @Composable get() = MaterialTheme.colorScheme.onSurface
val muted @Composable get() = MaterialTheme.colorScheme.onSurfaceVariant
val accent @Composable get() = MaterialTheme.colorScheme.primary
val paper @Composable get() = MaterialTheme.colorScheme.background
val card @Composable get() = MaterialTheme.colorScheme.surface
val control @Composable get() = MaterialTheme.colorScheme.surfaceVariant
val line @Composable get() = MaterialTheme.colorScheme.outline
val solidInk @Composable get() = MaterialTheme.colorScheme.onPrimary
val numberStyle = TextStyle(fontFeatureSettings = "tnum", fontWeight = FontWeight.SemiBold,
    fontSize = 14.sp, lineHeight = 20.sp)
val labelStyle = TextStyle(fontWeight = FontWeight.Medium, fontSize = 13.sp, lineHeight = 20.sp)
val titleStyle = TextStyle(fontWeight = FontWeight.Bold, fontSize = 21.sp, lineHeight = 30.sp)
@Composable fun tr(id: Int, vararg args: Any) = if (args.isEmpty()) stringResource(id) else stringResource(id, *args)
@Composable fun Profile.label() = when (title) {
    "Default" -> tr(R.string.default_profile)
    "Work" -> tr(R.string.work)
    "Personal" -> tr(R.string.personal)
    else -> title
}

@Composable
fun RibatTheme(dark: Boolean, color: Int, bold: Boolean, content: @Composable () -> Unit) {
    val base = if (dark) darkColorScheme() else lightColorScheme()
    val primary = accents(dark)[color]
    val text = if (dark) Color(0xFFF4F5F7) else Color(0xFF141517)
    val secondary = if (dark) Color(0xFFA0A6B2) else Color(0xFF555961)
    val surface = if (dark) Color(0xFF16181C) else Color.White
    val pill = if (dark) Color(0xFF22252B) else Color(0xFFECEAE4)
    val canvas = if (dark) Color(0xFF0D0E10) else Color(0xFFF7F6F2)
    val border = if (dark) Color(0xFF2C3038) else Color(0xFFD9D6CE)
    val onColor = if (dark) Color(0xFF141517) else Color.White
    val scheme = base.copy(primary = primary, onPrimary = onColor, secondary = primary, onSecondary = onColor,
        primaryContainer = primary.copy(alpha = .15f), onPrimaryContainer = text,
        secondaryContainer = pill, onSecondaryContainer = text, background = canvas, onBackground = text,
        surface = surface, onSurface = text, surfaceVariant = pill, onSurfaceVariant = secondary,
        surfaceContainer = surface, surfaceContainerLow = surface, surfaceContainerHigh = surface,
        surfaceContainerHighest = pill, outline = border, outlineVariant = border, surfaceTint = primary)
    CompositionLocalProvider(Neo provides bold, Dark provides dark) {
        MaterialTheme(colorScheme = scheme, typography = Typography(
            bodyLarge = TextStyle(fontSize = 16.sp, lineHeight = 25.sp),
            bodyMedium = TextStyle(fontSize = 14.sp, lineHeight = 22.sp),
            bodySmall = TextStyle(fontSize = 12.sp, lineHeight = 19.sp)
        ), content = content)
    }
}

enum class Glyph(val data: String, val mirror: Boolean = false) {
    Back("M20 12H4M11 5L4 12L11 19", true),
    Next("M4 12H20M13 5L20 12L13 19", true),
    Chevron("M9 6L15 12L9 18", true), Down("M6 9L12 15L18 9"),
    More("M5 12h.2 M12 12h.2 M19 12h.2"),
    Plus("M5 12H19M12 5V19"), Close("M6 6L18 18M6 18L18 6"),
    Search("M17 10A7 7 0 1 1 3 10A7 7 0 1 1 17 10M15 15L21 21"),
    Refresh("M20 10A8 8 0 1 0 20 15M20 4V10H14"),
    Shield("M12 2L20 5V11Q20 18 12 22Q4 18 4 11V5ZM8.5 11.5L11 14L15.8 9"),
    Pin("M6 3H18L16 6V11L19 14V15H5V14L8 11V6ZM12 16V22"),
    Tabs("M7 3H17Q21 3 21 7V17Q21 21 17 21H7Q3 21 3 17V7Q3 3 7 3Z"),
    Profile("M16 8A4 4 0 1 1 8 8A4 4 0 1 1 16 8M4 21Q4 15 12 15Q20 15 20 21"),
    Private("M2 10Q12 6 22 10L20 17Q17 21 12 15Q7 21 4 17ZM6 12L9 13M18 12L15 13"),
    History("M4 9A9 9 0 1 1 4 16M4 4V9H9M12 7V12L16 14"),
    Bookmark("M6 21V5Q6 3 8 3H16Q18 3 18 5V21L12 17Z"),
    Check("M4 12L10 18L20 6"), Share("M12 15V2M7 7L12 2L17 7M6 10H4V21H20V10H18"),
    Laptop("M4 17V5H20V17M2 19H22"),
    Settings("M3 7H8M12 7H21M3 17H13M17 17H21M12 7A2 2 0 1 1 8 7A2 2 0 1 1 12 7M17 17A2 2 0 1 1 13 17A2 2 0 1 1 17 17"),
    Focus("M9 3H5Q3 3 3 5V9M15 3H19Q21 3 21 5V9M3 15V19Q3 21 5 21H9M21 15V19Q21 21 19 21H15M16 12A4 4 0 1 1 8 12A4 4 0 1 1 16 12"),
    Lab("M2 12H7L10 4L14 20L17 12H22"),
    Lock("M5 10H19V21H5ZM8 10V7A4 4 0 0 1 16 7V10M12 14V17"),
    Globe("M21 12A9 9 0 1 1 3 12A9 9 0 1 1 21 12M3 12H21M12 3Q4 12 12 21Q20 12 12 3"),
    Folder("M3 5H10L13 8H21V20H3Z"),
    Error("M12 7V13M12 17V17.2M21 12A9 9 0 1 1 3 12A9 9 0 1 1 21 12"),
    Trash("M4 6H20M6 6L7 21H17L18 6M9 6V3H15V6M10 10V17M14 10V17"),
    Edit("M4 16L17 3L21 7L8 20L3 21ZM14 6L18 10"),
    Home("M3 11L12 3L21 11V21H15V14H9V21H3Z")
}

@Composable
fun IconMark(icon: Glyph, tint: Color = ink, size: Dp = 22.dp) {
    val path = remember(icon) { PathParser().parsePathString(icon.data).toPath() }
    val flip = icon.mirror && LocalLayoutDirection.current == LayoutDirection.Rtl
    Canvas(Modifier.size(size)) {
        val factor = this.size.width / 24
        scale(if (flip) -factor else factor, factor, pivot = androidx.compose.ui.geometry.Offset.Zero) {
            translate(if (flip) -24f else 0f, 0f) {
                drawPath(path, tint, style = Stroke(if (icon == Glyph.More) 3.4f else 1.85f,
                    cap = StrokeCap.Round, join = StrokeJoin.Round))
            }
        }
    }
}

@Composable
fun Brand(size: Dp = 34.dp) {
    val fill = accent
    val path = remember { PathParser().parsePathString(
        "M3 3H14A6.8 6.8 0 0 1 17 16L22 22H15L9 14V22H3V9H9V12H14A2 2 0 0 0 14 8H3Z"
    ).toPath() }
    Canvas(Modifier.size(size)) {
        scale(this.size.width / 24, pivot = androidx.compose.ui.geometry.Offset.Zero) { drawPath(path, fill) }
    }
}

@Composable
fun Modifier.tap(enabled: Boolean = true, label: String? = null, action: () -> Unit): Modifier {
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val factor by animateFloatAsState(if (pressed) .96f else 1f, tween(165), label = "press")
    return this.sizeIn(minWidth = 48.dp, minHeight = 48.dp)
        .clickable(source, null, enabled, role = Role.Button, onClick = action)
        .then(if (label == null) Modifier else Modifier.semantics { contentDescription = label })
        .graphicsLayer { scaleX = factor; scaleY = factor; alpha = if (enabled) 1f else .38f }
}

@Composable
fun Action(icon: Glyph, label: Int, tint: Color = ink, enabled: Boolean = true, onClick: () -> Unit) {
    Box(Modifier.size(48.dp).tap(enabled, tr(label), onClick), contentAlignment = Alignment.Center) {
        IconMark(icon, tint)
    }
}

@Composable
fun Modifier.frame(radius: Int = 18, fill: Color = card, stroke: Color = line, width: Dp = 1.dp): Modifier {
    val shape = RoundedCornerShape(radius.dp)
    return clip(shape).background(fill).border(if (Neo.current && stroke == line) 2.dp else width,
        if (Neo.current && stroke == line) ink else stroke, shape)
}

@Composable
fun Caption(text: String, color: Color = muted) {
    Text(text, style = labelStyle, color = color, maxLines = 1, overflow = TextOverflow.Ellipsis)
}

@Composable
fun StatusCaption(text: String, color: Color = muted) {
    Text(text, style = labelStyle, color = color)
}

@Composable
fun Dot(color: Color) = Box(Modifier.size(8.dp).background(color, CircleShape))

@Composable
fun Primary(text: String, modifier: Modifier = Modifier, enabled: Boolean = true,
            icon: Glyph? = null, action: () -> Unit) {
    Row(modifier.tap(enabled, action = action).heightIn(min = 52.dp)
        .background(accent, RoundedCornerShape(24.dp)).padding(horizontal = 16.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically) {
        if (icon != null) IconMark(icon, solidInk, 20.dp)
        Text(text, color = solidInk, fontWeight = FontWeight.Bold)
    }
}

@Composable
fun Entry(icon: Glyph, text: String, detail: String? = null, enabled: Boolean = true,
          end: (@Composable () -> Unit)? = null, action: () -> Unit) {
    Row(Modifier.fillMaxWidth().tap(enabled, action = action).padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        IconMark(icon)
        Column(Modifier.weight(1f)) {
            Text(text, color = ink, maxLines = 2, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.Medium)
            if (detail != null) Caption(detail)
        }
        if (end == null) IconMark(Glyph.Chevron, muted, 18.dp) else end()
    }
}
