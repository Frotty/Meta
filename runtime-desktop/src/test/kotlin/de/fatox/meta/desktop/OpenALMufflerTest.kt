package de.fatox.meta.desktop

import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.lwjgl.openal.AL
import org.lwjgl.openal.AL10.*
import org.lwjgl.openal.ALC
import org.lwjgl.openal.ALC10.*
import org.lwjgl.openal.SOFTLoopback.*
import java.nio.ByteBuffer
import kotlin.math.PI
import kotlin.math.log10
import kotlin.math.sin
import kotlin.math.sqrt

/** Mixes through OpenAL Soft's loopback device, so the real effects run without an audio device or audible output. */
internal class OpenALMufflerTest {
	private var device = 0L
	private var context = 0L
	private var source = 0
	private var soundId = 0L
	private lateinit var muffler: OpenALMuffler

	@BeforeEach
	fun openLoopback() {
		device = alcLoopbackOpenDeviceSOFT(null as ByteBuffer?)
		val capabilities = ALC.createCapabilities(device)
		context = alcCreateContext(device, intArrayOf(
			ALC_FORMAT_CHANNELS_SOFT, ALC_STEREO_SOFT, ALC_FORMAT_TYPE_SOFT, ALC_FLOAT_SOFT, ALC_FREQUENCY, RATE, 0,
		))
		alcMakeContextCurrent(context)
		AL.createCapabilities(capabilities)
		source = alGenSources()
		muffler = OpenALMuffler { soundId }
	}

	@AfterEach
	fun closeLoopback() {
		assertEquals(AL_NO_ERROR, alGetError())
		alcMakeContextCurrent(0L)
		alcDestroyContext(context)
		alcCloseDevice(device)
	}

	private fun tone(frequency: Int, seconds: Float = 0.3f): Int {
		val samples = ShortArray((RATE * seconds).toInt()) { (8000 * sin(2 * PI * frequency * it / RATE)).toInt().toShort() }
		return alGenBuffers().also { alBufferData(it, AL_FORMAT_MONO16, samples, RATE) }
	}

	private fun render(frames: Int = RATE / 5): FloatArray =
		FloatArray(frames * 2).also { alcRenderSamplesSOFT(device, it, frames) }

	private fun play(buffer: Int, amount: Float? = null): FloatArray {
		soundId++
		alSourceStop(source)
		alSourcei(source, AL_BUFFER, buffer)
		if (amount != null) muffler.muffle(source, amount)
		alSourcePlay(source)
		return render()
	}

	private fun level(samples: FloatArray): Double {
		var sum = 0.0
		for (sample in samples) sum += sample * sample
		return 20 * log10(sqrt(sum / samples.size))
	}

	@Test
	fun `muffling removes treble and keeps the low end`() {
		val changes = intArrayOf(120, 3200, 8000).map { frequency ->
			val buffer = tone(frequency)
			val natural = level(play(buffer))
			val muffled = level(play(buffer, 1f))
			muffler.muffle(source, 0f)
			muffled - natural
		}
		assertTrue(changes[0] > -1.0, "lows changed by ${changes[0]} dB")
		assertTrue(changes[1] < -9.0, "upper mids changed by ${changes[1]} dB")
		assertTrue(changes[2] < -12.0, "treble changed by ${changes[2]} dB")
	}

	@Test
	fun `a source is natural again once its sound has ended`() {
		val buffer = tone(3200)
		val natural = play(buffer)
		play(buffer, 1f)
		render(RATE) // Past the end of the sound, including the equalizer's tail.
		assertEquals(AL_STOPPED, alGetSourcei(source, AL_SOURCE_STATE))
		muffler.releaseFinished()
		assertArrayEquals(natural, play(buffer), 1e-4f)
	}

	@Test
	fun `a source taken over by another sound is released while it plays`() {
		val music = tone(3200, 2f)
		val natural = level(play(music))
		play(tone(3000), 1f)
		alSourceStop(source)
		alSourcei(source, AL_BUFFER, music)
		alSourcePlay(source)
		muffler.releaseFinished()
		render()
		assertEquals(natural, level(render()), 0.1)
	}

	@Test
	fun `the same sound restarted at once does not inherit the muffling`() {
		val loop = tone(3200, 2f)
		val natural = level(play(loop))
		play(loop, 1f)
		play(loop) // Same source and buffer, with no cleanup in between.
		muffler.releaseFinished()
		render()
		assertEquals(natural, level(render()), 0.1)
	}

	@Test
	fun `a playing sound stays muffled across frames`() {
		val buffer = tone(3200, 2f)
		val natural = level(play(buffer))
		play(buffer, 1f)
		repeat(5) { muffler.releaseFinished() }
		assertTrue(level(render()) < natural - 9.0)
	}

	private companion object {
		const val RATE = 48000
	}
}
