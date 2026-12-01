package de.fatox.meta.ui.components

import com.badlogic.gdx.Input.Keys
import com.badlogic.gdx.controllers.Controllers
import com.badlogic.gdx.files.FileHandle
import com.badlogic.gdx.graphics.Color
import com.badlogic.gdx.scenes.scene2d.Stage
import com.badlogic.gdx.utils.Array
import com.badlogic.gdx.utils.viewport.ScreenViewport
import de.fatox.meta.api.MetaInputProcessor
import de.fatox.meta.api.addScreenKeyListener
import de.fatox.meta.api.extensions.onClick
import de.fatox.meta.injection.MetaInject.Companion.inject
import de.fatox.meta.input.MetaControllerCaptureTest.FakeController
import de.fatox.meta.input.MetaControllerListener
import de.fatox.meta.input.MetaInput
import de.fatox.meta.input.MetaPlayer
import de.fatox.meta.input.MetaUiAction
import de.fatox.meta.input.MetaUiInputBindings
import de.fatox.meta.input.MetaUiInputProfiles
import de.fatox.meta.test.MetaHeadlessUi
import de.fatox.meta.test.RecordingUiManager
import de.fatox.meta.ui.UiControlHelper
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class MetaTransientControllerNavigationTest {
	private lateinit var controller: MetaInputProcessor
	private lateinit var focus: UiControlHelper
	private lateinit var stage: Stage

	@BeforeEach
	fun setUp() {
		MetaHeadlessUi.install(input = { MetaInput(inject()) }, uiManager = ::RecordingUiManager)
		controller = inject()
		focus = inject()
		stage = Stage(ScreenViewport()).apply { viewport.update(1280, 800, true) }
	}

	@AfterEach
	fun tearDown() {
		stage.dispose()
		focus.dispose()
		Controllers.removeListener(MetaControllerListener)
		MetaControllerListener.metaInput = null
		MetaHeadlessUi.dispose()
	}

	@Test
	fun `menu header opens and action or Back restores its origin without invoking the screen shortcut`() {
		var actionCount = 0
		var screenBack = 0
		controller.addScreenKeyListener(Keys.ESCAPE) { screenBack++ }
		val menu = MetaMenu("File")
		val first = MetaMenuItem("New").onClick { actionCount++ }
		val second = MetaMenuItem("Save").onClick { actionCount += 2 }
		menu.addItem(first)
		menu.addItem(second)
		val bar = MetaMenuBar().apply { addMenu(menu) }
		bar.table.setBounds(0f, 220f, 300f, 48f)
		stage.addActor(bar.table)
		stage.draw()
		focus.focusFirstIn(stage.root, menu.openButton)
		press(Keys.ENTER)
		assertTrue(menu.openValue.value)
		assertSame(first, focus.selectedActor)
		assertEquals(0, actionCount)
		press(Keys.DOWN)
		assertSame(second, focus.selectedActor)
		press(Keys.ENTER)
		assertEquals(2, actionCount)
		assertFalse(menu.openValue.value)
		assertSame(menu.openButton, focus.selectedActor)

		press(Keys.ENTER)
		press(Keys.ESCAPE)
		assertFalse(menu.openValue.value)
		assertSame(menu.openButton, focus.selectedActor)
		assertEquals(0, screenBack)
		press(Keys.ESCAPE)
		assertEquals(1, screenBack)
	}

	@Test
	fun `select box can choose a sort option or cancel without reopening or navigating back`() {
		var screenBack = 0
		controller.addGlobalInputProcessor(stage)
		controller.addScreenKeyListener(Keys.ESCAPE) { screenBack++ }
		val sort = MetaSelectBox<String>().apply {
			setItems("Newest", "Most liked", "Recently updated")
			setBounds(20f, 600f, 220f, 44f)
		}
		stage.addActor(sort)
		focus.focusFirstIn(stage.root, sort)
		press(Keys.ENTER)
		assertTrue(sort.dropdownOpenValue.value)
		assertTrue(focus.hasTransientControls)
		press(Keys.DOWN)
		press(Keys.ENTER)
		assertEquals("Most liked", sort.selected)
		assertFalse(sort.dropdownOpenValue.value)
		assertFalse(focus.hasTransientControls)
		assertSame(sort, focus.selectedActor)

		repeat(3) { stage.act(1f) }
		press(Keys.ENTER)
		assertTrue(sort.dropdownOpenValue.value)
		press(Keys.DOWN)
		press(Keys.ESCAPE)
		assertEquals("Most liked", sort.selected)
		assertFalse(sort.dropdownOpenValue.value)
		assertEquals(0, screenBack)
		assertSame(sort, focus.selectedActor)
	}

	@Test
	fun `a mouse opened popup enables controller navigation and restores inactive canvas mode on close`() {
		val origin = MetaTextButton("Tile").apply { setBounds(0f, 0f, 180f, 42f) }
		stage.addActor(origin)
		focus.focusFirstIn(stage.root, origin)
		focus.activated = false
		val menu = MetaMenu("").apply { addItem(MetaMenuItem("Change tile")) }
		menu.showMenu(stage, 200f, 300f)
		assertTrue(focus.activated)
		assertSame(menu.children.first(), focus.selectedActor)
		press(Keys.ESCAPE)
		assertFalse(focus.activated)
		assertFalse(focus.hasTransientControls)
		assertSame(origin, focus.selectedActor)
	}

	@Test
	fun `editing keeps a rebound keyboard Back key while controller Back releases focus`() {
		val bindings = inject<MetaUiInputBindings>()
		bindings.setKeyboardKeys(MetaUiAction.BACK, Keys.B, Keys.BACKSPACE)
		controller.addGlobalInputProcessor(stage)
		val field = MetaTextField()
		val popup = MetaTable().apply { add(field) }
		stage.addActor(popup)
		var closed = false
		val release = focus.focusTransientControls(popup) { closed = true }
		try {
			stage.keyboardFocus = field
			controller.keyDown(Keys.B)
			controller.keyTyped('b')
			controller.keyUp(Keys.B)
			assertSame(field, stage.keyboardFocus)
			assertEquals("b", field.text)
			controller.keyDown(Keys.BACKSPACE)
			controller.keyTyped('\b')
			controller.keyUp(Keys.BACKSPACE)
			assertSame(field, stage.keyboardFocus)
			assertEquals("", field.text)
			press(Keys.ESCAPE)
			assertEquals(null, stage.keyboardFocus)
			assertFalse(closed)
			press(Keys.ESCAPE)
			assertTrue(closed)
		} finally {
			release()
		}
	}

	@Test
	fun `a rebound pad Back releases a popup editor then restores its opener without moving seat two`() {
		val profiles = inject<MetaUiInputProfiles>()
		val playerTwo = MetaPlayer(1)
		val second = UiControlHelper(playerTwo, profiles[playerTwo].apply { resetControllerDefaults() })
		val firstPad = FakeController()
		val secondPad = FakeController()
		val backButton = 15
		profiles[MetaPlayer.ONE].setControllerButtonCodes(MetaUiAction.BACK, backButton)
		MetaControllerListener.assignPlayer(secondPad, playerTwo)
		controller.addGlobalInputProcessor(stage)
		val origin = MetaTextButton("Rename").apply { setBounds(0f, 160f, 120f, 42f) }
		val top = MetaTextButton("Top").apply { setBounds(240f, 160f, 120f, 42f) }
		val bottom = MetaTextButton("Bottom").apply { setBounds(240f, 90f, 120f, 42f) }
		val otherPanel = MetaTable().apply {
			addActor(top)
			addActor(bottom)
		}
		val field = MetaTextField()
		val popup = MetaTable().apply { add(field) }
		stage.addActor(origin)
		stage.addActor(otherPanel)
		stage.addActor(popup)
		focus.focusFirstIn(stage.root, origin)
		second.focusFirstIn(otherPanel, top)
		var closes = 0
		val release = focus.focusTransientControls(popup) { closes++ }
		try {
			val downButton = secondPad.getMapping().buttonDpadDown
			MetaControllerListener.buttonDown(secondPad, downButton)
			MetaControllerListener.buttonUp(secondPad, downButton)
			assertSame(bottom, second.selectedActor)
			assertSame(field, focus.selectedActor)
			stage.keyboardFocus = field
			MetaControllerListener.buttonDown(firstPad, backButton)
			MetaControllerListener.buttonUp(firstPad, backButton)
			assertEquals(null, stage.keyboardFocus)
			assertEquals(0, closes)
			MetaControllerListener.buttonDown(firstPad, backButton)
			MetaControllerListener.buttonUp(firstPad, backButton)
			assertEquals(1, closes)
			release()
			assertSame(origin, focus.selectedActor)
			assertSame(bottom, second.selectedActor)
		} finally {
			release()
			MetaControllerListener.disconnected(firstPad)
			MetaControllerListener.disconnected(secondPad)
			second.dispose()
		}
	}

	@Test
	fun `picker exposes hue saturation brightness and alpha through its controller scope`() {
		val origin = MetaTextButton("Tint").apply { setBounds(0f, 0f, 180f, 42f) }
		stage.addActor(origin)
		focus.focusFirstIn(stage.root, origin)
		val original = Color(0.6f, 0.4f, 0.2f, 0.75f)
		val picker = MetaColorPicker(isAllowAlphaEdit = true).apply { selectedColor = original }
		try {
			stage.addActor(picker)
			stage.draw()
			assertSame(picker.hueSlider.slider, focus.selectedActor)
			val previousHue = picker.state.hue.peekFloat()
			press(Keys.RIGHT)
			assertTrue(picker.state.hue.peekFloat() > previousHue)
			press(Keys.DOWN)
			assertSame(picker.saturationSlider.slider, focus.selectedActor)
			val previousSaturation = picker.state.saturation.peekFloat()
			press(Keys.RIGHT)
			assertTrue(picker.state.saturation.peekFloat() > previousSaturation)
			press(Keys.DOWN)
			assertSame(picker.brightnessSlider.slider, focus.selectedActor)
			press(Keys.RIGHT)
			assertTrue(picker.state.value.peekFloat() > 0.6f)
			press(Keys.DOWN)
			assertSame(picker.alphaSlider.slider, focus.selectedActor)
			press(Keys.RIGHT)
			assertTrue(picker.state.alpha.peekFloat() > 0.75f)
			press(Keys.ESCAPE)
			assertEquals(null, picker.stage)
			assertSame(origin, focus.selectedActor)
			val restored = picker.selectedColor
			assertEquals(original.r, restored.r, 0.0001f)
			assertEquals(original.g, restored.g, 0.0001f)
			assertEquals(original.b, restored.b, 0.0001f)
			assertEquals(original.a, restored.a, 0.0001f)
		} finally {
			picker.remove()
			picker.dispose()
		}
	}

	@Test
	fun `applying a narrower file filter clears a hidden selection`(@TempDir directory: Path) {
		val root = FileHandle(directory.toFile())
		val selected = root.child("preview.oxr").apply { writeString("sample", false) }
		val chooser = MetaFileChooser(MetaFileChooser.OPEN).apply { setDirectory(root) }
		stage.addActor(chooser)
		stage.draw()
		press(Keys.ENTER)
		assertEquals(selected, chooser.selectedFileValue.value)

		chooser.setFileTypeFilter(MetaFileTypeFilter(false).apply { addRule("Project", "json") })
		assertNull(chooser.selectedFileValue.value)
	}

	@Test
	fun `chooser enters a directory and selects its file with pad input`(@TempDir directory: Path) {
		val root = FileHandle(directory.toFile())
		val level = root.child("levels").child("preview.oxr")
		level.writeString("sample", false)
		val origin = MetaTextButton("Import").apply { setBounds(0f, 0f, 180f, 42f) }
		stage.addActor(origin)
		focus.focusFirstIn(stage.root, origin)
		var chosenFile: FileHandle? = null
		val chooser = MetaFileChooser(MetaFileChooser.OPEN).apply {
			setDirectory(root)
			setListener(object : MetaFileChooserAdapter() {
				override fun selected(file: Array<FileHandle>) {
					chosenFile = file.first()
				}
			})
		}
		stage.addActor(chooser)
		stage.draw()
		assertTrue(focus.hasTransientControls)
		assertEquals("levels", (focus.selectedActor as MetaIconTextButton).text.toString())
		press(Keys.ENTER)
		assertEquals(level.parent(), chooser.directoryValue.value)
		assertEquals("preview.oxr", (focus.selectedActor as MetaIconTextButton).text.toString())
		press(Keys.ENTER)
		assertEquals(level, chooser.selectedFileValue.value)
		stage.draw()
		press(Keys.DOWN)
		val footer = focus.selectedActor as MetaTextButton
		if (footer.text.toString() == "Cancel") press(Keys.RIGHT)
		assertEquals("Open", (focus.selectedActor as MetaTextButton).text.toString())
		press(Keys.ENTER)
		assertEquals(level, chosenFile)
		assertFalse(focus.hasTransientControls)
		assertSame(origin, focus.selectedActor)
	}

	private fun press(keycode: Int) {
		controller.keyDownFromController(MetaPlayer.ONE, keycode)
		controller.keyUpFromController(MetaPlayer.ONE, keycode)
	}
}
