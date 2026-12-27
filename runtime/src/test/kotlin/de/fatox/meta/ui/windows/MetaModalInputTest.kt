package de.fatox.meta.ui.windows

import com.badlogic.gdx.Gdx
import com.badlogic.gdx.Input
import com.badlogic.gdx.files.FileHandle
import com.badlogic.gdx.graphics.g2d.Batch
import com.badlogic.gdx.graphics.g2d.TextureRegion
import com.badlogic.gdx.scenes.scene2d.InputEvent
import com.badlogic.gdx.scenes.scene2d.Stage
import com.badlogic.gdx.scenes.scene2d.ui.Image
import com.badlogic.gdx.utils.viewport.ScreenViewport
import de.fatox.meta.api.MetaInputProcessor
import de.fatox.meta.api.ui.UIManager
import de.fatox.meta.api.ui.WindowConfig
import de.fatox.meta.api.ui.register
import de.fatox.meta.api.ui.showDialog
import de.fatox.meta.assets.MetaData
import de.fatox.meta.injection.MetaInject
import de.fatox.meta.input.MetaControllerCaptureTest.FakeController
import de.fatox.meta.input.MetaControllerListener
import de.fatox.meta.input.MetaRebindCapture
import de.fatox.meta.reactive.subscribe
import de.fatox.meta.test.DispatchingInput
import de.fatox.meta.test.MetaHeadlessUi
import de.fatox.meta.ui.MetaToastManager
import de.fatox.meta.ui.MetaUiManager
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.io.TempDir
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import java.io.File
import kotlin.random.Random
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

internal class MetaModalInputTest {
	private class Prompt : MetaDialog("Prompt", false)
	private class FailingPrompt : MetaDialog("Failing", false) {
		override fun onHidden() = error("hide failed")

		override fun show() {
			super.show()
			error("show failed")
		}
	}

	private lateinit var ui: UIManager
	private lateinit var input: MetaInputProcessor
	private val controller = FakeController()

	@BeforeEach
	fun install(@TempDir temp: File) {
		lateinit var stage: Stage
		MetaHeadlessUi.install(input = { DispatchingInput() }, uiManager = { MetaUiManager() },
			toastManager = { MetaToastManager(stage) })
		stage = Stage(ScreenViewport())
		MetaHeadlessUi.own(stage)
		stage.viewport.update(1920, 1080, true)
		MetaInject.global {
			singleton { MetaData(FileHandle(temp)) }
			singleton {
				// The layout-only renderer skips addActor, so attach real actors in the factories.
				WindowConfig().apply {
					register("rebind", null) { MetaKeyRebindDialog().also(stage::addActor) }
					register("prompt", null) { Prompt().also(stage::addActor) }
					register("failing", null) { FailingPrompt().also(stage::addActor) }
				}
			}
		}
		input = MetaInject.inject()
		MetaControllerListener.metaInput = input
		ui = MetaInject.inject()
		Gdx.input = object : Input by Gdx.input {
			private var caught = true
			override fun isCursorCatched(): Boolean = caught
			override fun setCursorCatched(catchCursor: Boolean) { caught = catchCursor }
		}
	}

	@AfterTest
	fun dispose() {
		MetaControllerListener.disconnected(controller)
		MetaControllerListener.metaInput = null
		MetaHeadlessUi.dispose()
		MetaControllerListener.clearCaptures()
	}

	@Test
	fun `live backdrop tint multiplies the draw alpha while a transparent shield still blocks input`() {
		val prompt = ui.showDialog<Prompt>()
		val stage = prompt.stage
		val shield = assertIs<Image>(stage.hit(4f, 4f, true))
		assertEquals(1f, shield.color.a)
		stage.keyboardFocus = prompt.contentTable
		stage.scrollFocus = prompt.contentViewport

		var drawAlpha = -1f
		val batch = object : Batch by stage.batch {
			override fun draw(region: TextureRegion, x: Float, y: Float, width: Float, height: Float) {
				drawAlpha = color.a
			}
		}
		shield.draw(batch, 1f)
		val normalAlpha = drawAlpha
		assertTrue(normalAlpha in 0.01f..1f)
		prompt.backdropOpacity = 0.4f
		shield.draw(batch, 0.5f)
		assertEquals(normalAlpha * 0.4f * 0.5f, drawAlpha, 0.001f)

		prompt.backdropOpacity = 0f
		assertEquals(0f, shield.color.a)
		assertSame(shield, stage.hit(4f, 4f, true))
		val press = InputEvent().apply { type = InputEvent.Type.touchDown }
		shield.fire(press)
		assertTrue(press.isHandled)
		assertSame(prompt.contentTable, stage.keyboardFocus)
		assertSame(prompt.contentViewport, stage.scrollFocus)
		prompt.close()
	}

	@Test
	fun `only the visible backdrop owner controls dimming across stacked dialogs`() {
		val first = ui.showDialog<Prompt>()
		val stage = first.stage
		val shield = assertIs<Image>(stage.hit(4f, 4f, true))
		first.backdropOpacity = 0.3f
		val second = ui.showDialog<Prompt>()
		assertEquals(1f, shield.color.a)
		first.backdropOpacity = 0.6f
		assertEquals(1f, shield.color.a)
		second.backdropOpacity = 0.2f
		second.isVisible = false
		assertEquals(0.6f, shield.color.a)
		second.isVisible = true
		assertEquals(0.2f, shield.color.a)
		second.remove()
		val floating = ui.showDialog<Prompt>(showBackdrop = false)
		floating.backdropOpacity = 0f
		assertEquals(0.6f, shield.color.a)
		first.backdropOpacity = 1f
		assertEquals(1f, shield.color.a)
		assertSame(floating, stage.keyboardFocus)
		first.close()
		assertNull(shield.stage)
		floating.close()
	}

	@Test
	fun `mixed visibility removal and rebind sequences always follow the visible stack`() {
		val random = Random(837)
		val stack = mutableListOf<MetaDialog>()
		repeat(256) { step ->
			val action = if (stack.isEmpty()) 0 else random.nextInt(5)
			when (action) {
				0 -> stack.add(
					if (random.nextBoolean()) ui.showDialog<Prompt>(showBackdrop = random.nextBoolean())
					else ui.showDialog<MetaKeyRebindDialog>(showBackdrop = random.nextBoolean()),
				)
				1 -> stack.random(random).apply { isVisible = !isVisible }
				2 -> stack.removeAt(random.nextInt(stack.size)).remove()
				3 -> stack.removeAt(random.nextInt(stack.size)).close()
				else -> {
					val target = stack.lastOrNull { it.isVisible }
					input.keyDown(Input.Keys.T)
					input.keyUp(Input.Keys.T)
					if (target is MetaKeyRebindDialog) {
						assertEquals(Input.Keys.T, assertIs<MetaRebindCapture.Key>(target.captured.value).keycode)
						stack.remove(target)
					}
				}
			}
			val top = stack.lastOrNull { it.isVisible }
			val context = "step $step, action $action"
			assertEquals(stack.size, ui.currentlyActiveWindows.size, context)
			assertEquals(top == null, Gdx.input.isCursorCatched, context)
			assertEquals(top is MetaKeyRebindDialog, MetaControllerListener.capturing, context)
			assertEquals(top is MetaKeyRebindDialog, input.exclusiveProcessor != null, context)
			if (stack.isNotEmpty()) assertSame(top, stack.first().stage.keyboardFocus, context)
		}
	}

	@Test
	fun `hidden rebind relinquishes grabs focus cursor and backdrop until visible again`() {
		val rebind = ui.showDialog<MetaKeyRebindDialog>()
		val stage = rebind.stage
		val visibleCount = stage.actors.size
		rebind.isVisible = false
		assertNull(input.exclusiveProcessor)
		assertFalse(MetaControllerListener.capturing)
		assertTrue(Gdx.input.isCursorCatched)
		assertNull(stage.keyboardFocus)
		assertNull(stage.scrollFocus)
		assertEquals(visibleCount - 1, stage.actors.size)
		input.keyDown(Input.Keys.T)
		input.keyUp(Input.Keys.T)
		assertNull(rebind.captured.value)
		rebind.isVisible = true
		assertTrue(MetaControllerListener.capturing)
		assertFalse(Gdx.input.isCursorCatched)
		assertEquals(visibleCount, stage.actors.size)
		input.keyDown(Input.Keys.F)
		assertEquals(Input.Keys.F, assertIs<MetaRebindCapture.Key>(rebind.captured.value).keycode)
		assertTrue(Gdx.input.isCursorCatched)
	}

	@Test
	fun `hiding and reshowing a covering prompt moves input to the visible dialog`() {
		val rebind = ui.showDialog<MetaKeyRebindDialog>()
		val prompt = ui.showDialog<Prompt>()
		prompt.isVisible = false
		assertTrue(MetaControllerListener.capturing)
		assertEquals(rebind, rebind.stage.keyboardFocus)
		prompt.isVisible = true
		assertFalse(MetaControllerListener.capturing)
		assertEquals(prompt, prompt.stage.keyboardFocus)
		prompt.close()
		rebind.close()
		assertTrue(Gdx.input.isCursorCatched)
	}

	@Test
	fun `a rejected capture still releases both input grabs`() {
		val rebind = ui.showDialog<MetaKeyRebindDialog>()
		rebind.disposeOnDetach { error("cleanup failed") }
		val subscription = rebind.captured.subscribe { error("binding save failed") }
		try {
			val failure = assertFailsWith<IllegalStateException> { input.keyDown(Input.Keys.T) }
			assertEquals("binding save failed", failure.message)
			assertEquals("cleanup failed", failure.suppressed.single().message)
			assertTrue(input.keyUp(Input.Keys.T))
			assertFalse(rebind.hasParent())
			assertNull(input.exclusiveProcessor)
			assertFalse(MetaControllerListener.capturing)
			assertTrue(Gdx.input.isCursorCatched)
		} finally {
			subscription.dispose()
		}
	}

	@Test
	fun `shutdown releases remaining dialogs when one hide callback throws`() {
		val rebind = ui.showDialog<MetaKeyRebindDialog>()
		val prompt = ui.showDialog<Prompt>()
		prompt.disposeOnDetach { error("cleanup failed") }
		assertEquals("cleanup failed", assertFailsWith<IllegalStateException> { ui.dispose() }.message)
		assertFalse(rebind.hasParent())
		assertNull(input.exclusiveProcessor)
		assertFalse(MetaControllerListener.capturing)
		assertTrue(Gdx.input.isCursorCatched)
		assertEquals(0, ui.currentlyActiveWindows.size)
		ui.dispose()
	}

	@Test
	fun `a failing prompt restores the covered dialog and releases its cursor claim`() {
		val rebind = ui.showDialog<MetaKeyRebindDialog>()
		val stage = rebind.stage
		val before = stage.actors.size
		val failure = assertFailsWith<IllegalStateException> { ui.showDialog<FailingPrompt>() }
		assertEquals("show failed", failure.message)
		assertEquals("hide failed", failure.suppressed.single().message)
		assertEquals(1, ui.currentlyActiveWindows.size)
		assertEquals(before, stage.actors.size)
		assertEquals(rebind, stage.keyboardFocus)
		assertTrue(MetaControllerListener.capturing)
		rebind.close()
		assertTrue(Gdx.input.isCursorCatched)
	}

	@Test
	fun `a covered rebind ignores both input sources then accepts a key when uncovered`() {
		val rebind = ui.showDialog<MetaKeyRebindDialog>()
		val prompt = ui.showDialog<Prompt>()
		assertNull(input.exclusiveProcessor)
		assertFalse(MetaControllerListener.capturing)
		input.keyDown(Input.Keys.F)
		input.keyUp(Input.Keys.F)
		MetaControllerListener.buttonDown(controller, 0)
		MetaControllerListener.buttonUp(controller, 0)
		assertNull(rebind.captured.value)
		assertTrue(rebind.hasParent())
		prompt.close()
		assertFalse(Gdx.input.isCursorCatched)
		assertTrue(MetaControllerListener.capturing)
		input.keyDown(Input.Keys.T)
		assertEquals(Input.Keys.T, assertIs<MetaRebindCapture.Key>(rebind.captured.value).keycode)
		assertNull(input.exclusiveProcessor)
		assertFalse(MetaControllerListener.capturing)
		assertTrue(Gdx.input.isCursorCatched)
	}

	@ParameterizedTest
	@ValueSource(booleans = [false, true])
	fun `closing a covering prompt restores raw controller capture`(showBackdrop: Boolean) {
		Gdx.input.isCursorCatched = false
		val rebind = ui.showDialog<MetaKeyRebindDialog>()
		ui.showDialog<Prompt>(showBackdrop = showBackdrop).remove()
		MetaControllerListener.buttonDown(controller, 0)
		MetaControllerListener.buttonUp(controller, 0)
		assertEquals(0, assertIs<MetaRebindCapture.Button>(rebind.captured.value).buttonCode)
		assertNull(input.exclusiveProcessor)
		assertFalse(MetaControllerListener.capturing)
		assertFalse(Gdx.input.isCursorCatched)
	}

	@Test
	fun `removing the lower dialog first restores the cursor only when the last one closes`() {
		val rebind = ui.showDialog<MetaKeyRebindDialog>()
		val prompt = ui.showDialog<Prompt>()
		rebind.remove()
		assertFalse(Gdx.input.isCursorCatched)
		prompt.close()
		assertTrue(Gdx.input.isCursorCatched)
		assertNull(input.exclusiveProcessor)
		assertFalse(MetaControllerListener.capturing)
	}
}
