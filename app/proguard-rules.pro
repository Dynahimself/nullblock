# Enum constants form the SharedPreferences, snapshot, SQLite and clip cache keys.
# Class names and unrelated members remain eligible for shrinking and obfuscation.
-keepclassmembers enum dev.dyna.nullblock.data.*,dev.dyna.nullblock.engine.GameMode,dev.dyna.nullblock.engine.DeathReason,dev.dyna.nullblock.engine.SpecialTileType,dev.dyna.nullblock.flux.Ability,dev.dyna.nullblock.audio.Sfx,dev.dyna.nullblock.telemetry.ModeFilter {
    public static final ** *;
}

# The same guarantee for the crystal game. Its engine is not reachable from the UI until
# Milestone 2B, so these are full keeps: the constants stay verifiable in every release dex.
-keep enum dev.dyna.nullblock.crystal.CrystalMode,dev.dyna.nullblock.crystal.CrystalColor,dev.dyna.nullblock.crystal.CrystalSpecial,dev.dyna.nullblock.crystal.CrystalAbility,dev.dyna.nullblock.crystal.CrystalEndReason,dev.dyna.nullblock.crystal.MegaComboKind,dev.dyna.nullblock.telemetry.CrystalModeFilter,dev.dyna.nullblock.data.CrystalFxDensity {
    public static final ** *;
}
