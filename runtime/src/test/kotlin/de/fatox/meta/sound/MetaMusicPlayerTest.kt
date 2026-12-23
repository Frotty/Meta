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
import de.fatox.meta.injection.MetaInject.Companion.inject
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
		try {
			player.playMusic("music/menu.mp3")
			player.playMusic("queued.mp3")
			player.playMusic("now.mp3", now = true)
			player.update(0.1f)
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

		try {
			MetaAudioVideoState.initialize(MetaAudioVideoData(masterVolume = 1f, musicVolume = 0.5f))
			player.playMusic("music/menu.mp3")
			repeat(5) { player.update(0.1f) }
			assertEquals(0.5f, provider.music.getVolume())

			MetaAudioVideoState.update(persist = false) { soundVolume = 0.1f }
			player.silenceMusic(true)
			assertEquals(0.5f, provider.music.getVolume())

			MetaAudioVideoState.update(persist = false) { masterVolume = 0.01f }
			player.update(0.1f)
			assertEquals(0.005f, provider.music.getVolume())

			MetaAudioVideoState.update(persist = false) { musicVolume = 0f }
			player.update(0.1f)
			assertEquals(0f, provider.music.getVolume())

			MetaAudioVideoState.update(persist = false) {
				masterVolume = 1f
				musicVolume = 0.25f
			 }
			player.update(0.1f)
			assertEquals(0.25f, provider.music.getVolume())
			assertTrue(player.isMusicPlaying)
			assertEquals(1, provider.music.playCount)
		} finally {
			player.dispose()
			MetaAudioVideoState.initialize(previousSettings)
		}
	}

	@Test
	fun `changing tracks overlaps them at constant power without audible steps`() = withTracks { player, old, new ->
		player.playMusic("old.mp3")
		repeat(60) { player.update(FRAME) }
		assertEquals(1f, old.getVolume())

		player.playMusic("new.mp3", now = true)
		assertTrue(old.playing && new.playing)
		var last = new.getVolume()
		var largestStep = 0f
		repeat(59) {
			player.update(FRAME)
			assertTrue(old.playing)
			assertEquals(1f, old.getVolume() * old.getVolume() + new.getVolume() * new.getVolume(), 0.001f)
			largestStep = maxOf(largestStep, new.getVolume() - last)
			last = new.getVolume()
		}
		assertTrue(largestStep < 0.03f, "Volume jumped by $largestStep in one frame")
		repeat(3) { player.update(FRAME) }
		assertFalse(old.playing)
		assertEquals(1f, new.getVolume())
	}

	@Test
	fun `a queued track overlaps the one it replaces`() = withTracks { player, old, new ->
		player.playMusic("old.mp3")
		repeat(60) { player.update(FRAME) }
		player.playMusic("new.mp3")
		assertFalse(new.playing)
		player.update(FRAME)
		assertTrue(old.playing && new.playing)
	}

	@Test
	fun `switching music off fades the track out before stopping it`() = withTracks { player, old, _ ->
		player.playMusic("old.mp3")
		repeat(60) { player.update(FRAME) }
		player.setMusicEnabled(false)
		assertFalse(player.isMusicPlaying)
		repeat(15) { player.update(FRAME) }
		assertTrue(old.playing)
		assertTrue(old.getVolume() in 0.5f..0.9f)
		repeat(20) { player.update(FRAME) }
		assertFalse(old.playing)
	}

	@Test
	fun `stopping a track overlaps it with the next one from the pool`() = withTracks { player, old, new ->
		player.playMusic("old.mp3")
		repeat(60) { player.update(FRAME) }
		(inject<AssetProvider>() as RecordingAssetProvider).loaded = true
		player.addMusicToPool("new.mp3")
		player.stopMusic()
		player.update(FRAME)
		assertTrue(old.playing && new.playing)
		repeat(70) { player.update(FRAME) }
		assertFalse(old.playing)
		assertEquals(1f, new.getVolume())
	}

	@Test
	fun `silencing fades quickly to zero and keeps only the current track`() = withTracks { player, old, new ->
		player.playMusic("old.mp3")
		repeat(60) { player.update(FRAME) }
		player.playMusic("new.mp3", now = true)
		repeat(10) { player.update(FRAME) }
		player.silenceMusic(false)
		repeat(12) { player.update(FRAME) }
		assertEquals(0f, new.getVolume())
		assertTrue(new.playing)
		assertFalse(old.playing)
	}

	@Test
	fun `going back to a track that still fades out continues it`() = withTracks { player, old, new ->
		player.playMusic("old.mp3")
		repeat(60) { player.update(FRAME) }
		player.playMusic("new.mp3", now = true)
		repeat(20) { player.update(FRAME) }
		val volume = old.getVolume()
		player.playMusic("old.mp3", now = true)
		assertEquals(volume, old.getVolume(), 0.001f)
		assertEquals(1, old.playCount)
		repeat(70) { player.update(FRAME) }
		assertTrue(old.playing)
		assertFalse(new.playing)
		assertEquals(1f, old.getVolume())
	}

	@Test
	fun `disposing stops both tracks of a crossfade`() = withTracks { player, old, new ->
		player.playMusic("old.mp3")
		repeat(60) { player.update(FRAME) }
		player.playMusic("new.mp3", now = true)
		player.dispose()
		assertFalse(old.playing || new.playing)
	}

	private fun withTracks(test: (MetaMusicPlayer, RecordingMusic, RecordingMusic) -> Unit) {
		val provider = RecordingAssetProvider()
		global(clear = true) { singleton<AssetProvider> { provider } }
		val old = RecordingMusic().also { provider.tracks["old.mp3"] = it }
		val new = RecordingMusic().also { provider.tracks["new.mp3"] = it }
		val previousSettings = MetaAudioVideoState.current()
		MetaAudioVideoState.initialize(MetaAudioVideoData(masterVolume = 1f, musicVolume = 1f))
		val player = MetaMusicPlayer()
		try {
			test(player, old, new)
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
		private const val FRAME = 1f / 60f

		@JvmStatic
		@BeforeAll
		fun initializeGdx() = GdxTestEnvironment.ensure()
	}
}
