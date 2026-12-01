package de.fatox.meta.input

import com.badlogic.gdx.Input
import com.badlogic.gdx.scenes.scene2d.Actor
import com.badlogic.gdx.scenes.scene2d.InputEvent
import com.badlogic.gdx.scenes.scene2d.InputListener
import de.fatox.meta.test.GdxTestEnvironment
import de.fatox.meta.test.MetaHeadlessUi
import de.fatox.meta.test.toastStage
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals

class MetaInputTest {
	private lateinit var input: MetaInput

	@BeforeTest
	fun setUp() {
		GdxTestEnvironment.ensure()
		input = MetaInput()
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
