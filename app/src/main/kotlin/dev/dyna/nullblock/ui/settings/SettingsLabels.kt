package dev.dyna.nullblock.ui.settings

import dev.dyna.nullblock.data.*

internal val Enum<*>.title get() = name.lowercase().replaceFirstChar { it.uppercase() }

internal val AppTheme.label get() = when (this) {
    AppTheme.CATPPUCCIN_MOCHA -> "Mocha"
    AppTheme.AMOLED_BLACK -> "AMOLED"
    AppTheme.NORD_SLATE -> "Nord"
    AppTheme.HIGH_CONTRAST -> "Contrast"
    AppTheme.SAKURA_CREAM -> "Sakura Cream"
    AppTheme.CATPPUCCIN_LATTE -> "Latte"
    AppTheme.MATCHA_GARDEN -> "Matcha Garden"
    AppTheme.OCEAN_BREEZE -> "Ocean Breeze"
    AppTheme.SUNSET_ARCADE -> "Sunset Arcade"
    AppTheme.STARLIGHT_BERRY -> "Starlight Berry"
}

internal val BlockStyle.label get() = when (this) {
    BlockStyle.BEVEL_TACTILE -> "Bevel"
    BlockStyle.GLOSSY_JELLY -> "Jelly"
    BlockStyle.WOOD_GRAIN -> "Wood"
    BlockStyle.CRYSTAL_GLASS -> "Glass"
    BlockStyle.MARBLE_STONE -> "Marble"
    BlockStyle.QUILT_SOFT -> "Quilt"
    BlockStyle.MINIMAL_FLAT -> "Flat"
    BlockStyle.NEON_WIRE -> "Wire"
}

internal val CrystalStyle.label get() = when (this) {
    CrystalStyle.FACETED -> "Faceted"
    CrystalStyle.GLOSSY_CANDY -> "Candy"
    CrystalStyle.ENAMEL_PIN -> "Enamel pin"
    CrystalStyle.HOLO_PRISM -> "Holo"
    CrystalStyle.PIXEL_GEM -> "Pixel"
    CrystalStyle.MINIMAL_SILK -> "Silk"
}

internal val WordTileStyle.label get() = when (this) {
    WordTileStyle.CLEAN_INK -> "Clean ink"
    WordTileStyle.SOFT_TILES -> "Soft tiles"
    WordTileStyle.WOOD_TILES -> "Wood tiles"
    WordTileStyle.CANDY_CAPS -> "Candy caps"
}

internal val BoardSurface.label get() = when (this) {
    BoardSurface.RECESSED -> "Recessed"
    BoardSurface.CHECKER -> "Checker"
    BoardSurface.SOFT_GLOW -> "Soft glow"
}

internal val GemShape.label get() = if (this == GemShape.PRISM_BAR) "Prism" else title

internal val SwapHint.label get() = when (this) {
    SwapHint.OFF -> "Off"
    SwapHint.FAST_8S -> "8 s"
    SwapHint.CALM_15S -> "15 s"
}
