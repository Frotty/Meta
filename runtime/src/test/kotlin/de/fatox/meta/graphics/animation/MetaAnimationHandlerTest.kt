package de.fatox.meta.graphics.animation

import com.badlogic.gdx.graphics.g2d.Animation
import com.badlogic.gdx.graphics.g2d.TextureRegion
import com.badlogic.gdx.utils.Array
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Test

class MetaAnimationHandlerTest {
	@Test
	fun `queued animations preserve order and skip duplicates already waiting`() {
		val initial = animation().apply { playMode = Animation.PlayMode.REVERSED }
		val first = animation()
		val second = animation()
		val handler = MetaAnimationHandler(initial)
		handler.playDefault()
		handler.queue(first)
		handler.queue(second)
		handler.queue(first)

		handler.update(0.125f)
		assertSame(first, handler.currentAnimation)
		handler.update(0.125f)
		assertSame(second, handler.currentAnimation)
		assertFalse(handler.isQueueNotEmpty())
		assertEquals(0.05f, handler.stateTime, 0.00001f)
	}

	@Test
	fun `immediate play and reset discard queued presentation state`() {
		val default = animation()
		val transition = animation()
		val handler = MetaAnimationHandler(default)

		handler.queue(transition)
		handler.play(default)
		assertFalse(handler.isQueueNotEmpty())

		handler.queue(transition)
		handler.reset()
		assertFalse(handler.isQueueNotEmpty())
	}

	private fun animation(): Animation<TextureRegion> =
		Animation(0.1f, Array.with(TextureRegion()))
}
