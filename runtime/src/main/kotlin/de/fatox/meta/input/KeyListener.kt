package de.fatox.meta.input

import com.badlogic.gdx.utils.Timer
import com.badlogic.gdx.utils.Timer.Task

abstract class KeyListener {
	var requiredLengthMillis: Long = 0
	internal var task: Task? = null

	abstract fun onEvent()

	open fun onDown() {
		if (requiredLengthMillis > 0) scheduleRepeat()
	}

	open fun onUp() {
		cancelRepeat()
		if (requiredLengthMillis <= 0) {
			onEvent()
		}
	}

	fun resetDelay() {
		if (task != null) scheduleRepeat()
	}

	private fun scheduleRepeat() {
		cancelRepeat()
		if (requiredLengthMillis <= 0) return
		val next = object : Task() {
			override fun run() {
				// A cancelled callback may already be in the timer's render-thread batch.
				if (task !== this) return
				Timer.schedule(this, requiredLengthMillis / 1000f)
				onEvent()
			}
		}
		task = next
		Timer.schedule(next, requiredLengthMillis / 1000f)
	}

	internal fun cancelRepeat() {
		val pending = task
		task = null
		pending?.cancel()
	}
}
