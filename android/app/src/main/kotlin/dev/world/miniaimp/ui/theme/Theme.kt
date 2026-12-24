package dev.world.miniaimp.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import dev.world.miniaimp.R

data class ElioThemePalette(
    val id: String,
    val name: String,
    val isLight: Boolean = false,
    val bgVoid: Color,
    val bgBase: Color,
    val bgSurface: Color,
    val bgCard: Color,
    val bgOverlay: Color,
    val bgElevated: Color,
    val bgInput: Color,
    val barBg: Color,
    val itemBg: Color,
    val itemHoverBg: Color,
    val itemActiveBg: Color,
    val borderDim: Color,
    val borderBase: Color,
    val borderBright: Color,
    val textBright: Color,
    val textPrimary: Color,
    val textSecondary: Color,
    val textMuted: Color,
    val textDisabled: Color,
    val textOnAccent: Color,
    val accent: Color,
)

object ElioThemes {
    val Obsidian = ElioThemePalette(
        id = "obsidian",
        name = "Obsidian",
        bgVoid = Color(0xFF000000),
        bgBase = Color(0xFF050505),
        bgSurface = Color(0xFF0A0A0A),
        bgCard = Color(0xFF0E0E0E),
        bgOverlay = Color(0xFF101010),
        bgElevated = Color(0xFF161616),
        bgInput = Color(0xFF080808),
        barBg = Color(0xFF080808),
        itemBg = Color(0xFF121212),
        itemHoverBg = Color(0xFF1C1C1C),
        itemActiveBg = Color(0xFF282828),
        borderDim = Color(0xFF161616),
        borderBase = Color(0xFF222222),
        borderBright = Color(0xFF3A3A3A),
        textBright = Color(0xFFFFFFFF),
        textPrimary = Color(0xFFE4E4E4),
        textSecondary = Color(0xFF999999),
        textMuted = Color(0xFF555555),
        textDisabled = Color(0xFF333333),
        textOnAccent = Color(0xFF000000),
        accent = Color(0xFFFFFFFF),
    )

    val Midnight = ElioThemePalette(
        id = "midnight",
        name = "Midnight",
        bgVoid = Color(0xFF030712),
        bgBase = Color(0xFF070D19),
        bgSurface = Color(0xFF0B1221),
        bgCard = Color(0xFF0F172A),
        bgOverlay = Color(0xFF131D33),
        bgElevated = Color(0xFF162238),
        bgInput = Color(0xFF080F1D),
        barBg = Color(0xFF080E1B),
        itemBg = Color(0xFF131C2E),
        itemHoverBg = Color(0xFF1B2840),
        itemActiveBg = Color(0xFF233554),
        borderDim = Color(0xFF172236),
        borderBase = Color(0xFF23324D),
        borderBright = Color(0xFF3B527A),
        textBright = Color(0xFFF8FAFC),
        textPrimary = Color(0xFFE2E8F0),
        textSecondary = Color(0xFF94A3B8),
        textMuted = Color(0xFF566882),
        textDisabled = Color(0xFF334155),
        textOnAccent = Color(0xFF04101E),
        accent = Color(0xFF60A5FA),
    )

    val Crimson = ElioThemePalette(
        id = "crimson",
        name = "Crimson",
        bgVoid = Color(0xFF070304),
        bgBase = Color(0xFF0C0506),
        bgSurface = Color(0xFF11080A),
        bgCard = Color(0xFF160B0E),
        bgOverlay = Color(0xFF1B0E11),
        bgElevated = Color(0xFF211115),
        bgInput = Color(0xFF0E0608),
        barBg = Color(0xFF0D0607),
        itemBg = Color(0xFF190D10),
        itemHoverBg = Color(0xFF251418),
        itemActiveBg = Color(0xFF341B21),
        borderDim = Color(0xFF221115),
        borderBase = Color(0xFF331920),
        borderBright = Color(0xFF522833),
        textBright = Color(0xFFFFF5F5),
        textPrimary = Color(0xFFF0DADA),
        textSecondary = Color(0xFFB38B90),
        textMuted = Color(0xFF6E4E52),
        textDisabled = Color(0xFF3E292C),
        textOnAccent = Color(0xFF1A0406),
        accent = Color(0xFFEF4444),
    )

    val Emerald = ElioThemePalette(
        id = "emerald",
        name = "Emerald",
        bgVoid = Color(0xFF020704),
        bgBase = Color(0xFF050D08),
        bgSurface = Color(0xFF08120C),
        bgCard = Color(0xFF0C1810),
        bgOverlay = Color(0xFF101F15),
        bgElevated = Color(0xFF13261A),
        bgInput = Color(0xFF06100A),
        barBg = Color(0xFF060F09),
        itemBg = Color(0xFF0E1C13),
        itemHoverBg = Color(0xFF15291C),
        itemActiveBg = Color(0xFF1E3B28),
        borderDim = Color(0xFF122619),
        borderBase = Color(0xFF1C3826),
        borderBright = Color(0xFF2D593D),
        textBright = Color(0xFFF0FDF4),
        textPrimary = Color(0xFFD5F2DF),
        textSecondary = Color(0xFF84AD93),
        textMuted = Color(0xFF4B6E58),
        textDisabled = Color(0xFF283D30),
        textOnAccent = Color(0xFF031A0B),
        accent = Color(0xFF22C55E),
    )

    val Amber = ElioThemePalette(
        id = "amber",
        name = "Amber",
        bgVoid = Color(0xFF080602),
        bgBase = Color(0xFF0D0A04),
        bgSurface = Color(0xFF120E06),
        bgCard = Color(0xFF181208),
        bgOverlay = Color(0xFF1E170A),
        bgElevated = Color(0xFF241B0D),
        bgInput = Color(0xFF0F0B04),
        barBg = Color(0xFF0E0B05),
        itemBg = Color(0xFF1B150A),
        itemHoverBg = Color(0xFF261D0E),
        itemActiveBg = Color(0xFF362914),
        borderDim = Color(0xFF241B0D),
        borderBase = Color(0xFF362914),
        borderBright = Color(0xFF594321),
        textBright = Color(0xFFFFFBEB),
        textPrimary = Color(0xFFF3E4C2),
        textSecondary = Color(0xFFB59F75),
        textMuted = Color(0xFF705F41),
        textDisabled = Color(0xFF403523),
        textOnAccent = Color(0xFF1C1202),
        accent = Color(0xFFF59E0B),
    )

    val Violet = ElioThemePalette(
        id = "violet",
        name = "Violet",
        bgVoid = Color(0xFF06040A),
        bgBase = Color(0xFF0B0812),
        bgSurface = Color(0xFF100C1A),
        bgCard = Color(0xFF151022),
        bgOverlay = Color(0xFF1B142B),
        bgElevated = Color(0xFF211936),
        bgInput = Color(0xFF0D0916),
        barBg = Color(0xFF0C0914),
        itemBg = Color(0xFF181228),
        itemHoverBg = Color(0xFF231A38),
        itemActiveBg = Color(0xFF30244D),
        borderDim = Color(0xFF201833),
        borderBase = Color(0xFF2F234A),
        borderBright = Color(0xFF4C3978),
        textBright = Color(0xFFF8F5FF),
        textPrimary = Color(0xFFE5DCFA),
        textSecondary = Color(0xFFA092C2),
        textMuted = Color(0xFF5E5278),
        textDisabled = Color(0xFF362E47),
        textOnAccent = Color(0xFF130926),
        accent = Color(0xFFA78BFA),
    )

    val Paper = ElioThemePalette(
        id = "paper",
        name = "Paper",
        isLight = true,
        bgVoid = Color(0xFFFFFFFF),
        bgBase = Color(0xFFFAFAFA),
        bgSurface = Color(0xFFF4F4F5),
        bgCard = Color(0xFFFFFFFF),
        bgOverlay = Color(0xFFF0F0F2),
        bgElevated = Color(0xFFE4E4E7),
        bgInput = Color(0xFFFFFFFF),
        barBg = Color(0xFFECECEE),
        itemBg = Color(0xFFEBEBEE),
        itemHoverBg = Color(0xFFE0E0E5),
        itemActiveBg = Color(0xFFD4D4DB),
        borderDim = Color(0xFFE4E4E7),
        borderBase = Color(0xFFD4D4D8),
        borderBright = Color(0xFFA1A1AA),
        textBright = Color(0xFF09090B),
        textPrimary = Color(0xFF18181B),
        textSecondary = Color(0xFF52525B),
        textMuted = Color(0xFF71717A),
        textDisabled = Color(0xFFA1A1AA),
        textOnAccent = Color(0xFFFFFFFF),
        accent = Color(0xFF18181B),
    )

    val all: List<ElioThemePalette> = listOf(Obsidian, Midnight, Crimson, Emerald, Amber, Violet, Paper)

    fun byId(id: String): ElioThemePalette = all.firstOrNull { it.id == id } ?: Obsidian
}

/** Reactive palette delegate so all existing Obsidian.* call sites recompose on theme change. */
object Obsidian {
    var current by mutableStateOf(ElioThemes.Obsidian)

    val BgVoid: Color get() = current.bgVoid
    val BgBase: Color get() = current.bgBase
    val BgSurface: Color get() = current.bgSurface
    val BgCard: Color get() = current.bgCard
    val BgOverlay: Color get() = current.bgOverlay
    val BgElevated: Color get() = current.bgElevated
    val BgInput: Color get() = current.bgInput

    val BarBg: Color get() = current.barBg
    val ItemBg: Color get() = current.itemBg
    val ItemHoverBg: Color get() = current.itemHoverBg
    val ItemActiveBg: Color get() = current.itemActiveBg

    val BorderDim: Color get() = current.borderDim
    val BorderBase: Color get() = current.borderBase
    val BorderBright: Color get() = current.borderBright

    val TextBright: Color get() = current.textBright
    val TextPrimary: Color get() = current.textPrimary
    val TextSecondary: Color get() = current.textSecondary
    val TextMuted: Color get() = current.textMuted
    val TextDisabled: Color get() = current.textDisabled
    val TextOnAccent: Color get() = current.textOnAccent

    val Accent: Color get() = current.accent
}

val JetBrainsMono = FontFamily(
    Font(R.font.jetbrains_mono_regular, FontWeight.Normal),
    Font(R.font.jetbrains_mono_bold, FontWeight.Bold),
)

private val ObsidianTypography = Typography(
    titleLarge = TextStyle(fontFamily = JetBrainsMono, fontWeight = FontWeight.Bold, fontSize = 19.sp),
    titleMedium = TextStyle(fontFamily = JetBrainsMono, fontWeight = FontWeight.Bold, fontSize = 15.sp),
    titleSmall = TextStyle(fontFamily = JetBrainsMono, fontWeight = FontWeight.Bold, fontSize = 13.sp),
    bodyLarge = TextStyle(fontFamily = JetBrainsMono, fontWeight = FontWeight.Normal, fontSize = 14.sp),
    bodyMedium = TextStyle(fontFamily = JetBrainsMono, fontWeight = FontWeight.Normal, fontSize = 13.sp),
    bodySmall = TextStyle(fontFamily = JetBrainsMono, fontWeight = FontWeight.Normal, fontSize = 11.sp),
    labelMedium = TextStyle(fontFamily = JetBrainsMono, fontWeight = FontWeight.Bold, fontSize = 11.sp),
    labelSmall = TextStyle(fontFamily = JetBrainsMono, fontWeight = FontWeight.Normal, fontSize = 10.sp),
)

@Composable
fun MiniAIMPTheme(content: @Composable () -> Unit) {
    val p = Obsidian.current
    val scheme = if (p.isLight) {
        lightColorScheme(
            primary = p.accent,
            onPrimary = p.textOnAccent,
            secondary = p.textPrimary,
            onSecondary = p.bgVoid,
            background = p.bgSurface,
            onBackground = p.textPrimary,
            surface = p.bgCard,
            onSurface = p.textPrimary,
            surfaceVariant = p.bgElevated,
            onSurfaceVariant = p.textSecondary,
            outline = p.borderBase,
            outlineVariant = p.borderDim,
        )
    } else {
        darkColorScheme(
            primary = p.accent,
            onPrimary = p.textOnAccent,
            secondary = p.textPrimary,
            onSecondary = p.bgVoid,
            background = p.bgSurface,
            onBackground = p.textPrimary,
            surface = p.bgCard,
            onSurface = p.textPrimary,
            surfaceVariant = p.bgElevated,
            onSurfaceVariant = p.textSecondary,
            outline = p.borderBase,
            outlineVariant = p.borderDim,
        )
    }
    MaterialTheme(
        colorScheme = scheme,
        typography = ObsidianTypography,
        content = content,
    )
}
