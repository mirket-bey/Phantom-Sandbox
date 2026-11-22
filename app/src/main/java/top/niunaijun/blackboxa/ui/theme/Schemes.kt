package top.niunaijun.blackboxa.ui.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import kotlin.math.max
import kotlin.math.min

/**
 * Seed-based color scheme generation (ported from the user's reference app).
 *
 * One seed color drives everything: each role is a linear interpolation of
 * the seed toward black/white (dark) or toward near-neutral bases (light).
 * The dark neutrals are deliberately almost black (#0E0E11/#16161A) so dark
 * mode never glows, and [contrastScheme] then nudges surfaces and inks until
 * every pair clears a minimum contrast ratio — cards separate from the
 * background without getting bright.
 *
 * Unlike the old hand-tuned catalog, a palette here is just its seed color;
 * both variants are computed.
 */
fun seedColorScheme(seed: Color, dark: Boolean): ColorScheme =
        if (dark) {
                darkColorScheme(
                        primary = lerp(seed, Color.White, 0.45f),
                        onPrimary = lerp(seed, Color.Black, 0.7f),
                        primaryContainer = lerp(seed, Color.Black, 0.45f),
                        onPrimaryContainer = lerp(seed, Color.White, 0.85f),
                        secondary = lerp(seed, Color.White, 0.6f),
                        background = lerp(Color(0xFF0E0E11), seed, 0.04f),
                        onBackground = Color(0xFFE6E6EA),
                        surface = lerp(Color(0xFF16161A), seed, 0.05f),
                        onSurface = Color(0xFFE6E6EA),
                        surfaceVariant = lerp(Color(0xFF222228), seed, 0.12f),
                        onSurfaceVariant = Color(0xFFC8C8D0),
                        outline = Color(0xFF8E8E98),
                        outlineVariant = lerp(Color(0xFF3A3A42), seed, 0.15f),
                )
        } else {
                lightColorScheme(
                        primary = seed,
                        onPrimary = Color.White,
                        primaryContainer = lerp(seed, Color.White, 0.84f),
                        onPrimaryContainer = lerp(seed, Color.Black, 0.6f),
                        secondary = lerp(seed, Color.Black, 0.2f),
                        background = lerp(Color(0xFFFBFBFD), seed, 0.03f),
                        onBackground = Color(0xFF1B1B1F),
                        surface = Color.White,
                        onSurface = Color(0xFF1B1B1F),
                        surfaceVariant = lerp(Color(0xFFF1F1F6), seed, 0.08f),
                        onSurfaceVariant = Color(0xFF47464F),
                        outline = Color(0xFF79767F),
                        outlineVariant = lerp(Color(0xFFD9D8E0), seed, 0.15f),
                )
        }

private fun contrastRatio(a: Color, b: Color): Float {
    val l1 = a.luminance()
    val l2 = b.luminance()
    return (max(l1, l2) + 0.05f) / (min(l1, l2) + 0.05f)
}

/**
 * Nudge [color] toward [toward] (and, as a fallback, its opposite) in 10
 * steps until it clears [minRatio] against [background].
 */
private fun ensureContrast(
        color: Color,
        background: Color,
        minRatio: Float,
        toward: Color,
): Color {
    if (contrastRatio(color, background) >= minRatio) return color
    val opposite = if (toward == Color.White) Color.Black else Color.White
    for (direction in listOf(toward, opposite)) {
        for (step in 1..10) {
            val c = lerp(color, direction, step / 10f)
            if (contrastRatio(c, background) >= minRatio) return c
        }
    }
    return color
}

/**
 * Post-pass applied to EVERY scheme — seed-based and wallpaper/dynamic alike:
 * the card tone is filtered from the theme's primary (so it is never plain
 * gray), the text-field surface nests inside it, and ink/outline roles are
 * pushed until they are actually readable on those surfaces.
 */
fun contrastScheme(cs: ColorScheme, dark: Boolean): ColorScheme {
    val away = if (dark) Color.White else Color.Black // direction away from the background
    val near = if (dark) Color.Black else Color.White

    // Card: a seed-filtered tone that visibly separates from the background.
    var t = if (dark) 0.16f else 0.10f
    var card = lerp(cs.background, cs.primary, t)
    while (contrastRatio(card, cs.background) < 1.25f && t < 0.6f) {
        t += 0.04f
        card = lerp(cs.background, cs.primary, t)
    }
    card = ensureContrast(card, cs.background, 1.25f, away)

    // Text/field surface: the card slightly nested/glossed, same family.
    val surface =
            ensureContrast(
                    lerp(card, if (dark) cs.background else Color.White, 0.6f),
                    card,
                    1.2f,
                    near,
            )

    val surfaces = listOf(surface, card, cs.background)
    val onSurface = listOf(surface, card).fold(cs.onSurface) { c, z -> ensureContrast(c, z, 7f, away) }
    val onSurfaceVariant =
            surfaces.fold(cs.onSurfaceVariant) { c, z -> ensureContrast(c, z, 4.5f, away) }
    val outline = ensureContrast(lerp(cs.outline, cs.primary, 0.35f), surface, 3f, away)
    val primary = surfaces.fold(cs.primary) { c, z -> ensureContrast(c, z, 4.5f, away) }

    return cs.copy(
            surfaceVariant = card,
            surface = surface,
            onSurface = onSurface,
            onSurfaceVariant = onSurfaceVariant,
            onBackground = ensureContrast(cs.onBackground, cs.background, 7f, away),
            outline = outline,
            primary = primary,
            onPrimary = ensureContrast(cs.onPrimary, primary, 4.5f, near),
            onPrimaryContainer =
                    ensureContrast(cs.onPrimaryContainer, cs.primaryContainer, 4.5f, away),
    )
}
