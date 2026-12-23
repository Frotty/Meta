package de.fatox.meta.sound

import com.badlogic.gdx.Application
import com.badlogic.gdx.Gdx
import com.badlogic.gdx.audio.Sound
import com.badlogic.gdx.files.FileHandle
import com.badlogic.gdx.graphics.g2d.TextureRegion
import com.badlogic.gdx.math.Vector2
import com.badlogic.gdx.scenes.scene2d.utils.Drawable
import com.badlogic.gdx.utils.Array
import de.fatox.meta.api.AssetProvider
import de.fatox.meta.api.SoundHandler
import de.fatox.meta.api.model.MetaAudioVideoData
import de.fatox.meta.api.model.MetaAudioVideoState
import de.fatox.meta.injection.MetaInject.Companion.global
import de.fatox.meta.test.GdxTestEnvironment
import de.fatox.meta.test.ImmediateApplication
import de.fatox.meta.test.SilentAudio
import de.fatox.meta.test.SilentSound
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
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
			singleton<AssetProvider> { FakeAssetProvider }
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
	fun `switching muffling off restores a playing loop once`() {
		MetaSoundMuffling.strength = 1f
		val player = MetaSoundPlayer()
		player.playSound(definition().apply { isLooping = true }, Vector2(), 0f, Vector2(400f, 0f))
		assertTrue(amounts.single() > 0f)
		MetaSoundMuffling.strength = 0f
		repeat(3) { player.updateDynamicSounds(Vector2(), 0.016f) }
		assertEquals(2, amounts.size)
		assertEquals(0f, amounts.last())
	}

	@Test
	fun `switching muffling off restores a clustered loop once`() {
		MetaSoundMuffling.strength = 1f
		val posted = LinkedBlockingQueue<Runnable>()
		Gdx.app = object : Application by originalApplication {
			override fun postRunnable(runnable: Runnable) {
				posted.add(runnable)
			}
		}
		Gdx.audio = SilentAudio()
		val cluster = MetaSoundCluster(MetaPositionalSoundDefinition("sfx/walk.wav"), Vector2(300f, 0f))
		try {
			cluster.update(Vector2(), 0f)
			repeat(2) { assertNotNull(posted.poll(5, TimeUnit.SECONDS)).run() }
			cluster.update(Vector2(), 0.016f)
			assertTrue(amounts.single() > 0f)
			MetaSoundMuffling.strength = 0f
			repeat(3) { cluster.update(Vector2(), 0.016f) }
			assertEquals(2, amounts.size)
			assertEquals(0f, amounts.last())
		} finally {
			cluster.stop()
		}
	}

	@Test
	fun `a global sound clears whatever its recycled source carried`() {
		MetaSoundMuffling.strength = 1f
		MetaSoundPlayer().playSound(definition())
		assertEquals(listOf(0f), amounts)
	}
}

private object FakeAssetProvider : AssetProvider {
	override fun loadPackedAssetsFromFolder(folder: FileHandle): Boolean = false
	override fun loadRawAssetsFromFolder(folder: FileHandle): Boolean = false
	override fun <T : Any> load(name: String, type: Class<T>) = Unit
	override fun <T : Any> getResource(fileName: String, type: Class<T>, index: Int): T = type.cast(FileHandle(fileName))
	override fun getDrawable(name: String): Drawable = throw UnsupportedOperationException()
	override fun finish() = Unit
	override fun loadAnimationFrames(baseName: String, frames: Int): Array<out TextureRegion> = Array()
}
