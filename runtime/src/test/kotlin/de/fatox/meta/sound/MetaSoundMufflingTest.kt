package de.fatox.meta.sound

import com.badlogic.gdx.Application
import com.badlogic.gdx.Gdx
import com.badlogic.gdx.audio.Sound
import com.badlogic.gdx.math.Vector2
import de.fatox.meta.api.SoundHandler
import de.fatox.meta.api.model.MetaAudioVideoData
import de.fatox.meta.api.model.MetaAudioVideoState
import de.fatox.meta.injection.MetaInject.Companion.global
import de.fatox.meta.test.GdxTestEnvironment
import de.fatox.meta.test.ImmediateApplication
import de.fatox.meta.test.SilentSound
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

internal class MetaSoundMufflingTest {
	private lateinit var originalApplication: Application
	private val amounts = mutableListOf<Float>()

	@BeforeEach
	fun setUp() {
		GdxTestEnvironment.ensure()
		originalApplication = Gdx.app
		Gdx.app = ImmediateApplication(originalApplication)
		MetaAudioVideoState.initialize(MetaAudioVideoData(masterVolume = 1f, soundVolume = 1f))
		amounts.clear()
		global(clear = true) {
			singleton<SoundHandler>(object : SoundHandler {
				override fun duration(sound: Sound) = 10f
				override fun muffle(sound: Sound, soundId: Long, amount: Float) {
					amounts += amount
				}
			})
		}
	}

	@AfterEach
	fun tearDown() {
		MetaSoundMuffling.strength = 0f
		global(clear = true) {}
		Gdx.app = originalApplication
	}

	private fun definition() = MetaSoundDefinition("sfx/hit.wav").apply { sound = SilentSound() }

	@Test
	fun `sounds stay natural unless a game opts in`() {
		val player = MetaSoundPlayer()
		player.playSound(definition(), Vector2(), 0f, Vector2(300f, 0f))
		player.updateDynamicSounds(Vector2(), 0.016f)
		assertEquals(emptyList(), amounts)
	}

	@Test
	fun `muffling grows with distance and spares nearby sounds`() {
		MetaSoundMuffling.strength = 1f
		assertEquals(0f, MetaSoundMuffling.amount(0.1f))
		assertEquals(1f, MetaSoundMuffling.amount(0.8f))
		var previous = 0f
		for (step in 1..100) {
			val amount = MetaSoundMuffling.amount(step / 100f)
			assertTrue(amount >= previous)
			previous = amount
		}
	}

	@Test
	fun `a playing sound follows the listener`() {
		MetaSoundMuffling.strength = 1f
		val player = MetaSoundPlayer()
		val position = Vector2(400f, 0f)
		player.playSound(definition(), Vector2(), 0f, position)
		player.updateDynamicSounds(Vector2(200f, 0f), 0.016f)
		player.updateDynamicSounds(position, 0.016f)
		assertEquals(3, amounts.size)
		assertTrue(amounts[0] > amounts[1] && amounts[1] > 0f)
		assertEquals(0f, amounts[2])
	}

	@Test
	fun `a global sound clears whatever its recycled source carried`() {
		MetaSoundMuffling.strength = 1f
		MetaSoundPlayer().playSound(definition())
		assertEquals(listOf(0f), amounts)
	}
}
