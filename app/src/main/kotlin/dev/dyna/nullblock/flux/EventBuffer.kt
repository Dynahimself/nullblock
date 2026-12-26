package dev.dyna.nullblock.flux

import dev.dyna.nullblock.engine.Lines
import java.util.Collections

/**
 * Resolution writes primitives only. The UI can retain a returned list across
 * subsequent actions. Headless simulations never allocate choreography objects.
 * At most two impacts per cell (crack, shatter) plus four global events.
 */
internal class EventBuffer {
    enum class Kind { LINE, NOVA, PRISM, CRACK, SHATTER, AMP, PERFECT, CHARGE, ABILITY }
    private val kinds = arrayOfNulls<Kind>(132)
    private val waves = IntArray(kinds.size)
    private val args = IntArray(kinds.size)
    private val extras = IntArray(kinds.size)
    private val masks = LongArray(kinds.size)
    private val deltas = LongArray(kinds.size)
    private var size = 0
    private var rendered: List<FxEvent>? = null
    var points = 0L
        private set

    fun clear() {
        size = 0
        points = 0
        rendered = null
    }

    fun add(kind: Kind, wave: Int, arg: Int = 0, extra: Int = 0, mask: ULong = 0uL, delta: Long = 0) {
        val i = size++
        kinds[i] = kind
        waves[i] = wave
        args[i] = arg
        extras[i] = extra
        masks[i] = mask.toLong()
        deltas[i] = delta
        points += delta
        rendered = null
    }

    fun events(): List<FxEvent> {
        if (size == 0) return emptyList()
        rendered?.let { return it }
        val list = List(size) { i ->
            val arg = args[i]
            val wave = waves[i]
            val mask = masks[i].toULong()
            when (checkNotNull(kinds[i])) {
                Kind.LINE -> FxEvent.LineClearWave(Lines(arg), deltas[i])
                Kind.NOVA -> FxEvent.NovaBlast(arg, wave, mask)
                Kind.PRISM -> FxEvent.PrismBeam(arg, wave, mask)
                Kind.CRACK -> FxEvent.ArmorCrack(arg, wave)
                Kind.SHATTER -> FxEvent.ArmorShatter(arg, wave)
                Kind.AMP -> FxEvent.AmpTrigger(arg, wave, deltas[i])
                Kind.PERFECT -> FxEvent.PerfectClear(wave, mask, deltas[i])
                Kind.CHARGE -> FxEvent.SurgeCharged(wave, arg, extras[i])
                Kind.ABILITY -> FxEvent.AbilityUsed(Ability.entries[arg], extras[i], mask)
            }
        }
        return Collections.unmodifiableList(list).also { rendered = it }
    }
}
