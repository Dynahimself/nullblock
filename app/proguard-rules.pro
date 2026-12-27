# Enum constants form the SharedPreferences, saved state, snapshot, SQLite and clip cache keys.
# Full keeps, so every release dex can be checked for them by name. Everything else remains
# eligible for shrinking and obfuscation.
-keep enum dev.dyna.nullblock.data.*,dev.dyna.nullblock.ui.ActiveGame,dev.dyna.nullblock.engine.GameMode,dev.dyna.nullblock.engine.BlockDealing,dev.dyna.nullblock.engine.DeathReason,dev.dyna.nullblock.engine.SpecialTileType,dev.dyna.nullblock.flux.Ability,dev.dyna.nullblock.audio.Sfx,dev.dyna.nullblock.telemetry.ModeFilter {
    public static final ** *;
}
-keep enum dev.dyna.nullblock.crystal.CrystalMode,dev.dyna.nullblock.crystal.CrystalColor,dev.dyna.nullblock.crystal.CrystalSpecial,dev.dyna.nullblock.crystal.CrystalAbility,dev.dyna.nullblock.crystal.CrystalEndReason,dev.dyna.nullblock.crystal.MegaComboKind,dev.dyna.nullblock.telemetry.CrystalModeFilter {
    public static final ** *;
}
-keep enum dev.dyna.nullblock.words.WordMode,dev.dyna.nullblock.words.WordCategory,dev.dyna.nullblock.words.WordDirection,dev.dyna.nullblock.words.WordAbility,dev.dyna.nullblock.words.WordEndReason,dev.dyna.nullblock.telemetry.WordModeFilter,dev.dyna.nullblock.telemetry.WordCategoryFilter {
    public static final ** *;
}
