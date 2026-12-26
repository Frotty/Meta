package de.fatox.meta.sound

import com.badlogic.gdx.Gdx
import com.badlogic.gdx.files.FileHandle
import com.badlogic.gdx.graphics.g2d.SpriteBatch
import com.badlogic.gdx.graphics.glutils.ShapeRenderer
import com.badlogic.gdx.math.MathUtils
import com.badlogic.gdx.math.Vector2
import com.badlogic.gdx.utils.Array
import com.badlogic.gdx.utils.ObjectMap
import com.badlogic.gdx.utils.TimeUtils
import de.fatox.meta.api.AssetProvider
import de.fatox.meta.api.SoundHandler
import de.fatox.meta.api.extensions.forEachEntryReentrant
import de.fatox.meta.api.extensions.getOrPut
import de.fatox.meta.api.model.MetaAudioVideoState
import de.fatox.meta.injection.MetaInject.Companion.lazyInject
import kotlin.math.sqrt

class MetaSoundPlayer {
	private class Playback(maxInstances: Int) {
		val handles = Array<MetaSoundHandle>(maxInstances)
		// A short clip can finish before the repeat cooldown expires.
		var lastOneShotAt = 0L
	}

	private val soundDefinitions = ObjectMap<String, MetaSoundDefinition>()
	private val playingHandles = ObjectMap<MetaSoundDefinition, Playback>()
	private val dynamicHandles = Array<MetaSoundHandle>()

	private val metaAssetProvider: AssetProvider by lazyInject()
	private val shapeRenderer: ShapeRenderer by lazyInject()
	private val spriteBatch: SpriteBatch by lazyInject()

	var soundsSilenced = false

	/**
	 * Plays a sound, optionally positional (with [listenerPos] and [soundPos]).
	 * [minimumPause] is in milliseconds.
	 */
	fun playSound(
		soundDefinition: MetaSoundDefinition?,
		listenerPos: Vector2? = null,
		minimumPause: Float = soundDefinition?.minimumPauseMs ?: 0f,
		soundPos: Vector2 = Vector2.Zero
	): MetaSoundHandle? {
		if (soundDefinition == null || soundsSilenced) return null

		val audioVideoData = MetaAudioVideoState.state.value
		val volume = audioVideoData.masterVolume * audioVideoData.soundVolume
		if (volume <= 0f) return null

		val normalizedDistance = if (listenerPos != null) {
			val distance2 = listenerPos.dst2(soundPos)
			if (soundDefinition.audibleRange2 <= 0f) {
				if (distance2 > 0f) return null
				0f
			} else {
				if (distance2 > soundDefinition.audibleRange2) return null
				sqrt(distance2 / soundDefinition.audibleRange2).coerceIn(0f, 1f)
			}
		} else {
			0f
		}

		if (listenerPos != null) {
			val initialVolume = soundDefinition.volume * volume * MetaSoundFalloff.gain(
				normalizedDistance,
				soundDefinition.attenuation,
				soundDefinition.distantVolume,
			)
			if (initialVolume <= 0f) return null
		}

		val playback = playingHandles.getOrPut(soundDefinition) { Playback(soundDefinition.maxInstances) }
		val handleList = playback.handles
		cleanupHandles(handleList)

		// Pending starts also reserve their slot. Failed and cancelled starts leave no cooldown.
		if (minimumPause > 0f && (handleList.size > 0 || playback.lastOneShotAt != 0L)) {
			val latestRequest = if (handleList.size > 0) handleList.peek().startTime else 0L
			val lastPlayTime = maxOf(latestRequest, playback.lastOneShotAt)
			val cooldown = MetaSoundPlaybackPolicy.cooldownMs(
				minimumPause,
				normalizedDistance,
				soundDefinition.distantCooldownMultiplier,
			)
			if (cooldown > 0f && TimeUtils.timeSinceMillis(lastPlayTime) < cooldown) {
				return null
			}
		}

		if (handleList.size >= soundDefinition.maxInstances) {
			if (listenerPos == null || handleList.size == 0) return null
			var furthest = handleList[0]
			for (i in 1 until handleList.size) {
				val handle = handleList[i]
				if (handle.soundPos.dst2(listenerPos) > furthest.soundPos.dst2(listenerPos)) furthest = handle
			}
			stopSound(furthest, fadeOut = true)
			handleList.removeValue(furthest, true)
		}

		if (soundDefinition.sound === UninitializedSound) {
			soundDefinition.sound = Gdx.audio.newSound(
				metaAssetProvider.getResource(
					soundDefinition.soundName,
					FileHandle::class.java
				)
			)
		}

		val soundHandle = MetaSoundHandle(soundDefinition)
		soundHandle.soundPos = soundPos
		soundHandle.updatesPosition = listenerPos != null
		val sound = soundDefinition.sound

		Gdx.app.postRunnable {
			// stopSound/stopAllSounds may have run between playSound and this deferred start;
			// never start playback on a handle that was already stopped (would leak an untracked loop).
			if (soundHandle.isDone) return@postRunnable
			if (soundsSilenced) {
				soundHandle.setDone()
				return@postRunnable
			}
			// Read the mixer again at playback time in case the volume changed after admission.
			val initialVolume = if (listenerPos != null) {
				soundHandle.calcVolume(listenerPos)
			} else {
				val settings = MetaAudioVideoState.state.value
				soundDefinition.volume * settings.masterVolume * settings.soundVolume
			}
			if (initialVolume <= 0f) {
				soundHandle.setDone()
				return@postRunnable
			}
			val pan = if (listenerPos == null) 0f else soundHandle.calcPan(listenerPos)
			val pitch = if (listenerPos == null) 1f else {
				val pitchRange = soundDefinition.randomPitchRange.coerceAtLeast(0f)
				1f + MathUtils.random(-pitchRange, pitchRange)
			}
			val id = if (soundHandle.loops) sound.loop(initialVolume, pitch, pan) else sound.play(initialVolume, pitch, pan)
			soundHandle.setPlayback(sound, id, initialVolume, pan)
			if (listenerPos != null) {
				if (MetaSoundMuffling.strength > 0f) soundHandle.updateMuffling(soundHandler, listenerPos)
				dynamicHandles.add(soundHandle)
			} else if (MetaSoundMuffling.strength > 0f && id != -1L) {
				// The recycled source may still carry the muffling of a distant sound that just ended.
				soundHandler.muffle(sound, id, 0f)
			}
			if (!soundHandle.loops && soundHandle.isPlaying) playback.lastOneShotAt = soundHandle.playbackStartedAt
		}
		handleList.add(soundHandle)
		return soundHandle
	}

	/**
	 * Removes finished or invalid handles from a handle list.
	 */
	private fun cleanupHandles(handleList: Array<MetaSoundHandle>) {
		for (i in handleList.size - 1 downTo 0) {
			val soundHandle = handleList[i]
			// Keep pending starts and loops reachable by stopAllSounds.
			if (soundHandle.isDone || soundHandle.playbackElapsed) {
				handleList.removeIndex(i)
			}
		}
	}

	/**
	 * Convenience method to play a sound by file path.
	 */
	fun playSound(
		path: String,
		listenerPosition: Vector2? = null,
		soundPosition: Vector2 = Vector2.Zero
	): MetaSoundHandle? {
		val definition = soundDefinitions.getOrPut(path) { MetaSoundDefinition(path) }
		return playSound(definition, listenerPosition, soundPos = soundPosition)
	}

	/**
	 * Update dynamic (positional) sounds each frame.
	 */
	fun updateDynamicSounds(listenerPos: Vector2, delta: Float) {
		var handler: SoundHandler? = null
		for (i in dynamicHandles.size - 1 downTo 0) {
			val soundHandle = dynamicHandles[i]
			soundHandle.calcVolAndPan(listenerPos, delta)
			if (soundHandle.isDone) {
				dynamicHandles.removeIndex(i)
			} else if (MetaSoundMuffling.strength > 0f || soundHandle.muffled) {
				val active = handler ?: soundHandler.also { handler = it }
				soundHandle.updateMuffling(active, listenerPos)
			}
		}
	}

	/**
	 * Debug-renders all dynamic sound instances.
	 */
	fun debugRender() {
		shapeRenderer.begin(ShapeRenderer.ShapeType.Line)
		shapeRenderer.projectionMatrix = spriteBatch.projectionMatrix
		shapeRenderer.transformMatrix = spriteBatch.transformMatrix
		for (index in 0 until dynamicHandles.size) {
			dynamicHandles[index].debugRender()
		}
		shapeRenderer.end()
	}

	/**
	 * Stops a sound handle. Positional handles can fade through [updateDynamicSounds].
	 */
	fun stopSound(soundHandle: MetaSoundHandle?, fadeOut: Boolean = true) {
		if (soundHandle != null && !soundHandle.isDone) {
			if (fadeOut) soundHandle.beginFadeOut() else soundHandle.stopImmediately()
		}
	}

	/**
	 * Stops all active sounds immediately and cancels pending starts.
	 */
	fun stopAllSounds() {
		stopAllSoundSources()
		playingHandles.forEachEntryReentrant { _, playback ->
			val soundHandles = playback.handles
			for (i in soundHandles.size - 1 downTo 0) {
				stopSound(soundHandles[i], false)
			}
			soundHandles.clear()
			playback.lastOneShotAt = 0L
		}
		// Dynamic handles may have been evicted from playingHandles but still be playing; stop them too.
		// stopSound is idempotent, so handles present in both collections are stopped only once.
		for (i in dynamicHandles.size - 1 downTo 0) {
			stopSound(dynamicHandles[i], false)
		}
		dynamicHandles.clear()
	}

}

/** Allocation-free policy kept separate so playback admission can be tested without an audio backend. */
internal object MetaSoundPlaybackPolicy {
	fun cooldownMs(baseMs: Float, normalizedDistance: Float, distantMultiplier: Float): Float {
		val base = baseMs.coerceAtLeast(0f)
		if (base == 0f) return 0f
		val distance = normalizedDistance.coerceIn(0f, 1f)
		val farMultiplier = distantMultiplier.coerceAtLeast(1f)
		return base * (1f + (farMultiplier - 1f) * distance * distance)
	}
}
