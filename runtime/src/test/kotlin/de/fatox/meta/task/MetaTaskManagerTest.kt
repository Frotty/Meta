package de.fatox.meta.task

import de.fatox.meta.reactive.signal
import de.fatox.meta.reactive.subscribe
import org.junit.jupiter.api.TestInstance
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@TestInstance(TestInstance.Lifecycle.PER_METHOD)
internal class MetaTaskManagerTest {
	private val taskManager: MetaTaskManager = MetaTaskManager()
	private val state: MutableList<String> = mutableListOf()

	@Test
	fun `throwing model subscribers cannot separate an edit from its history`() {
		val edited = signal(false)
		val task = object : MetaTask("toggle") {
			override fun execute() { edited.value = true }
			override fun undo() { edited.value = false }
		}
		val subscription = edited.subscribe {
			assertEquals(edited.peek(), taskManager.canUndo.value)
			assertEquals(!edited.peek(), taskManager.canRedo.value)
			error("view failed")
		}
		try {
			assertFailsWith<IllegalStateException> { taskManager.runTask(task) }
			assertTrue(edited.value)
			assertFailsWith<IllegalStateException> { taskManager.undoLastTask() }
			assertFalse(edited.value)
			assertFailsWith<IllegalStateException> { taskManager.redoNextTask() }
			assertTrue(edited.value)
		} finally {
			subscription.dispose()
		}
		taskManager.undoLastTask()
		assertFalse(edited.value)
	}

	@Test
	fun `execute 1 Task successfully`() {
		assertEquals(emptyList(), state)

		taskManager.runTask(AddStringTask(state, "value_00"))
		assertEquals(listOf("value_00"), state)
	}

	@Test
	fun `execute then undo 1 Task successfully`() {
		assertEquals(emptyList(), state)

		taskManager.runTask(AddStringTask(state, "value_00"))
		taskManager.undoLastTask()
		assertEquals(emptyList(), state)
	}

	@Test
	fun `execute then undo then redo 1 Task successfully`() {
		assertEquals(emptyList(), state)

		taskManager.runTask(AddStringTask(state, "value_00"))
		taskManager.undoLastTask()
		taskManager.redoNextTask()
		assertEquals(listOf("value_00"), state)
	}

	@Test
	fun `failed redo can be retried without losing its history entry`() {
		var fail = false
		val task = object : MetaTask("Retryable task") {
			override fun execute() {
				check(!fail)
				state.add("value")
			}

			override fun undo() {
				state.removeLast()
			}
		}
		taskManager.runTask(task)
		taskManager.undoLastTask()

		fail = true
		assertFailsWith<IllegalStateException> { taskManager.redoNextTask() }
		assertTrue(taskManager.canRedo.value)
		assertFalse(taskManager.canUndo.value)
		assertEquals(emptyList(), state)

		fail = false
		taskManager.redoNextTask()
		assertEquals(listOf("value"), state)
		assertFalse(taskManager.canRedo.value)
		assertTrue(taskManager.canUndo.value)
	}

	@Test
	fun `undoLastTask can be execute any number of times then redoNextTask still works successfully`() {
		assertEquals(emptyList(), state)

		repeat(5) { taskManager.runTask(AddStringTask(state, "value_0$it")) }
		repeat(10) { taskManager.undoLastTask() }
		taskManager.redoNextTask()
		assertEquals(listOf("value_00"), state)
	}

	@Test
	fun `undoLastTask can be executed without any tasks successfully`() {
		assertEquals(emptyList(), state)

		repeat(10) { taskManager.undoLastTask() }
		assertEquals(emptyList(), state)
	}

	@Test
	fun `redoNextTask can be executed without any tasks successfully`() {
		assertEquals(emptyList(), state)

		repeat(10) { taskManager.redoNextTask() }
		assertEquals(emptyList(), state)
	}

	@Test
	fun `run 10 Tasks then undo 4 then redo 3 successfully`() {
		assertEquals(emptyList(), state)

		repeat(10) { taskManager.runTask(AddStringTask(state, "value_0$it")) }
		assertEquals(List(10) { "value_0$it" }, state)
		repeat(4) { taskManager.undoLastTask() }
		assertEquals(List(6) { "value_0$it" }, state)
		repeat(3) { taskManager.redoNextTask() }
		assertEquals(List(9) { "value_0$it" }, state)
	}

	@Test
	fun `task before and after reset works successfully`() {
		assertEquals(emptyList(), state)

		taskManager.runTask(AddStringTask(state, "value_00"))
		assertEquals(List(1) { "value_0$it" }, state)
		taskManager.reset()
		taskManager.runTask(AddStringTask(state, "value_01"))
		assertEquals(List(2) { "value_0$it" }, state)
	}

	@Test
	fun `undo after reset does not work`() {
		assertEquals(emptyList(), state)

		taskManager.runTask(AddStringTask(state, "value_00"))
		assertEquals(List(1) { "value_0$it" }, state)
		taskManager.reset()
		taskManager.undoLastTask()
		assertEquals(List(1) { "value_0$it" }, state)
	}

	@Test
	fun `runTask clears redo future successfully`() {
		assertEquals(emptyList(), state)

		repeat(10) { taskManager.runTask(AddStringTask(state, "value_0$it")) }
		assertEquals(List(10) { "value_0$it" }, state)
		taskManager.undoLastTask()
		assertEquals(List(9) { "value_0$it" }, state)
		taskManager.runTask(AddStringTask(state, "value_0X"))
		assertEquals(MutableList(9) { "value_0$it" }.also { it.add("value_0X") }, state)
		taskManager.redoNextTask()
		assertEquals(MutableList(9) { "value_0$it" }.also { it.add("value_0X") }, state)
	}

	@Test
	fun `history availability follows run undo redo and reset`() {
		assertFalse(taskManager.canUndo.value)
		assertFalse(taskManager.canRedo.value)

		taskManager.runTask(AddStringTask(state, "value_00"))
		assertTrue(taskManager.canUndo.value)
		assertFalse(taskManager.canRedo.value)

		taskManager.undoLastTask()
		assertFalse(taskManager.canUndo.value)
		assertTrue(taskManager.canRedo.value)

		taskManager.redoNextTask()
		assertTrue(taskManager.canUndo.value)
		assertFalse(taskManager.canRedo.value)

		taskManager.reset()
		assertFalse(taskManager.canUndo.value)
		assertFalse(taskManager.canRedo.value)
	}

	@Test
	fun `running after undo clears reactive redo availability`() {
		taskManager.runTask(AddStringTask(state, "value_00"))
		taskManager.undoLastTask()
		assertTrue(taskManager.canRedo.value)

		taskManager.runTask(AddStringTask(state, "value_01"))
		assertTrue(taskManager.canUndo.value)
		assertFalse(taskManager.canRedo.value)
	}

}

private class AddStringTask(private val state: MutableList<String>, private val newValue: String) :
	MetaTask("AddStringTask") {

	override fun execute() {
		state.add(newValue)
	}

	override fun undo() {
		state.removeLast()
	}
}
