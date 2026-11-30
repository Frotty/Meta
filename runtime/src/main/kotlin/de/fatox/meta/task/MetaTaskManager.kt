package de.fatox.meta.task

import com.badlogic.gdx.utils.Array
import de.fatox.meta.reactive.BooleanSignal
import de.fatox.meta.reactive.ReactiveValue
import de.fatox.meta.reactive.batch
import de.fatox.meta.reactive.booleanSignal

class MetaTaskManager {
	private val taskHistoryStack = Array<MetaTask>()
	private var currentIndex = -1

	/** Reactive history availability for menus, toolbar buttons, and keyboard action state. */
	val canUndo: ReactiveValue<Boolean>
		field: BooleanSignal = booleanSignal(false)
	val canRedo: ReactiveValue<Boolean>
		field: BooleanSignal = booleanSignal(false)

	fun runTask(metaTask: MetaTask) {
		metaTask.run()
		if (currentIndex < taskHistoryStack.size - 1) {
			taskHistoryStack.setSize(currentIndex + 1)
		}
		taskHistoryStack.add(metaTask)
		currentIndex = taskHistoryStack.size - 1
		updateAvailability()
	}

	fun undoLastTask() {
		if (taskHistoryStack.size > 0 && currentIndex >= 0) {
			taskHistoryStack[currentIndex].undo()
			currentIndex--
			updateAvailability()
		}
	}

	fun redoNextTask() {
		if (currentIndex < taskHistoryStack.size - 1) {
			val nextIndex = currentIndex + 1
			taskHistoryStack[nextIndex].run()
			currentIndex = nextIndex
			updateAvailability()
		}
	}

	fun reset() {
		taskHistoryStack.clear()
		currentIndex = -1
		updateAvailability()
	}

	private fun updateAvailability() {
		batch {
			canUndo.booleanValue = currentIndex >= 0
			canRedo.booleanValue = currentIndex < taskHistoryStack.size - 1
		}
	}
}
