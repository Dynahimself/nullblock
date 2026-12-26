# Enum constants form the SharedPreferences, snapshot, SQLite and clip cache keys.
# Class names and unrelated members remain eligible for shrinking and obfuscation.
-keepclassmembers enum dev.dyna.nullblock.data.*,dev.dyna.nullblock.engine.GameMode,dev.dyna.nullblock.engine.SpecialTileType,dev.dyna.nullblock.flux.Ability,dev.dyna.nullblock.audio.Sfx,dev.dyna.nullblock.telemetry.ModeFilter {
    public static final ** *;
}
