package de.fatox.meta.sound

import com.badlogic.gdx.audio.Music
import com.badlogic.gdx.files.FileHandle
import com.badlogic.gdx.graphics.g2d.TextureRegion
import com.badlogic.gdx.math.MathUtils
import com.badlogic.gdx.scenes.scene2d.utils.Drawable
import com.badlogic.gdx.utils.Array
import de.fatox.meta.api.AssetProvider
import de.fatox.meta.api.model.MetaAudioVideoData
import de.fatox.meta.api.model.MetaAudioVideoState
import de.fatox.meta.injection.MetaInject.Companion.global
import de.fatox.meta.test.GdxTestEnvironment
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class MetaMusicPlayerTest {
	@AfterEach
	fun tearDown() {
		global(clear = true) {}
	}

	@Test
	fun `explicit playback cannot start while music is disabled`() {
		val provider = RecordingAssetProvider()
		global(clear = true) { singleton<AssetProvider> { provider } }
		val player = MetaMusicPlayer()
		try {
			player.setMusicEnabled(false)
			player.playMusic("music/menu.mp3", now = true)
			assertFalse(player.isMusicPlaying)
			assertEquals(0, provider.resourceRequests)
		} finally {
			player.dispose()
		}
	}

	@Test
	fun `playing a track immediately supersedes an earlier queued transition`() {
		val provider = RecordingAssetProvider()
		global(clear = true) { singleton<AssetProvider> { provider } }
		val queued = RecordingMusic().also { provider.tracks["queued.mp3"] = it }
		val immediate = RecordingMusic().also { provider.tracks["now.mp3"] = it }
		val player = MetaMusicPlayer()
		val tick = MetaMusicPlayer::class.java.getDeclaredMethod("updateMusic").apply { isAccessible = true }
		try {
			player.playMusic("music/menu.mp3")
			player.playMusic("queued.mp3")
			player.playMusic("now.mp3", now = true)
			tick.invoke(player)
			assertTrue(immediate.playing)
			assertEquals(0, queued.playCount)
		} finally {
			player.dispose()
		}
	}

	@Test
	fun `adding tracks to a pool does not load them`() {
		val provider = RecordingAssetProvider()
		global(clear = true) {
			singleton<AssetProvider> { provider }
		}

		MetaMusicPlayer().addMusicToPool("music/menu.mp3")

		assertEquals(0, provider.resourceRequests)
	}

	@Test
	fun `selecting a pooled track queues it and waits for asynchronous completion`() {
		val provider = RecordingAssetProvider()
		global(clear = true) { singleton<AssetProvider> { provider } }
		val player = MetaMusicPlayer()
		player.addMusicToPool("music/menu.mp3")

		player.nextFromPool()

		assertEquals(listOf("music/menu.mp3"), provider.queuedNames)
		assertEquals(1, provider.updates)
		assertEquals(0, provider.resourceRequests)
		provider.loaded = true

		player.nextFromPool()

		assertEquals(1, provider.resourceRequests)
		assertTrue(provider.music.playing)
	}

	@Test
	fun `a failed selected track is quarantined so the pool can advance`() {
		val provider = RecordingAssetProvider()
		global(clear = true) { singleton<AssetProvider> { provider } }
		val player = MetaMusicPlayer()
		player.addMusicToPool("music/good.mp3")
		player.addMusicToPool("music/broken.mp3")
		player.nextFromPool()
		player.discardSelectedTrack()

		player.nextFromPool()

		assertEquals(listOf("music/broken.mp3", "music/good.mp3"), provider.queuedNames)
		assertFalse(provider.loaded)
	}

	@Test
	fun `a random pool keeps its selected track stable across asynchronous polls`() {
		val provider = RecordingAssetProvider()
		global(clear = true) { singleton<AssetProvider> { provider } }
		val player = MetaMusicPlayer().apply { random = true }
		for (index in 0 until 12) player.addMusicToPool("music/$index.mp3")
		MathUtils.random.setSeed(42L)

		player.nextFromPool()
		val selected = provider.queuedNames.single()
		val afterSelection = activePoolOf(player).toList()
		player.nextFromPool()

		assertEquals(afterSelection, activePoolOf(player).toList(), "Polling reshuffled an in-flight selection")
		provider.loaded = true
		player.nextFromPool()
		assertFalse(activePoolOf(player).contains(selected, false), "The played path remained in the active pool")
	}

	@Test
	fun `disposing playback leaves the provider's track usable by another player`() {
		val provider = RecordingAssetProvider()
		global(clear = true) { singleton<AssetProvider> { provider } }
		val firstPlayer = MetaMusicPlayer()
		firstPlayer.playMusic("music/menu.mp3")
		firstPlayer.dispose()

		assertFalse(provider.music.playing)
		assertFalse(provider.music.disposed)
		val nextPlayer = MetaMusicPlayer()
		try {
			nextPlayer.playMusic("music/menu.mp3")
			assertTrue(nextPlayer.isMusicPlaying)
			assertEquals(2, provider.music.playCount)
		} finally {
			nextPlayer.dispose()
		}
	}

	@Test
	fun `changing mixer volume preserves the playing track and applies the selected gain`() {
		val provider = RecordingAssetProvider()
		global(clear = true) { singleton<AssetProvider> { provider } }
		val previousSettings = MetaAudioVideoState.current()
		val player = MetaMusicPlayer()
		val tick = MetaMusicPlayer::class.java.getDeclaredMethod("updateMusic").apply { isAccessible = true }

		try {
			MetaAudioVideoState.initialize(MetaAudioVideoData(masterVolume = 1f, musicVolume = 0.5f))
			player.playMusic("music/menu.mp3")
			repeat(5) { tick.invoke(player) }
			assertEquals(0.5f, provider.music.getVolume())

			MetaAudioVideoState.update(persist = false) { soundVolume = 0.1f }
			player.silenceMusic(true)
			assertEquals(0.5f, provider.music.getVolume())

			MetaAudioVideoState.update(persist = false) { masterVolume = 0.01f }
			tick.invoke(player)
			assertEquals(0.005f, provider.music.getVolume())

			MetaAudioVideoState.update(persist = false) { musicVolume = 0f }
			tick.invoke(player)
			assertEquals(0f, provider.music.getVolume())

			MetaAudioVideoState.update(persist = false) {
				masterVolume = 1f
				musicVolume = 0.25f
			 }
			tick.invoke(player)
			assertEquals(0.25f, provider.music.getVolume())
			assertTrue(player.isMusicPlaying)
			assertEquals(1, provider.music.playCount)
		} finally {
			player.dispose()
			MetaAudioVideoState.initialize(previousSettings)
		}
	}

	private class RecordingAssetProvider : AssetProvider {
		var resourceRequests = 0
		var updates = 0
		var loaded = false
		val queuedNames = mutableListOf<String>()
		val music = RecordingMusic()
		val tracks = mutableMapOf<String, RecordingMusic>()

		override fun loadPackedAssetsFromFolder(folder: FileHandle) = false
		override fun loadRawAssetsFromFolder(folder: FileHandle) = false
		override fun <T : Any> load(name: String, type: Class<T>) {
			queuedNames.add(name)
		}
		override fun <T : Any> isLoaded(name: String, type: Class<T>) = loaded
		override fun update(millis: Int): Boolean {
			updates++
			return loaded
		}
		override fun <T : Any> getResource(fileName: String, type: Class<T>, index: Int): T {
			resourceRequests++
			return type.cast(tracks[fileName] ?: music)
		}
		override fun getDrawable(name: String): Drawable = error("unused")
		override fun finish() = Unit
		override fun loadAnimationFrames(baseName: String, frames: Int): Array<out TextureRegion> = Array()
	}

	private class RecordingMusic : Music {
		var playing = false
		var playCount = 0
		var disposed = false
			private set
		private var volume = 0f
		override fun play() {
			check(!disposed) { "Cannot play a disposed track" }
			playing = true
			playCount++
		}
		override fun pause() { playing = false }
		override fun stop() { playing = false }
		override fun isPlaying() = playing
		override fun setLooping(isLooping: Boolean) = Unit
		override fun isLooping() = false
		override fun setVolume(volume: Float) { this.volume = volume }
		override fun getVolume() = volume
		override fun setPan(pan: Float, volume: Float) { this.volume = volume }
		override fun setPosition(position: Float) = Unit
		override fun getPosition() = 0f
		override fun dispose() {
			playing = false
			disposed = true
		}
		override fun setOnCompletionListener(listener: Music.OnCompletionListener?) = Unit
	}

	@Suppress("UNCHECKED_CAST")
	private fun activePoolOf(player: MetaMusicPlayer): Array<String> {
		val field = MetaMusicPlayer::class.java.getDeclaredField("activePool").apply { isAccessible = true }
		return field.get(player) as Array<String>
	}

	companion object {
		@JvmStatic
		@BeforeAll
		fun initializeGdx() = GdxTestEnvironment.ensure()
	}
}
