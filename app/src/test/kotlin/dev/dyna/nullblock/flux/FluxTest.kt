package dev.dyna.nullblock.flux

import dev.dyna.nullblock.data.SnapshotCodec
import dev.dyna.nullblock.engine.*
import dev.dyna.nullblock.engine.SpecialTileType.*
import org.junit.Assert.*
import org.junit.Test

class FluxTest {
    private fun BoardState.tile(i: Int, type: SpecialTileType = NONE, hp: Int = if (type == ARMOR) 2 else 0) {
        setCell(i, 1, type, hp.toByte())
    }

    @Test fun novaPrismNovaBfsAndNoWrap() {
        val b = BoardState()
        for (i in 0..7) b.tile(i)
        b.tile(0, NOVA)
        b.tile(9, PRISM)
        b.tile(57, NOVA)
        b.tile(58)
        b.tile(23)
        val f = FluxResolver()
        f.reset(0)
        f.resolve(b, Lines(1), 1)
        assertEquals(1uL shl 23, b.mask.bits)
        assertEquals(listOf(0, 1, 2, 3, 3), f.events.map { it.wave })
        assertEquals(0x303uL, (f.events[1] as FxEvent.NovaBlast).cells)
        assertEquals(9, (f.events[2] as FxEvent.PrismBeam).center)
        assertEquals(57, (f.events[3] as FxEvent.NovaBlast).center)
        assertEquals(3, f.triggerCount)
        assertEquals(3, f.triggeredMask)
        assertEquals(10L, f.points)
    }

    @Test fun simultaneousArmorHitThenShatterAndCappedAmps() {
        val b = BoardState()
        for (i in 0..7) b.tile(i)
        b.tile(0, NOVA)
        b.tile(1, ARMOR)
        b.tile(2, NOVA)
        for (i in 3..5) b.tile(i, AMP)
        val f = FluxResolver()
        f.reset(51)
        f.resolve(b, Lines(1), 2)
        assertEquals(0uL, b.mask.bits)
        assertEquals(1, f.events.filterIsInstance<FxEvent.ArmorCrack>().size)
        assertEquals(1, f.events.filterIsInstance<FxEvent.ArmorShatter>().single().wave)
        assertEquals(15L * 4 + 25 + 50 + 600, f.points)
        assertEquals(100, f.charge)
        assertEquals(49, (f.events.last() as FxEvent.SurgeCharged).gain)
        for (i in 0..7) {
            assertEquals(NONE, b.special(i))
            assertEquals(0, b.armorHp(i).toInt())
        }
    }

    @Test fun overlappingBeamsDoNotHitTwiceInSameWave() {
        val b = BoardState()
        b.tile(0, PRISM)
        b.tile(9, PRISM)
        b.tile(1, ARMOR)
        val f = FluxResolver()
        f.reset(100)
        f.resolve(b, Lines(0), 0, 0x201uL)
        assertEquals(1, b.armorHp(1).toInt())
        assertEquals(25L, f.points)
        f.reset(100)
        f.resolve(b, Lines(0), 0, 2uL)
        assertEquals(350L, f.points)
    }

    @Test fun allEmittersTerminateEvenWithCycles() {
        val b = BoardState()
        for (i in 0..63) b.tile(i, if (i % 2 == 0) PRISM else NOVA)
        val f = FluxResolver()
        f.reset(0)
        f.resolve(b, Lines(0), 0, 1uL)
        assertTrue(f.perfect)
        assertEquals(64, f.triggerCount)
        assertTrue(f.events.zipWithNext().all { it.first.wave <= it.second.wave })
        assertTrue(f.events.last().wave < 65)
    }

    private fun checkerboard(seed: Long = 0): GameSnapshot {
        val state = GameEngine(RunInfo(GameMode.FLUX, seed)).snapshot()
        for (i in 0..63) if ((i / 8 + i % 8) % 2 == 0) state.board.tile(i)
        return state
    }

    private fun cornerTray(id: String, charge: Int): GameEngine {
        val state = checkerboard()
        // The only connected gap is (0,0), (0,1), (1,0), a TL corner.
        state.board.clear(1uL)
        val tray = listOf(TrayPiece(PieceCatalog["SQUARE_2x2"]), null, TrayPiece(PieceCatalog[id]))
        return GameEngine.restore(state.copy(charge = charge, tray = tray))
    }

    @Test fun rescueRotationNeedsAReachableOrientationAndSurvivesRestore() {
        assertNotNull(cornerTray("CORNER_2x2_BL", 34).death)
        val single = cornerTray("CORNER_2x2_BL", 35)
        assertTrue(single.isSurgeRescueRequired)
        assertFalse(single.rotate(0))
        assertTrue(single.rotate(2))
        assertFalse(single.isSurgeRescueRequired)
        assertEquals(0, single.charge)
        assertTrue(single.place(2, 0, 0))

        val double = cornerTray("CORNER_2x2_BR", 70)
        assertTrue(double.isSurgeRescueRequired)
        assertTrue(double.rotate(2))
        assertEquals(35, double.charge)
        assertTrue(double.isSurgeRescueRequired)
        val json = SnapshotCodec.encode(double.snapshot())
        val restored = GameEngine.restore(SnapshotCodec.decode(json))
        assertEquals(json, SnapshotCodec.encode(restored.snapshot()))
        assertTrue(restored.isSurgeRescueRequired)
        assertTrue(restored.rotate(2))
        assertFalse(restored.isSurgeRescueRequired)
        assertTrue(restored.place(2, 0, 0))
        assertEquals(listOf(Ability.ROTATE, Ability.ROTATE), restored.lastMove.abilities)
    }

    @Test fun symmetricOrUnaffordableRotationsCannotPostponeDeath() {
        for (charge in 35..49) {
            for (id in listOf("SQUARE_2x2", "CORNER_2x2_BR", "LINE_1x5")) {
                val game = cornerTray(id, charge)
                assertNotNull(game.death)
                assertFalse(game.isSurgeRescueRequired)
                assertFalse(game.rotate(2))
            }
        }
        val short = cornerTray("CORNER_2x2_BR", 69)
        assertTrue(short.rotate(2))
        assertEquals(34, short.charge)
        assertNotNull(short.death)
    }

    @Test fun rerollRechecksTheNewTrayWhenChargeRunsOut() {
        val tray = listOf(null, TrayPiece(PieceCatalog["SQUARE_2x2"]), null)
        // Draw 4 is a dot for seed 33 and a J for seed 0.
        val saved = GameEngine.restore(checkerboard(33).copy(charge = 50, tray = tray))
        assertTrue(saved.isSurgeRescueRequired)
        assertTrue(saved.reroll())
        assertFalse(saved.isSurgeRescueRequired)
        assertTrue(saved.place(1, 0, 1))
        val lost = GameEngine.restore(checkerboard().copy(charge = 50, tray = tray))
        assertTrue(lost.isSurgeRescueRequired)
        assertTrue(lost.reroll())
        assertEquals(0, lost.charge)
        assertEquals(lost.piece(1), lost.death!!.blocked.single())
        assertFalse(lost.isSurgeRescueRequired)
    }

    @Test fun blockedRefillCanBeRescuedByPurge() {
        // Seed 0 refills with J, line and square. None fit on a checkerboard.
        val dot = TrayPiece(PieceCatalog["DOT_1x1"])
        val game = GameEngine.restore(checkerboard().copy(charge = 65, tray = listOf(null, dot, null)))
        assertTrue(game.place(1, 7, 6))
        assertTrue(game.isSurgeRescueRequired)
        assertTrue(game.purge(Axis.COLUMN, 0))
        assertFalse(game.isSurgeRescueRequired)
        assertEquals(0, game.charge)
        assertTrue(game.place(1, 0, 0))
    }

    @Test fun purgeThatOnlyCracksArmorEndsBlockedRun() {
        val state = checkerboard()
        for (i in 0..7 step 2) state.board.tile(i, ARMOR)
        val tray = listOf(TrayPiece(PieceCatalog["DOMINO_1x2"]), null, null)
        val game = GameEngine.restore(state.copy(charge = 65, tray = tray))
        assertTrue(game.isSurgeRescueRequired)
        assertTrue(game.purge(Axis.ROW, 0))
        assertEquals(0, game.charge)
        assertEquals(1, game.board.armorHp(0).toInt())
        assertEquals(state.board.mask, game.death!!.board)
        assertFalse(game.isSurgeRescueRequired)
    }

    @Test fun forfeitFreezesRescueAndOrdinaryRuns() {
        for (game in listOf(cornerTray("CORNER_2x2_BR", 100), GameEngine(RunInfo(GameMode.PURE, 1)))) {
            game.advanceActiveTime(300)
            val before = game.snapshot()
            val death = game.forfeit()
            assertSame(death, game.forfeit())
            assertEquals(before.tray.filterNotNull(), death.blocked)
            assertEquals(before.board.mask, death.board)
            assertFalse(game.isSurgeRescueRequired)
            assertFalse(game.reroll())
            assertFalse(game.rotate(2))
            assertFalse(game.purge(Axis.ROW, 0))
            assertFalse(game.place(0, 0, 0))
            game.advanceActiveTime(100)
            assertEquals(300L, game.activePlayMs)
            assertEquals(death, GameEngine.restore(game.snapshot()).death)
        }
    }

    @Test fun abilityCostsRotationDecorationAndRerollReplay() {
        val src = GameEngine(RunInfo(GameMode.FLUX, -3)).snapshot()
        val square = TrayPiece(PieceCatalog["SQUARE_3x3"])
        val corner = TrayPiece(PieceCatalog["L_3x2_A"], NOVA, 0)
        val g = GameEngine.restore(src.copy(charge = 100, tray = listOf(square, null, corner)))
        assertFalse(g.rotate(0))
        assertFalse(g.rotate(1))
        assertFalse(g.purge(Axis.ROW, 4))
        assertEquals(100, g.charge)
        assertTrue(g.rotate(2))
        assertEquals(65, g.charge)
        assertEquals(1, g.piece(2)!!.def.offset(g.piece(2)!!.specialCell))
        val backup = GameEngine.restore(SnapshotCodec.decode(SnapshotCodec.encode(g.snapshot())))
        val previous = g.events
        assertTrue(g.reroll())
        assertEquals(Ability.ROTATE, (previous.single() as FxEvent.AbilityUsed).ability)
        assertEquals(Ability.REROLL, (g.events.single() as FxEvent.AbilityUsed).ability)
        assertTrue(backup.reroll())
        assertNull(g.piece(1))
        assertEquals(15, g.charge)
        assertEquals(5L, g.snapshot().generator.draws)
        assertFalse(g.reroll())
        assertEquals(SnapshotCodec.encode(g.snapshot()), SnapshotCodec.encode(backup.snapshot()))
        assertTrue(g.place(0, 0, 0))
        assertEquals(listOf(Ability.ROTATE, Ability.REROLL), g.lastMove.abilities)
    }

    @Test fun purgeAndHighBitResume() {
        val s = GameEngine(RunInfo(GameMode.FLUX, Long.MAX_VALUE)).snapshot()
        s.board.tile(63, ARMOR, 1)
        s.board.tile(56, PRISM)
        s.board.tile(0, AMP)
        val g = GameEngine.restore(SnapshotCodec.decode(SnapshotCodec.encode(s.copy(charge = 65))))
        assertEquals(s.board.mask, g.board.mask)
        assertEquals(1, g.board.armorHp(63).toInt())
        assertTrue(g.purge(Axis.COLUMN, 0))
        assertEquals(15, g.charge)
        assertTrue(g.events.first() is FxEvent.AbilityUsed)
        assertEquals(0uL, g.board.mask.bits)
        assertEquals(350L, g.score)
        assertEquals(0, g.moves)
        assertEquals(1, g.snapshot().totals.perfectClears)
        assertEquals(3, g.snapshot().totals.specials)
        assertEquals(1, s.board.armorHp(63).toInt())
    }
}
