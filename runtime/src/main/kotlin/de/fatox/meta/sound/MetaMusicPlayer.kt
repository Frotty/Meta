package de.fatox.meta.sound

import com.badlogic.gdx.Gdx
import com.badlogic.gdx.audio.Music
import com.badlogic.gdx.utils.Array
import com.badlogic.gdx.utils.Disposable
import com.badlogic.gdx.utils.GdxRuntimeException
import com.badlogic.gdx.utils.ObjectMap
import com.badlogic.gdx.utils.Timer
import com.badlogic.gdx.utils.Timer.Task
import de.fatox.meta.api.AssetProvider
import de.fatox.meta.api.extensions.MetaLoggerFactory
import de.fatox.meta.api.extensions.error
import de.fatox.meta.api.get
import de.fatox.meta.api.isLoaded
import de.fatox.meta.api.load
import de.fatox.meta.api.model.MetaAudioVideoState
import de.fatox.meta.injection.MetaInject.Companion.lazyInject
import org.slf4j.Logger
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.PI
import kotlin.math.sin

object UninitializedMusic : Music {
	override fun dispose(): Unit = Unit

	override fun play(): Unit = Unit

	override fun pause(): Unit = Unit

	override fun stop(): Unit = Unit

	override fun isPlaying(): Boolean = false

	override fun setLooping(isLooping: Boolean): Unit = Unit

	override fun isLooping(): Boolean = false

	override fun setVolume(volume: Float): Unit = Unit

	override fun getVolume(): Float = 0f

	override fun setPan(pan: Float, volume: Float): Unit = Unit

	override fun setPosition(position: Float): Unit = Unit

	override fun getPosition(): Float = 0f

	override fun setOnCompletionListener(listener: Music.OnCompletionListener?): Unit = Unit
}

private val log: Logger = MetaLoggerFactory.logger {}
private const val MAX_CONSECUTIVE_FAILURES = 10
private const val POLL_SECONDS = 0.1f
private const val START_SECONDS = 0.5f
private const val CROSSFADE_SECONDS = 1f
private const val STOP_SECONDS = 0.5f
private const val SILENCE_SECONDS = 0.15f

/** Keeps two unrelated tracks at a constant combined power while one replaces the other. */
private fun fadeGain(progress: Float): Float = if (progress >= 1f) 1f else sin(progress * PI.toFloat() / 2f)

/**
 * Plays one track at a time and overlaps the old and new track when they change.
 *
 * Polls ten times a second. While a volume is moving it updates every frame instead, so fades have no audible steps.
 */
class MetaMusicPlayer : Disposable {
	private class FadingOut(val music: Music, var progress: Float, val seconds: Float)

	private val assetProvider: AssetProvider by lazyInject()
	private var consecutiveFailureCount = 0

	private val updatePosted = AtomicBoolean()
	private var lastUpdate = System.nanoTime()
	private val frameUpdate = Runnable {
		updatePosted.set(false)
		val now = System.nanoTime()
		// A long frame must not skip a fade.
		val seconds = ((now - lastUpdate) / 1e9f).coerceIn(0f, POLL_SECONDS)
		lastUpdate = now
		try {
			update(seconds)
			consecutiveFailureCount = 0
			if (isFading()) postUpdate()
		} catch (e: GdxRuntimeException) {
			updateFailed(e)
		}
	}
	private val task: Task = object : Task() {
		override fun run() = postUpdate()
	}
	private val fadingOut = Array<FadingOut>()
	/** Fade position of [currentMusic] from silent (0) to full (1). */
	private var fadeIn = 1f
	private var fadeInSeconds = START_SECONDS
	/** Moves to 0 while silenced and back to 1 afterwards. */
	private var output = 1f
	private var focusSilenced = false
	private var musicEnabled = true
	private var currentMusic: Music = UninitializedMusic
	private var nextMusic: Music = UninitializedMusic
	private var selectedMusicPath: String? = null
	private var selectedMusicQueued = false
	private val allPool = Array<String>()
	private val activePool = Array<String>()
	private val musicCache = ObjectMap<String, Music>()
	private val timer = Timer()
	var random = false

	fun start() {
		if (!task.isScheduled) {
			consecutiveFailureCount = 0
			timer.scheduleTask(task, 0f, POLL_SECONDS)
		}
	}

	/** Called from the timer thread and the render thread. At most one update is waiting at a time. */
	private fun postUpdate() {
		if (updatePosted.compareAndSet(false, true)) Gdx.app.postRunnable(frameUpdate)
	}

	private fun updateFailed(e: GdxRuntimeException) {
		consecutiveFailureCount++
		val currentKey = selectedMusicPath ?: musicCache.findKey(currentMusic, true)
		discardSelectedTrack()
		log.error(e) { "Failed to update music '$currentKey' ($consecutiveFailureCount/$MAX_CONSECUTIVE_FAILURES)" }
		if (consecutiveFailureCount >= MAX_CONSECUTIVE_FAILURES) task.cancel()
	}

	internal fun update(seconds: Float) {
		advanceFades(seconds)
		if (!musicEnabled || focusSilenced) return
		if (nextMusic === UninitializedMusic && !currentMusic.isPlaying) nextFromPool()
		if (nextMusic !== UninitializedMusic) startMusic(nextMusic)
	}

	private fun isFading(): Boolean = fadingOut.size > 0 || output != outputTarget() ||
		(currentMusic !== UninitializedMusic && fadeIn < 1f)

	private fun outputTarget(): Float = if (focusSilenced) 0f else 1f

	private fun beginFade() {
		lastUpdate = System.nanoTime()
		postUpdate()
	}

	private fun advanceFades(seconds: Float) {
		val step = seconds / SILENCE_SECONDS
		output = if (focusSilenced) (output - step).coerceAtLeast(0f) else (output + step).coerceAtMost(1f)
		fadeIn = (fadeIn + seconds / fadeInSeconds).coerceAtMost(1f)
		for (i in fadingOut.size - 1 downTo 0) {
			val fade = fadingOut[i]
			fade.progress -= seconds / fade.seconds
			if (fade.progress <= 0f || output <= 0f || !fade.music.isPlaying) {
				fade.music.stop()
				fadingOut.removeIndex(i)
			}
		}
		applyMusicGain()
	}

	private fun applyMusicGain() {
		val settings = MetaAudioVideoState.state.value
		val volume = output * settings.masterVolume * settings.musicVolume
		setVolume(currentMusic, fadeGain(fadeIn) * volume)
		for (i in 0 until fadingOut.size) setVolume(fadingOut[i].music, fadeGain(fadingOut[i].progress) * volume)
	}

	private fun setVolume(music: Music, volume: Float) {
		if (music.volume != volume) music.volume = volume
	}

	/** Lets the current track fade out on its own. The caller replaces [currentMusic]. */
	private fun releaseCurrent(seconds: Float) {
		if (currentMusic.isPlaying && fadeIn > 0f && output > 0f) {
			fadingOut.add(FadingOut(currentMusic, fadeIn, seconds))
		} else {
			currentMusic.stop()
		}
	}

	/** With [now] the track starts at once, otherwise on the next update. Both overlap the track they replace. */
	fun playMusic(musicPath: String, now: Boolean = false) {
		if (!musicEnabled) return
		val music = getMusic(musicPath)
		if (now || !currentMusic.isPlaying) {
			startMusic(music)
		} else {
			nextMusic = music
		}
	}

	private fun startMusic(music: Music) {
		nextMusic = UninitializedMusic
		// Restarting the current track cannot overlap: a track is a single stream.
		if (music === currentMusic) currentMusic.stop() else releaseCurrent(CROSSFADE_SECONDS)
		currentMusic = music
		fadeIn = 0f
		for (i in fadingOut.size - 1 downTo 0) {
			if (fadingOut[i].music !== music) continue
			// The track is still fading out, so bring it back from there.
			fadeIn = fadingOut.removeIndex(i).progress
		}
		fadeInSeconds = if (fadingOut.size > 0) CROSSFADE_SECONDS else START_SECONDS
		applyMusicGain()
		if (!music.isPlaying) music.play()
		beginFade()
	}

	private fun getMusic(musicPath: String): Music {
		if (!musicCache.containsKey(musicPath)) {
			musicCache.put(musicPath, assetProvider[musicPath])
		}
		return musicCache.get(musicPath)
	}

	fun addMusicToPool(musicName: String) {
		allPool.add(musicName)
	}

	internal fun nextFromPool() {
		if (activePool.size == 0 && allPool.size > 0) {
			activePool.addAll(allPool)
		}
		if (activePool.size <= 0) return
		val musicPath = selectedMusicPath ?: run {
			if (random) activePool.shuffle()
			activePool.peek().also { selectedMusicPath = it }
		}
		if (!assetProvider.isLoaded<Music>(musicPath)) {
			if (!selectedMusicQueued) {
				assetProvider.load<Music>(musicPath)
				selectedMusicQueued = true
			}
			assetProvider.update(MUSIC_LOAD_BUDGET_MS)
			if (!assetProvider.isLoaded<Music>(musicPath)) return
		}
		val music = getMusic(musicPath)
		activePool.removeValue(musicPath, false)
		selectedMusicPath = null
		selectedMusicQueued = false
		if (currentMusic === UninitializedMusic) {
			startMusic(music)
		} else {
			nextMusic = music
		}
	}

	fun clearPools() {
		allPool.clear()
		activePool.clear()
		selectedMusicPath = null
		selectedMusicQueued = false
	}

	fun isMusicEnabled(): Boolean {
		return musicEnabled
	}

	fun setMusicEnabled(musicEnabled: Boolean) {
		this.musicEnabled = musicEnabled
		if (!musicEnabled) {
			fadeOutCurrent(STOP_SECONDS)
		}
	}

	/** Ends the current track. While music is enabled, the next track from the pool overlaps it. */
	fun stopMusic() = fadeOutCurrent(CROSSFADE_SECONDS)

	private fun fadeOutCurrent(seconds: Float) {
		nextMusic = UninitializedMusic
		releaseCurrent(seconds)
		currentMusic = UninitializedMusic
		beginFade()
	}

	fun silenceMusic(musicEnabled: Boolean) {
		val silenced = !musicEnabled
		if (focusSilenced == silenced) return
		focusSilenced = silenced
		beginFade()
		if (silenced) task.cancel() else start()
	}

	internal fun discardSelectedTrack() {
		val musicPath = selectedMusicPath ?: return
		activePool.removeValue(musicPath, false)
		allPool.removeValue(musicPath, false)
		selectedMusicPath = null
		selectedMusicQueued = false
	}

	val isMusicPlaying: Boolean get() = currentMusic !== UninitializedMusic && currentMusic.isPlaying

	override fun dispose() {
		task.cancel()
		// The asset provider owns the loaded tracks. Stop playback before dropping the player's references.
		currentMusic.stop()
		for (i in 0 until fadingOut.size) fadingOut[i].music.stop()
		fadingOut.clear()
		musicCache.clear()
		activePool.clear()
		allPool.clear()
		selectedMusicPath = null
		selectedMusicQueued = false
		currentMusic = UninitializedMusic
		nextMusic = UninitializedMusic
	}
}

private const val MUSIC_LOAD_BUDGET_MS = 1
