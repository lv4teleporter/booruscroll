package app.danfeed.ui

import android.content.Context
import android.os.Build
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.danfeed.core.artistName
import app.danfeed.data.Danfeed

val LocalApp = staticCompositionLocalOf<Danfeed> { error("no app") }
val LocalNav = staticCompositionLocalOf<Nav> { error("no nav") }
val LocalLook = staticCompositionLocalOf { LOOKS[0] }
val Ease = CubicBezierEasing(.2f, .8f, .2f, 1f)

/** A theme. The in-between shades are mixed from the background and text colors. */
class Look(val id: String, val name: String, bg: Long, text: Long, accent: Long, artist: Long, character: Long, series: Long, val light: Boolean) {
    val bg = Color(bg); val text = Color(text); val accent = Color(accent)
    val artist = Color(artist); val character = Color(character); val series = Color(series)
    val like = Color(if (light) 0xFFE0245E else 0xFFF91880)
    private fun mix(n: Float) = this.text.let { t -> Color(this.bg.red + (t.red - this.bg.red) * n, this.bg.green + (t.green - this.bg.green) * n, this.bg.blue + (t.blue - this.bg.blue) * n) }
    val raise = mix(.08f); val line = mix(.15f); val lit = mix(.2f); val dim = mix(.7f)
    val glass = this.bg.copy(alpha = .95f)
    val dock = raise.copy(alpha = .97f)
    val hex = "#%06x".format(bg and 0xFFFFFF)
}
val LOOKS = listOf(
    Look("gray", "Dark gray", 0xFF1B1C1F, 0xFFE7E9EA, 0xFF1D9BF0, 0xFFFF8A8B, 0xFF4FCF62, 0xFFC797FF, false),
    Look("black", "Black", 0xFF000000, 0xFFE7E9EA, 0xFF1D9BF0, 0xFFFF8A8B, 0xFF4FCF62, 0xFFC797FF, false),
    Look("light", "Light", 0xFFFFFFFF, 0xFF0F1419, 0xFF0B7BC4, 0xFFC00004, 0xFF007D20, 0xFF9A009C, true),
    Look("darkflat", "Dark Flat", 0xFF1C1D1E, 0xFFDDDDDD, 0xFFAC9BB0, 0xFFA8C6D9, 0xFFB3C45E, 0xFF9390C9, false),
    Look("vimyan", "Vimyanized Dark", 0xFF090D0F, 0xFFF8F8F8, 0xFF53BDB1, 0xFFE0564C, 0xFF96C83B, 0xFFB88CD1, false),
    Look("mayhem", "Minimalistic Mayhem", 0xFF191919, 0xFFBBBBBB, 0xFF9D87AD, 0xFFCB6A69, 0xFF8BA446, 0xFF987D3E, false),
    Look("blackboard", "Blackboard", 0xFF0A0D1C, 0xFFF8F8F8, 0xFFFBDE2D, 0xFF8DA6CE, 0xFF9ACF08, 0xFFFF6400, false),
    Look("yukimura", "Yukimura", 0xFF171717, 0xFFE3C2B3, 0xFFE96A81, 0xFFE96A81, 0xFFB3C45E, 0xFFB98A7D, false),
    Look("odin", "Photons + Odin", 0xFF202020, 0xFFDDDDDD, 0xFF0099BC, 0xFF0099BC, 0xFF85C600, 0xFFFFA600, false),
    Look("solarized", "Solarized Dark", 0xFF073642, 0xFFB9C4C4, 0xFF35B5AB, 0xFFB9C4C4, 0xFF93A800, 0xFFBEC2C4, false),
    Look("monokai", "Monokai", 0xFF20211C, 0xFFF8F8F2, 0xFFE2DB74, 0xFF5AC0CC, 0xFFA2CC28, 0xFFAE81FF, false),
    Look("zenburned", "Zenburned", 0xFF3F3F3F, 0xFFDCDCCC, 0xFFEFDCBC, 0xFFC0BED1, 0xFF93B3A3, 0xFF8CD0D3, false),
    Look("cyber", "Cyber Blue", 0xFF393A47, 0xFFB4BDE0, 0xFFB0ACD1, 0xFFB0ACD1, 0xFF97B2C2, 0xFFA9B3D9, false),
    Look("muted", "Muted", 0xFFFFFFFF, 0xFF393735, 0xFFBC312A, 0xFF2C64A0, 0xFF5C7419, 0xFF111111, true),
    Look("photon", "Photon", 0xFFEEEEEE, 0xFF333333, 0xFF004A99, 0xFF004A99, 0xFF5A7019, 0xFF002244, true),
    Look("yotsuba", "Yotsuba Purple", 0xFFF8F3FE, 0xFF000000, 0xFF962594, 0xFF591177, 0xFF5A7019, 0xFF0F0C5D, true),
    Look("coldsnap", "Cold Snap", 0xFFFFFFFF, 0xFF232323, 0xFF476B8F, 0xFF476B8F, 0xFF4C7A2C, 0xFF6B6B6B, true),
    Look("prisma", "Prisma Magica", 0xFFFCFCFC, 0xFF4C4C4C, 0xFFCF2F6C, 0xFFCF2F6C, 0xFF7A5FAE, 0xFFA8515F, true),
    Look("dim", "Midnight", 0xFF15202B, 0xFFF7F9F9, 0xFF1D9BF0, 0xFFFF8A8B, 0xFF4FCF62, 0xFFC797FF, false),
    Look("nord", "Nord", 0xFF2E3440, 0xFFECEFF4, 0xFF88C0D0, 0xFFD9958F, 0xFFA3BE8C, 0xFFC3A0BD, false),
    Look("dracula", "Dracula", 0xFF282A36, 0xFFF8F8F2, 0xFFBD93F9, 0xFFFF79C6, 0xFF50FA7B, 0xFF8BE9FD, false),
    Look("gruvbox", "Gruvbox", 0xFF282828, 0xFFEBDBB2, 0xFFFE8019, 0xFFFB6A57, 0xFFB8BB26, 0xFFD3869B, false),
    Look("onedark", "One Dark", 0xFF282C34, 0xFFD0D4DC, 0xFF61AFEF, 0xFFE77C85, 0xFF98C379, 0xFFCB85DF, false),
    Look("tokyo", "Tokyo Night", 0xFF1A1B26, 0xFFC0CAF5, 0xFF7AA2F7, 0xFFF7768E, 0xFF9ECE6A, 0xFFBB9AF7, false),
    Look("mocha", "Catppuccin Mocha", 0xFF1E1E2E, 0xFFCDD6F4, 0xFF89B4FA, 0xFFF38BA8, 0xFFA6E3A1, 0xFFCBA6F7, false),
    Look("rosepine", "Rosé Pine", 0xFF191724, 0xFFE0DEF4, 0xFFEBBCBA, 0xFFEB6F92, 0xFF9CCFD8, 0xFFC4A7E7, false),
    Look("everforest", "Everforest", 0xFF2D353B, 0xFFD3C6AA, 0xFF7FBBB3, 0xFFE98B8C, 0xFFA7C080, 0xFFD699B6, false),
    Look("plum", "Plum", 0xFF1E1626, 0xFFEBE3F2, 0xFFE08BD0, 0xFFFF9BB0, 0xFF8FD6A0, 0xFFB9A2FF, false),
    Look("gruvlight", "Gruvbox Light", 0xFFFBF1C7, 0xFF3C3836, 0xFFAF3A03, 0xFF9D0006, 0xFF6B660C, 0xFF8F3F71, true),
    Look("sollight", "Solarized Light", 0xFFFDF6E3, 0xFF37505A, 0xFF1B72B0, 0xFFC42B28, 0xFF637200, 0xFF6C71C4, true),
    Look("latte", "Catppuccin Latte", 0xFFEFF1F5, 0xFF4C4F69, 0xFF1E66F5, 0xFFD20F39, 0xFF2B7A1C, 0xFF8839EF, true),
    Look("dawn", "Rosé Pine Dawn", 0xFFFAF4ED, 0xFF4A4568, 0xFF7D6496, 0xFFA8506A, 0xFF286983, 0xFF6E5A8A, true),
    Look("mint", "Mint", 0xFFF2F8F4, 0xFF1F2D26, 0xFF1B7A55, 0xFFB23A48, 0xFF2F7030, 0xFF6A4C93, true),
)
/** The colors Android takes from the wallpaper, where it does that (12 and later). */
fun phoneLooks(context: Context): List<Look> {
    if (Build.VERSION.SDK_INT < 31) return emptyList()
    fun c(id: Int) = context.getColor(id).toLong() and 0xFFFFFFFF
    return listOf(
        Look("phone", "Your wallpaper", c(android.R.color.system_neutral1_900), c(android.R.color.system_neutral1_50), c(android.R.color.system_accent1_200), c(android.R.color.system_accent1_200), c(android.R.color.system_accent3_200), c(android.R.color.system_accent2_200), false),
        Look("phonelight", "Your wallpaper", c(android.R.color.system_neutral1_10), c(android.R.color.system_neutral1_900), c(android.R.color.system_accent1_600), c(android.R.color.system_accent1_600), c(android.R.color.system_accent3_600), c(android.R.color.system_accent2_600), true),
    )
}
fun lookFor(context: Context, id: String?) = LOOKS.firstOrNull { it.id == id } ?: phoneLooks(context).firstOrNull { it.id == id } ?: LOOKS[0]

@Composable fun DanfeedTheme(look: Look, content: @Composable () -> Unit) {
    val scheme = (if (look.light) lightColorScheme() else darkColorScheme()).copy(
        primary = look.accent, onPrimary = if (look.accent.luminous()) Color.Black else Color.White, background = look.bg, onBackground = look.text, surface = look.bg, onSurface = look.text,
        surfaceVariant = look.raise, onSurfaceVariant = look.dim, outline = look.line, surfaceContainerLow = look.raise, surfaceContainerHigh = look.raise, surfaceContainerHighest = look.lit)
    MaterialTheme(colorScheme = scheme) {
        CompositionLocalProvider(LocalLook provides look, androidx.compose.material3.LocalContentColor provides look.text,
            androidx.compose.material3.LocalTextStyle provides TextStyle(fontSize = 15.sp, lineHeight = 20.sp), content = content)
    }
}
private fun Color.luminous() = red * .3f + green * .59f + blue * .11f > .62f

private fun icon(path: String, filled: Boolean = false, width: Float = 1.8f) = ImageVector.Builder(defaultWidth = 24.dp, defaultHeight = 24.dp, viewportWidth = 24f, viewportHeight = 24f)
    .addPath(addPathNodes(path), fill = if (filled) SolidColor(Color.Black) else null, stroke = SolidColor(Color.Black), strokeLineWidth = width, strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round).build()
object Icons {
    private const val HEART = "M12 20.500C6 16 3 12.700 3 9a4.700 4.700 0 0 1 9-2.100A4.700 4.700 0 0 1 21 9c0 3.700-3 7-9 11.500Z"
    private const val MARK = "M7 4h10a1 1 0 0 1 1 1v15l-6-4.200L6 20V5a1 1 0 0 1 1-1Z"
    private const val HOME = "M4 10.500L12 4l8 6.500V19a1 1 0 0 1-1 1h-4.500v-5.500h-5V20H5a1 1 0 0 1-1-1Z"
    private const val SEARCH = "M10.500 4a6.500 6.500 0 1 1 0 13 6.500 6.500 0 0 1 0-13ZM15.500 15.500L20 20"
    val Heart = icon(HEART); val HeartFilled = icon(HEART, true)
    val Mark = icon(MARK); val MarkFilled = icon(MARK, true)
    val Home = icon(HOME); val HomeFilled = icon(HOME, true)
    val Search = icon(SEARCH); val SearchBold = icon(SEARCH, width = 2.7f)
    val Hide = icon("M4 4l16 16M9.900 5.200A9.600 9.600 0 0 1 12 5c5 0 8.500 4 10 7a15 15 0 0 1-3 4M6.500 6.500C4.300 8 2.800 10.200 2 12c1.500 3 5 7 10 7 1.700 0 3.200-.4 4.500-1.100M9.900 9.900a3 3 0 0 0 4.200 4.200")
    val Open = icon("M14 4h6v6M20 4l-9 9M18 14v5a1 1 0 0 1-1 1H5a1 1 0 0 1-1-1V7a1 1 0 0 1 1-1h5")
    val Link = icon("M10 14a4 4 0 0 0 6 .4l3-3a4 4 0 0 0-5.700-5.700l-1.300 1.300M14 10a4 4 0 0 0-6-.4l-3 3a4 4 0 0 0 5.700 5.700l1.300-1.300")
    val Gear = icon("M4 7h10M18 7h2M4 17h2M10 17h10M16 4.500v5M8 14.500v5")
    val Close = icon("M5.500 5.500l13 13M18.500 5.500l-13 13")
    val Plus = icon("M12 5v14M5 12h14")
    val Clock = icon("M12 3.500a8.500 8.500 0 1 1 0 17 8.500 8.500 0 0 1 0-17ZM12 7.500V12l3 2")
    val Ban = icon("M12 3.500a8.500 8.500 0 1 1 0 17 8.500 8.500 0 0 1 0-17ZM6 6l12 12")
    val Back = icon("M20 12H4M11 5l-7 7 7 7", width = 2f)
    val Sound = icon("M4 9.500v5h3.500L12 18.500v-13L7.500 9.500ZM15.500 9a4 4 0 0 1 0 6M18 6.500a7.500 7.500 0 0 1 0 11")
    val Muted = icon("M4 9.500v5h3.500L12 18.500v-13L7.500 9.500ZM16 9.500l5 5M21 9.500l-5 5")
    val Forward = icon("M9 5l7 7-7 7", width = 2f)
    val Palette = icon("M12 3.500a8.500 8.500 0 0 0 0 17c1.300 0 2-.9 2-1.900 0-1.200-1-1.500-1-2.600 0-1 .8-1.700 1.900-1.700h2.100a3.500 3.500 0 0 0 3.500-3.500C20.500 6.600 16.700 3.500 12 3.500ZM7.500 12v.01M9.500 8v.01M14.500 8v.01")
    val Picture = icon("M5 4.500h14a1 1 0 0 1 1 1v13a1 1 0 0 1-1 1H5a1 1 0 0 1-1-1v-13a1 1 0 0 1 1-1ZM4.500 17l4.500-5 4 4.500 2.500-2.500 4 4M15 9v.01")
    val Person = icon("M12 4a4 4 0 1 1 0 8 4 4 0 0 1 0-8ZM4.500 20c.6-3.600 3.600-5.500 7.500-5.500s6.900 1.900 7.500 5.500")
    val Download = icon("M12 4v11M7 10.500l5 5 5-5M5 20h14")
    val Share = icon("M17.500 3a2.500 2.500 0 1 1 0 5 2.500 2.500 0 0 1 0-5ZM6.500 9.500a2.500 2.500 0 1 1 0 5 2.500 2.500 0 0 1 0-5ZM17.500 16a2.500 2.500 0 1 1 0 5 2.500 2.500 0 0 1 0-5ZM8.700 10.800l6.600-3.900M8.700 13.200l6.600 3.900")
    val Copy = icon("M9.500 8.500h9a1 1 0 0 1 1 1v10a1 1 0 0 1-1 1h-9a1 1 0 0 1-1-1v-10a1 1 0 0 1 1-1ZM5.500 15.500a1 1 0 0 1-1-1v-10a1 1 0 0 1 1-1h9a1 1 0 0 1 1 1")
    val More = icon("M12 3a9 9 0 1 1 0 18 9 9 0 0 1 0-18ZM12 8v.01M12 12v.01M12 16v.01")
    val File = icon("M7 3.500h6.500L19 9v10.500a1 1 0 0 1-1 1H7a1 1 0 0 1-1-1v-15a1 1 0 0 1 1-1ZM13.500 3.500V9H19")
    val Play = icon("M8 5.500v13l10.500-6.500Z", true)
}

/** Shrinks slightly while pressed. */
@Composable fun Modifier.press(source: MutableInteractionSource): Modifier {
    val pressed by source.collectIsPressedAsState()
    val scale by animateFloatAsState(if (pressed) .94f else 1f, label = "press")
    return graphicsLayer { scaleX = scale; scaleY = scale }
}

@Composable fun Pill(text: String, modifier: Modifier = Modifier, solid: Boolean = false, onClick: () -> Unit) {
    val look = LocalLook.current
    val source = remember { MutableInteractionSource() }
    Box(modifier.press(source).clip(CircleShape).background(if (solid) look.text else Color.Transparent)
        .border(BorderStroke(1.dp, if (solid) Color.Transparent else look.line), CircleShape)
        .clickable(source, androidx.compose.material3.ripple(), role = Role.Button, onClick = onClick).padding(PaddingValues(18.dp, 9.dp)), Alignment.Center) {
        Text(text, color = if (solid) look.bg else look.text, fontWeight = FontWeight.SemiBold, fontSize = 15.sp, maxLines = 1)
    }
}
@Composable fun IconButton(icon: ImageVector, label: String, modifier: Modifier = Modifier, tint: Color = LocalLook.current.dim, size: Dp = 44.dp, iconSize: Dp = 22.dp, circle: Boolean = true, onClick: () -> Unit) {
    val source = remember { MutableInteractionSource() }
    Box(modifier.size(size).press(source).clip(CircleShape).clickable(source, if (circle) androidx.compose.material3.ripple() else null, role = Role.Button, onClick = onClick), Alignment.Center) {
        Icon(icon, label, Modifier.size(iconSize), tint)
    }
}

/** The artist's initial until (or unless) their real profile picture turns up. */
@Composable fun Avatar(artist: String?, size: Dp, modifier: Modifier = Modifier) {
    val app = LocalApp.current
    var picture by remember(artist) { mutableStateOf(artist?.let { app.avatars.ready(it) }) }
    if (artist != null) LaunchedEffect(artist, app.settings.avatars) { picture = app.avatars.picture(artist) }
    val name = artist?.let(::artistName) ?: "?"
    val shade = remember(artist) { Color.hsv(((artist ?: "").hashCode().mod(360)).toFloat(), .5f, .55f) }
    Box(modifier.size(size).clip(CircleShape).background(shade), Alignment.Center) {
        val p = picture
        if (p != null) Image(p, null, Modifier.size(size), contentScale = ContentScale.Crop)
        else Text(name.take(1).uppercase(), color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = (size.value * .42f).sp, lineHeight = (size.value * .5f).sp)
    }
}

fun short(n: Int) = when { n >= 10000 -> "${Math.round(n / 1000f)}k"; n >= 1000 -> "%.1fk".format(n / 1000f); else -> "$n" }
fun ago(time: Long): String {
    val m = (System.currentTimeMillis() - time) / 60000.0
    return when {
        m < 60 -> "${Math.max(1, Math.round(m))}m"; m < 1440 -> "${Math.round(m / 60)}h"; m < 43200 -> "${Math.round(m / 1440)}d"
        else -> java.text.DateFormat.getDateInstance(java.text.DateFormat.MEDIUM).format(java.util.Date(time))
    }
}
