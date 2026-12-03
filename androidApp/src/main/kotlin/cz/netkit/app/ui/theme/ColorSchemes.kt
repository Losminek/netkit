package cz.netkit.app.ui.theme

import android.content.Context
import android.os.Build
import androidx.annotation.ChecksSdkIntAtLeast
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.ui.graphics.Color
import cz.netkit.shared.settings.AppColorScheme
import cz.netkit.shared.settings.effective
import cz.netkit.shared.settings.pureBlackActive

/*
 * App colour schemes (zadání 55 §3, D33; docs/design.md §2.1). Each hand-made palette changes the
 * neutral layers (background, surfaces, text, border) and the accent. The semantic colours
 * (info, violet, ok, warn, err and their *Soft fills) and the terminal are the NetKit values in all
 * schemes, so signal quality, chart series and states read the same everywhere.
 *
 * Keep the literals in the `name = Color(0xAARRGGBB)` form and the `val <Scheme>(Dark|Light)NetKitColors`
 * names: `tools/check_contrast.py` parses every palette of this directory and checks WCAG AA for each
 * scheme, light, dark and the "Čistě černá" dark variant.
 */

/** Oceán: deep navy layers, cyan accent (hue ≈ 188°, kept apart from the blue `info` ≈ 213°). */
val OceanDarkNetKitColors = NetKitColors(
    background = Color(0xFF07111F), surface = Color(0xFF0D1B2C), surface2 = Color(0xFF132438), surface3 = Color(0xFF1B2E45),
    border = Color(0xFF284059), borderSoft = Color(0x0DFFFFFF), divider = Color(0x0DFFFFFF),
    text = Color(0xFFE6F0FA), muted = Color(0xFF93A9C0), dim = Color(0xFF5F7791),
    accent = Color(0xFF22D3EE), accentInk = Color(0xFF02232B), accentSoft = Color(0x1F22D3EE),
    info = Color(0xFF4C9DFF), infoSoft = Color(0x244C9DFF),
    violet = Color(0xFFB69CFF), violetSoft = Color(0x24B69CFF),
    ok = Color(0xFF3DDC97), okSoft = Color(0x243DDC97),
    warn = Color(0xFFF5B544), warnSoft = Color(0x26F5B544),
    err = Color(0xFFF2706B), errSoft = Color(0x26F2706B),
    navBackground = Color(0xFF0A1626),
    terminalBackground = Color(0xFF05090C), terminalText = Color(0xFFB8F5E9),
    isDark = true,
)

val OceanLightNetKitColors = NetKitColors(
    background = Color(0xFFEDF3F9), surface = Color(0xFFFFFFFF), surface2 = Color(0xFFF0F5FA), surface3 = Color(0xFFE0E9F2),
    border = Color(0xFFCFDCE8), borderSoft = Color(0x0F0A2A4A), divider = Color(0x0F0A2A4A),
    text = Color(0xFF0A1828), muted = Color(0xFF4A6178), dim = Color(0xFF788B9E),
    accent = Color(0xFF0E7490), accentInk = Color(0xFFFFFFFF), accentSoft = Color(0x1A0E7490),
    info = Color(0xFF1F6EBF), infoSoft = Color(0x1A1F6EBF),
    violet = Color(0xFF6E4FD0), violetSoft = Color(0x1A6E4FD0),
    ok = Color(0xFF117C57), okSoft = Color(0x1A117C57),
    warn = Color(0xFF975F00), warnSoft = Color(0x1A975F00),
    err = Color(0xFFC04039), errSoft = Color(0x1AC04039),
    navBackground = Color(0xFFFFFFFF),
    terminalBackground = Color(0xFF05090C), terminalText = Color(0xFFB8F5E9),
    isDark = false,
)

/** Orchidej: plum-tinted layers, orchid accent (hue ≈ 318°, kept apart from `err` ≈ 2° and `violet` ≈ 255°). */
val OrchidDarkNetKitColors = NetKitColors(
    background = Color(0xFF120D14), surface = Color(0xFF1C1520), surface2 = Color(0xFF241B29), surface3 = Color(0xFF2E2334),
    border = Color(0xFF3D3045), borderSoft = Color(0x0DFFFFFF), divider = Color(0x0DFFFFFF),
    text = Color(0xFFF3EAF5), muted = Color(0xFFB09CB6), dim = Color(0xFF7A6880),
    accent = Color(0xFFF27FD3), accentInk = Color(0xFF2A0620), accentSoft = Color(0x1FF27FD3),
    info = Color(0xFF4C9DFF), infoSoft = Color(0x244C9DFF),
    violet = Color(0xFFB69CFF), violetSoft = Color(0x24B69CFF),
    ok = Color(0xFF3DDC97), okSoft = Color(0x243DDC97),
    warn = Color(0xFFF5B544), warnSoft = Color(0x26F5B544),
    err = Color(0xFFF2706B), errSoft = Color(0x26F2706B),
    navBackground = Color(0xFF171119),
    terminalBackground = Color(0xFF05090C), terminalText = Color(0xFFB8F5E9),
    isDark = true,
)

val OrchidLightNetKitColors = NetKitColors(
    background = Color(0xFFF6F0F5), surface = Color(0xFFFFFFFF), surface2 = Color(0xFFF7F2F6), surface3 = Color(0xFFECE2EA),
    border = Color(0xFFDDCFDA), borderSoft = Color(0x0F3A1033), divider = Color(0x0F3A1033),
    text = Color(0xFF1E1020), muted = Color(0xFF64506A), dim = Color(0xFF8E7B92),
    accent = Color(0xFFA12F7C), accentInk = Color(0xFFFFFFFF), accentSoft = Color(0x1AA12F7C),
    info = Color(0xFF1F6EBF), infoSoft = Color(0x1A1F6EBF),
    violet = Color(0xFF6E4FD0), violetSoft = Color(0x1A6E4FD0),
    ok = Color(0xFF117C57), okSoft = Color(0x1A117C57),
    warn = Color(0xFF975F00), warnSoft = Color(0x1A975F00),
    err = Color(0xFFC04039), errSoft = Color(0x1AC04039),
    navBackground = Color(0xFFFFFFFF),
    terminalBackground = Color(0xFF05090C), terminalText = Color(0xFFB8F5E9),
    isDark = false,
)

/** Grafit: neutral grey layers and an achromatic accent, so no hue competes with the semantic colours. */
val GraphiteDarkNetKitColors = NetKitColors(
    background = Color(0xFF0E0E10), surface = Color(0xFF18181B), surface2 = Color(0xFF1F1F23), surface3 = Color(0xFF27272B),
    border = Color(0xFF34343A), borderSoft = Color(0x0DFFFFFF), divider = Color(0x0DFFFFFF),
    text = Color(0xFFEDEDEF), muted = Color(0xFFA1A1AA), dim = Color(0xFF6B6B74),
    accent = Color(0xFFE4E4E7), accentInk = Color(0xFF18181B), accentSoft = Color(0x1FE4E4E7),
    info = Color(0xFF4C9DFF), infoSoft = Color(0x244C9DFF),
    violet = Color(0xFFB69CFF), violetSoft = Color(0x24B69CFF),
    ok = Color(0xFF3DDC97), okSoft = Color(0x243DDC97),
    warn = Color(0xFFF5B544), warnSoft = Color(0x26F5B544),
    err = Color(0xFFF2706B), errSoft = Color(0x26F2706B),
    navBackground = Color(0xFF131315),
    terminalBackground = Color(0xFF05090C), terminalText = Color(0xFFB8F5E9),
    isDark = true,
)

val GraphiteLightNetKitColors = NetKitColors(
    background = Color(0xFFF1F1F3), surface = Color(0xFFFFFFFF), surface2 = Color(0xFFF4F4F5), surface3 = Color(0xFFE4E4E7),
    border = Color(0xFFD4D4D8), borderSoft = Color(0x0F18181B), divider = Color(0x0F18181B),
    text = Color(0xFF18181B), muted = Color(0xFF52525B), dim = Color(0xFF82828C),
    accent = Color(0xFF27272A), accentInk = Color(0xFFFFFFFF), accentSoft = Color(0x1A27272A),
    info = Color(0xFF1F6EBF), infoSoft = Color(0x1A1F6EBF),
    violet = Color(0xFF6E4FD0), violetSoft = Color(0x1A6E4FD0),
    ok = Color(0xFF117C57), okSoft = Color(0x1A117C57),
    warn = Color(0xFF975F00), warnSoft = Color(0x1A975F00),
    err = Color(0xFFC04039), errSoft = Color(0x1AC04039),
    navBackground = Color(0xFFFFFFFF),
    terminalBackground = Color(0xFF05090C), terminalText = Color(0xFFB8F5E9),
    isDark = false,
)

/** Background of the "Čistě černá" dark variant (screen and navigation bar). */
val PureBlack = Color(0xFF000000)

/** Material You needs Android 12 (API 31); below it the scheme is shown but cannot be chosen. */
@ChecksSdkIntAtLeast(api = Build.VERSION_CODES.S)
fun dynamicColorSupported(): Boolean = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S

/** Fixed palette of [scheme]; `null` for [AppColorScheme.DYNAMIC], which comes from the wallpaper. */
fun staticNetKitColors(scheme: AppColorScheme, dark: Boolean): NetKitColors? = when (scheme) {
    AppColorScheme.NETKIT -> if (dark) DarkNetKitColors else LightNetKitColors
    AppColorScheme.OCEAN -> if (dark) OceanDarkNetKitColors else OceanLightNetKitColors
    AppColorScheme.ORCHID -> if (dark) OrchidDarkNetKitColors else OrchidLightNetKitColors
    AppColorScheme.GRAPHITE -> if (dark) GraphiteDarkNetKitColors else GraphiteLightNetKitColors
    AppColorScheme.DYNAMIC -> null
}

/**
 * "Čistě černá" (AMOLED): the screen background and the navigation bar become black; cards and
 * nested layers keep their tone, so the flat layering of design.md §1 stays visible. Light
 * palettes are returned unchanged.
 */
fun NetKitColors.pureBlack(): NetKitColors =
    if (isDark) copy(background = PureBlack, navBackground = PureBlack) else this

/**
 * NetKit tokens over a Material You [material] scheme: neutral layers, text, outlines and the
 * accent come from the wallpaper roles; the semantic colours and the terminal stay NetKit
 * (they are checked against NetKit cards, design.md §2.1). Cards use the brightest container in
 * the light theme (white, as in NetKit) and `surfaceContainer` in the dark one.
 */
fun dynamicNetKitColors(material: ColorScheme, dark: Boolean): NetKitColors {
    val base = if (dark) DarkNetKitColors else LightNetKitColors
    return if (dark) base.copy(
        background = material.surface, surface = material.surfaceContainer, surface2 = material.surfaceContainerHigh,
        surface3 = material.surfaceContainerHighest, border = material.outlineVariant,
        text = material.onSurface, muted = material.onSurfaceVariant, dim = material.outline,
        accent = material.primary, accentInk = material.onPrimary, accentSoft = material.primary.copy(alpha = base.accentSoft.alpha),
        navBackground = material.surfaceContainerLow,
    ) else base.copy(
        background = material.surfaceContainer, surface = material.surfaceContainerLowest, surface2 = material.surfaceContainerLow,
        surface3 = material.surfaceContainerHighest, border = material.outlineVariant,
        text = material.onSurface, muted = material.onSurfaceVariant, dim = material.outline,
        accent = material.primary, accentInk = material.onPrimary, accentSoft = material.primary.copy(alpha = base.accentSoft.alpha),
        navBackground = material.surfaceContainerLowest,
    )
}

/** Material You scheme of the device for [dark], or `null` where the platform has none. */
fun dynamicMaterialScheme(context: Context, dark: Boolean): ColorScheme? =
    if (dynamicColorSupported()) {
        if (dark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
    } else null

/**
 * Tokens for a stored [scheme], [dark] mode and "Čistě černá" [pureBlack] setting. [dynamic] is the
 * Material You scheme for [dark] (or `null` without it); a stored [AppColorScheme.DYNAMIC] without
 * one falls back to NetKit.
 */
fun netKitColors(scheme: AppColorScheme, dark: Boolean, pureBlack: Boolean = false, dynamic: ColorScheme? = null): NetKitColors {
    val effective = scheme.effective(dynamicSupported = dynamic != null)
    val colors = if (dynamic != null && effective == AppColorScheme.DYNAMIC) dynamicNetKitColors(dynamic, dark)
        else checkNotNull(staticNetKitColors(effective, dark))
    return if (pureBlackActive(pureBlack, dark)) colors.pureBlack() else colors
}
