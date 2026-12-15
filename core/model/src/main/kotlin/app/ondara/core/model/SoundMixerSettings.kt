package app.ondara.core.model

import kotlinx.serialization.Serializable
import kotlinx.serialization.Transient

@Serializable
enum class MixerFocus { ALL, MID, SIDE, LEFT, RIGHT, CENTRE, LFE, REAR, SURROUND, TOP_FRONT, TOP_REAR }

@Serializable
enum class MixerEffect { BASS, CROSSFEED, WIDTH, SPATIAL }

@Serializable
data class MixerSlot(val effect: MixerEffect, val amount: Float = 0.5f, val bypass: Boolean = false)

@Serializable
data class MixerChannel(
    val id: Int,
    val name: String = "",
    val input: Boolean = false,
    val gainDb: Float = 0f,
    val balance: Float = 0f,
    val muted: Boolean = false,
    val solo: Boolean = false,
    val focus: MixerFocus = MixerFocus.ALL,
    val sends: Map<Int, Float> = mapOf(MASTER to 1f),
    val effects: List<MixerSlot> = emptyList(),
) {
    companion object {
        const val MASTER = 16
        const val MIN_DB = -60f
        const val MAX_DB = 12f
    }
}

@Serializable
data class MixerLayout(
    val channels: List<MixerChannel> = listOf(MixerChannel(0, input = true)),
    val master: MixerChannel = MixerChannel(MixerChannel.MASTER, sends = emptyMap()),
) {
    /** Una sola entrada a unidad, con un único envío a unidad y sin FX. O(f + e). */
    @Transient
    val transparent: Boolean = channels.singleOrNull()?.let { channel ->
        val singleSend = channel.sends[MixerChannel.MASTER] == 1f &&
            channel.sends.none { (id, value) -> id != MixerChannel.MASTER && value > 0f }
        channel.input && channel.focus == MixerFocus.ALL && singleSend && channel.neutral && master.neutral
    } == true

    private val MixerChannel.neutral: Boolean
        get() = !muted && gainDb == 0f && balance == 0f && effects.all { it.bypass }

    fun edit(id: Int, update: (MixerChannel) -> MixerChannel): MixerLayout =
        if (id == MixerChannel.MASTER) copy(master = update(master))
        else copy(channels = channels.map { if (it.id == id) update(it) else it })

    /** Orden topológico de los envíos. Devuelve null si se formaría un ciclo. O(c + e). */
    fun signalOrder(): List<MixerChannel>? {
        val byId = channels.associateBy { it.id }
        val marks = IntArray(MixerChannel.MASTER)
        val ordered = mutableListOf<MixerChannel>()
        fun visit(channel: MixerChannel): Boolean {
            if (channel.id !in marks.indices || marks[channel.id] == 1) return false
            if (marks[channel.id] == 2) return true
            marks[channel.id] = 1
            for ((id, level) in channel.sends) {
                val target = byId[id]
                if (level > 0f && target != null && !visit(target)) return false
            }
            marks[channel.id] = 2
            ordered.add(channel)
            return true
        }
        return if (channels.all(::visit)) ordered.asReversed() else null
    }
}

@Serializable
data class MixerPreset(val id: String, val name: String, val layout: MixerLayout)

@Serializable
data class SoundMixerSettings(
    val enabled: Boolean = true,
    val layout: MixerLayout = MixerLayout(),
    val presets: List<MixerPreset> = emptyList(),
    val selectedPreset: String = "",
) {
    fun editLayout(next: MixerLayout) = if (next == layout) this else copy(layout = next, selectedPreset = "")

    fun load(id: String): SoundMixerSettings {
        val preset = presets.firstOrNull { it.id == id } ?: return this
        return copy(layout = preset.layout, selectedPreset = id)
    }
}
