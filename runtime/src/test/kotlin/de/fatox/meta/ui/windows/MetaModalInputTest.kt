package de.fatox.meta.ui.windows

import com.badlogic.gdx.Gdx
import com.badlogic.gdx.Input
import com.badlogic.gdx.files.FileHandle
import com.badlogic.gdx.scenes.scene2d.Stage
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
import de.fatox.meta.test.DispatchingInput
import de.fatox.meta.test.MetaHeadlessUi
import de.fatox.meta.ui.MetaToastManager
import de.fatox.meta.ui.MetaUiManager
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.io.TempDir
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import java.io.File
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

internal class MetaModalInputTest {
	private class Prompt : MetaDialog("Prompt", false)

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
