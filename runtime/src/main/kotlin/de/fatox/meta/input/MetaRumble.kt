package de.fatox.meta.input

import com.badlogic.gdx.controllers.Controller
import com.badlogic.gdx.utils.Array

/** Short controller vibrations with one player-adjustable strength. Use on the render thread. */
object MetaRumble {
	private class Running(val controller: Controller) {
		var heavy = 0f
		var light = 0f
		var end = 0L
	}

	private val running = Array<Running>()

	/** Scales every pulse from 0 (off) to 1. */
	var strength: Float = 1f
		set(value) {
			field = value.coerceIn(0f, 1f)
		}

	/**
	 * Vibrates [controller] with its [heavy] and [light] motors, each from 0 to 1. A weaker pulse never cuts off a
	 * stronger one that is still running. Does nothing for a missing controller or one without rumble.
	 */
	fun pulse(controller: Controller?, heavy: Float, light: Float, milliseconds: Int) =
		pulse(controller, heavy, light, milliseconds, System.nanoTime())

	internal fun pulse(controller: Controller?, heavy: Float, light: Float, milliseconds: Int, now: Long) {
		val force = maxOf(heavy, light)
		if (controller == null || strength <= 0f || force <= 0f || milliseconds <= 0) return
		var current: Running? = null
		for (i in running.size - 1 downTo 0) {
			val entry = running[i]
			if (entry.controller === controller) current = entry
			// Dropping finished pulses also lets go of disconnected controllers.
			else if (now - entry.end >= 0) running.removeIndex(i)
		}
		val end = now + milliseconds * 1_000_000L
		// Several equal events in one frame, such as a wide explosion, need only one call to the hardware.
		if (current != null && now - current.end < 0 &&
			(force < maxOf(current.heavy, current.light) ||
				(heavy == current.heavy && light == current.light && end - current.end <= 0))
		) return
		if (!controller.canVibrate()) return
		if (controller is MetaGamepad) controller.rumble(heavy * strength, light * strength, milliseconds)
		else controller.startVibration(milliseconds, force * strength)
		if (current == null) current = Running(controller).also(running::add)
		current.heavy = heavy
		current.light = light
		current.end = end
	}
}
