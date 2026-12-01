package de.fatox.meta.graphics.animation

import com.badlogic.gdx.graphics.g2d.Animation
import com.badlogic.gdx.graphics.g2d.Animation.PlayMode
import com.badlogic.gdx.graphics.g2d.TextureRegion
import com.badlogic.gdx.math.MathUtils
import com.badlogic.gdx.utils.Array
import de.fatox.meta.api.AnimationHandler

class MetaAnimationHandler(
	private val defaultAnimation: Animation<TextureRegion>,
	startingQueueSize: Int = 2,
	private val startingStateTime: Float = 0f,
	override var stateTime: Float = startingStateTime,
) : AnimationHandler {
	/** The animation queue filled by [queue]. */
	private val animationQueue: Array<Animation<TextureRegion>> = Array(startingQueueSize)

	override var currentAnimation: Animation<TextureRegion> = defaultAnimation
		private set

	override var isPlaying: Boolean = false
		private set

	override fun playDefault() {
		animationQueue.clear()
		stateTime = 0f
		currentAnimation = defaultAnimation
		isPlaying = true
	}

	override fun play(animation: Animation<TextureRegion>) {
		animationQueue.clear()
		stateTime = 0f
		currentAnimation = animation
		isPlaying = true
	}

	override fun queue(animation: Animation<TextureRegion>) {
		if (!animationQueue.contains(animation, true)) {
			animationQueue.add(animation)
		}
	}

	override fun update(delta: Float) {
		if (!isPlaying) return

		stateTime += delta
		while (currentAnimation.playMode == PlayMode.NORMAL || currentAnimation.playMode == PlayMode.REVERSED) {
			val duration = currentAnimation.animationDuration
			if (stateTime < duration) return
			if (animationQueue.isEmpty) {
				stateTime = duration
				isPlaying = false
				return
			}
			stateTime -= duration
			currentAnimation = animationQueue.removeIndex(0)
		}
	}

	override fun randomizeStateTime() {
		stateTime = MathUtils.random(0f, currentAnimation.animationDuration)
	}

	override fun pause() {
		isPlaying = false
	}

	override fun reset() {
		isPlaying = false
		stateTime = startingStateTime
		animationQueue.clear()
		currentAnimation = defaultAnimation
	}

	override fun isQueueEmpty(): Boolean = animationQueue.isEmpty

	override fun isQueueNotEmpty(): Boolean = animationQueue.notEmpty()
}
