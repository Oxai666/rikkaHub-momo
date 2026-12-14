package me.rerere.rikkahub.ui.theme

import androidx.compose.material3.ColorScheme
import dynamiccolor.ColorSpec
import dynamiccolor.ColorSpecs
import dynamiccolor.DynamicScheme
import dynamiccolor.Variant
import hct.Hct
import kotlinx.serialization.Serializable
import me.rerere.material3.toColorScheme
import palettes.TonalPalette
import kotlin.uuid.Uuid

@Serializable
data class CustomTheme(
    val id: String = Uuid.random().toString(),
    val name: String = "",
    val primaryColorArgb: Long = 0xFF6750A4,
    val secondaryColorArgb: Long? = null,
    val tertiaryColorArgb: Long? = null,
    /** 取色风格：TONAL_SPOT / VIBRANT / EXPRESSIVE 等，空或认不出就按 TONAL_SPOT */
    val paletteStyle: String = "TONAL_SPOT",
    /** 色彩规范：M3E_2025 或 MD3_2021 */
    val colorSpec: String = "M3E_2025",
) {
    fun generateColorScheme(dark: Boolean): ColorScheme {
        val sourceHct = Hct.fromInt(primaryColorArgb.toInt())
        val specVersion = if (colorSpec.equals("MD3_2021", ignoreCase = true)) {
            ColorSpec.SpecVersion.SPEC_2021
        } else {
            ColorSpec.SpecVersion.SPEC_2025
        }
        val variant = runCatching { Variant.valueOf(paletteStyle.uppercase()) }.getOrDefault(Variant.TONAL_SPOT)
        val platform = DynamicScheme.DEFAULT_PLATFORM
        val contrastLevel = 0.0
        val spec = ColorSpecs.get(specVersion)

        val primaryPalette = spec.getPrimaryPalette(
            variant,
            sourceHct,
            dark,
            platform,
            contrastLevel,
        )
        val secondaryPalette = if (secondaryColorArgb != null) {
            TonalPalette.fromInt(secondaryColorArgb.toInt())
        } else {
            spec.getSecondaryPalette(
                variant,
                sourceHct,
                dark,
                platform,
                contrastLevel,
            )
        }
        val tertiaryPalette = if (tertiaryColorArgb != null) {
            TonalPalette.fromInt(tertiaryColorArgb.toInt())
        } else {
            spec.getTertiaryPalette(
                variant,
                sourceHct,
                dark,
                platform,
                contrastLevel,
            )
        }

        val scheme = DynamicScheme(
            sourceHct,
            variant,
            dark,
            contrastLevel,
            platform,
            specVersion,
            primaryPalette,
            secondaryPalette,
            tertiaryPalette,
            spec.getNeutralPalette(
                variant,
                sourceHct,
                dark,
                platform,
                contrastLevel,
            ),
            spec.getNeutralVariantPalette(
                variant,
                sourceHct,
                dark,
                platform,
                contrastLevel,
            ),
            spec.getErrorPalette(
                variant,
                sourceHct,
                dark,
                platform,
                contrastLevel,
            ),
        )
        return scheme.toColorScheme()
    }
}
