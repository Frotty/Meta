package de.fatox.meta.desktop

import com.badlogic.gdx.utils.FloatArray
import com.badlogic.gdx.utils.IntArray
import com.badlogic.gdx.utils.LongArray
import de.fatox.meta.api.extensions.MetaLoggerFactory
import org.lwjgl.openal.AL10.*
import org.lwjgl.openal.AL11.alSource3i
import org.lwjgl.openal.ALC10.alcGetContextsDevice
import org.lwjgl.openal.ALC10.alcGetCurrentContext
import org.lwjgl.openal.ALC10.alcIsExtensionPresent
import org.lwjgl.openal.EXTEfx.*
import kotlin.math.abs

private val log = MetaLoggerFactory.logger {}

/**
 * Muffles sources by crossfading them into a shared equalizer. OpenAL's own low-pass filter works around 5 kHz,
 * which leaves the 1-4 kHz range of a typical game effect nearly untouched.
 *
 * libGDX recycles sources, including into music, and resets only gain, pitch and position. Every muffled source is
 * therefore tracked and restored once its sound has ended. Use from the thread that owns the OpenAL context.
 */
internal class OpenALMuffler(private val playbacks: PlaybackIds) {
	/** The id of the sound a source plays now. Every start gets a new one, even for the same buffer. */
	fun interface PlaybackIds {
		fun of(source: Int): Long
	}

	private val sources = IntArray()
	private val soundIds = LongArray()
	private val buffers = IntArray()
	private val amounts = FloatArray()
	private var filter = 0
	private var slot = 0

	init {
		val device = alcGetContextsDevice(alcGetCurrentContext())
		if (alcIsExtensionPresent(device, "ALC_EXT_EFX")) create()
		else log.info("OpenAL has no effects extension; distant sounds stay unmuffled")
	}

	private fun create() {
		alGetError()
		val equalizer = alGenEffects()
		alEffecti(equalizer, AL_EFFECT_TYPE, AL_EFFECT_EQUALIZER)
		alEffectf(equalizer, AL_EQUALIZER_MID1_CENTER, 1100f)
		alEffectf(equalizer, AL_EQUALIZER_MID1_WIDTH, 1f)
		alEffectf(equalizer, AL_EQUALIZER_MID1_GAIN, 0.85f)
		alEffectf(equalizer, AL_EQUALIZER_MID2_CENTER, 3200f)
		alEffectf(equalizer, AL_EQUALIZER_MID2_WIDTH, 1f)
		alEffectf(equalizer, AL_EQUALIZER_MID2_GAIN, 0.25f)
		alEffectf(equalizer, AL_EQUALIZER_HIGH_CUTOFF, 4000f)
		alEffectf(equalizer, AL_EQUALIZER_HIGH_GAIN, 0.126f)
		val newSlot = alGenAuxiliaryEffectSlots()
		alAuxiliaryEffectSloti(newSlot, AL_EFFECTSLOT_EFFECT, equalizer)
		alDeleteEffects(equalizer) // The slot keeps its own copy.
		filter = alGenFilters()
		alFilteri(filter, AL_FILTER_TYPE, AL_FILTER_LOWPASS)
		val error = alGetError()
		if (error == AL_NO_ERROR) slot = newSlot
		else log.warn("OpenAL could not create the muffling effect (error $error); distant sounds stay unmuffled")
	}

	fun muffle(source: Int, amount: Float) {
		if (slot == 0) return
		val index = sources.indexOf(source)
		if (amount <= 0f) {
			if (index >= 0) release(index)
			return
		}
		val buffer = alGetSourcei(source, AL_BUFFER)
		val soundId = playbacks.of(source)
		if (index < 0) {
			sources.add(source)
			soundIds.add(soundId)
			buffers.add(buffer)
			amounts.add(amount)
		} else {
			soundIds[index] = soundId
			if (buffers[index] == buffer && abs(amounts[index] - amount) < MIN_CHANGE) return
			buffers[index] = buffer
			amounts[index] = amount
		}
		// A source copies the filter's values when it is attached, so one filter serves every source.
		alFilterf(filter, AL_LOWPASS_GAIN, 1f - amount)
		alSourcei(source, AL_DIRECT_FILTER, filter)
		alFilterf(filter, AL_LOWPASS_GAIN, amount)
		alSource3i(source, AL_AUXILIARY_SEND_FILTER, slot, 0, filter)
	}

	val hasSources: Boolean get() = sources.size > 0

	fun releaseFinished() {
		for (index in sources.size - 1 downTo 0) {
			val source = sources[index]
			val state = alGetSourcei(source, AL_SOURCE_STATE)
			val ended = state != AL_PLAYING && state != AL_PAUSED
			// Streamed music takes over a source without a new sound id, but it brings its own buffers.
			val replaced = playbacks.of(source) != soundIds[index] || alGetSourcei(source, AL_BUFFER) != buffers[index]
			if (ended || replaced) release(index)
		}
	}

	private fun release(index: Int) {
		val source = sources[index]
		alSourcei(source, AL_DIRECT_FILTER, AL_FILTER_NULL)
		alSource3i(source, AL_AUXILIARY_SEND_FILTER, AL_EFFECTSLOT_NULL, 0, AL_FILTER_NULL)
		sources.removeIndex(index)
		soundIds.removeIndex(index)
		buffers.removeIndex(index)
		amounts.removeIndex(index)
	}

	private companion object {
		/** Smaller steps are inaudible and would only cost driver calls. */
		const val MIN_CHANGE = 0.02f
	}
}
