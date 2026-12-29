package de.fatox.meta.input

import com.badlogic.gdx.Input
import com.badlogic.gdx.InputAdapter
import com.badlogic.gdx.scenes.scene2d.Actor
import com.badlogic.gdx.scenes.scene2d.InputEvent
import com.badlogic.gdx.scenes.scene2d.InputListener
import de.fatox.meta.test.GdxTestEnvironment
import de.fatox.meta.test.MetaHeadlessUi
import de.fatox.meta.test.toastStage
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class MetaInputTest {
	private lateinit var input: MetaInput

	@BeforeTest
	fun setUp() {
		GdxTestEnvironment.ensure()
		input = MetaInput()
	}

	@Test
	fun `external controller hosts still route and release keyboard input`() {
		val host = MetaInput.withExternalControllers()
		val events = mutableListOf<Int>()
		val handler = object : InputAdapter() {
			override fun keyDown(keycode: Int) = events.add(keycode)
			override fun keyUp(keycode: Int) = events.add(-keycode)
		}
		host.addScreenInputProcessor(handler)
		host.keyDown(Input.Keys.SPACE)
		host.keyUp(Input.Keys.SPACE)
		host.changeScreen()
		host.keyDown(Input.Keys.SPACE)
		assertEquals(listOf(Input.Keys.SPACE, -Input.Keys.SPACE), events)
	}

	@Test
	fun `a cancelled touch reaches stage listeners as a focus cancellation`() {
		MetaHeadlessUi.install()
		try {
			val stage = toastStage()
			input.addGlobalInputProcessor(stage)
			val releases = mutableListOf<Boolean>()
			val actor = Actor().also(stage::addActor)
			val listener = object : InputListener() {
				override fun touchUp(event: InputEvent, x: Float, y: Float, pointer: Int, button: Int) {
					releases.add(event.isTouchFocusCancel)
				}
			}
			stage.addTouchFocus(listener, actor, actor, 0, Input.Buttons.LEFT)
			input.touchCancelled(30, 30, 0, Input.Buttons.LEFT)
			input.touchUp(30, 30, 0, Input.Buttons.LEFT)
			assertEquals(listOf(true), releases)
		} finally {
			MetaHeadlessUi.dispose()
		}
	}

	@Test
	fun `screen changes and listener removal cancel pending key repeats`() {
		val events = ArrayList<String>()
		val screen = listener("screen", events)
		val global = listener("global", events)
		input.addScreenKeyListener(Input.Keys.A, 60_000L, screen)
		input.addGlobalKeyListener(Input.Keys.B, 60_000L, global)
		input.keyDown(Input.Keys.A)
		input.keyDown(Input.Keys.B)
		val screenTimer = assertNotNull(screen.task)
		val globalTimer = assertNotNull(global.task)
		try {
			input.changeScreen()
			input.removeGlobalKeyListener(Input.Keys.B, global)
			assertFalse(screenTimer.isScheduled)
			assertFalse(globalTimer.isScheduled)
			screenTimer.run() // The timer may already have copied a pending invocation to the render thread.
			globalTimer.run()
			assertEquals(emptyList(), events)
		} finally {
			screenTimer.cancel()
			globalTimer.cancel()
		}
	}

	@Test
	fun `screen changes during key down do not start old screen repeats`() {
		val events = ArrayList<String>()
		val switchScreen = object : KeyListener() {
			override fun onDown() = input.changeScreen()
			override fun onEvent() = Unit
		}
		val oldScreen = listener("old", events)
		input.addScreenKeyListener(Input.Keys.A, 0L, switchScreen)
		input.addScreenKeyListener(Input.Keys.A, 60_000L, oldScreen)

		try {
			input.keyDown(Input.Keys.A)
			assertNull(oldScreen.task)
		} finally {
			oldScreen.cancelRepeat()
		}
	}

	@Test
	fun `a screen switch during key release skips remaining old screen actions`() {
		val events = ArrayList<String>()
		input.addScreenKeyListener(Input.Keys.A, 0L, listener("switch", events) { input.changeScreen() })
		input.addScreenKeyListener(Input.Keys.A, 0L, listener("old", events))
		input.addGlobalKeyListener(Input.Keys.A, 0L, listener("global", events))
		input.keyDown(Input.Keys.A)
		input.keyUp(Input.Keys.A)
		assertEquals(listOf("switch", "global"), events)
	}

	@Test
	fun `key down cannot leave a repeat scheduled after self removal`() {
		val selfRemoving = object : KeyListener() {
			override fun onDown() {
				input.removeGlobalKeyListener(Input.Keys.A, this)
				super.onDown()
			}
			override fun onEvent() = Unit
		}
		input.addGlobalKeyListener(Input.Keys.A, 60_000L, selfRemoving)
		try {
			input.keyDown(Input.Keys.A)
			assertNull(selfRemoving.task)
		} finally {
			selfRemoving.cancelRepeat()
		}
	}

	@Test
	fun `an exclusive owner closing with an exception cannot leak the release to the screen`() {
		val events = ArrayList<String>()
		input.addScreenKeyListener(Input.Keys.ENTER, 0, listener("confirm", events))
		input.pushExclusiveProcessor(object : InputAdapter() {
			override fun keyDown(keycode: Int): Boolean {
				input.popExclusiveProcessor(this)
				error("binding save failed")
			}
		})
		assertFailsWith<IllegalStateException> { input.keyDown(Input.Keys.ENTER) }
		input.keyUp(Input.Keys.ENTER)
		assertEquals(emptyList(), events)
		input.keyDown(Input.Keys.ENTER)
		input.keyUp(Input.Keys.ENTER)
		assertEquals(listOf("confirm"), events)
	}

	@Test
	fun `a key released inside an exclusive grab stops repeating`() {
		val events = ArrayList<String>()
		val listener = listener("repeat", events)
		input.addScreenKeyListener(Input.Keys.A, 60_000L, listener)
		input.keyDown(Input.Keys.A)
		val pending = assertNotNull(listener.task)
		try {
			input.pushExclusiveProcessor(InputAdapter())
			input.keyUp(Input.Keys.A)
			assertFalse(pending.isScheduled)
			listener.resetDelay()
			assertFalse(pending.isScheduled)
		} finally {
			pending.cancel()
		}
	}

	@Test
	fun `key listener removal during release does not invalidate dispatch`() {
		val events = ArrayList<String>()
		lateinit var first: KeyListener
		first = listener("first", events) {
			input.removeScreenKeyListener(Input.Keys.ESCAPE, first)
		}
		input.addScreenKeyListener(Input.Keys.ESCAPE, 0L, first)
		input.addScreenKeyListener(Input.Keys.ESCAPE, 0L, listener("second", events))
		input.addScreenKeyListener(Input.Keys.ESCAPE, 0L, listener("third", events))

		input.keyDown(Input.Keys.ESCAPE)
		input.keyUp(Input.Keys.ESCAPE)

		assertEquals(listOf("first", "second", "third"), events)
	}

	private fun listener(name: String, events: MutableList<String>, beforeRecord: () -> Unit = {}) =
		object : KeyListener() {
			override fun onEvent() {
				beforeRecord()
				events.add(name)
			}
		}
}
