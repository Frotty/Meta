package de.fatox.meta.ui

import com.badlogic.gdx.Files
import com.badlogic.gdx.Gdx
import com.badlogic.gdx.ScreenAdapter
import com.badlogic.gdx.files.FileHandle
import com.badlogic.gdx.graphics.g2d.SpriteBatch
import de.fatox.meta.ScreenConfig
import de.fatox.meta.api.model.MetaWindowData
import de.fatox.meta.api.ui.FocusRenderer
import de.fatox.meta.api.ui.UIManager
import de.fatox.meta.api.ui.UIRenderer
import de.fatox.meta.api.ui.WindowConfig
import de.fatox.meta.api.ui.register
import de.fatox.meta.api.ui.registerSingleton
import de.fatox.meta.assets.MetaData
import de.fatox.meta.injection.MetaInject
import de.fatox.meta.register
import de.fatox.meta.test.MetaHeadlessUi
import de.fatox.meta.test.toastStage
import de.fatox.meta.ui.tabs.MetaTab
import de.fatox.meta.ui.windows.MetaDialog
import de.fatox.meta.ui.windows.MetaWindow
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertSame
import kotlin.test.assertTrue

internal class MetaWindowPersistenceTest {
	private class Level : ScreenAdapter()
	private abstract class BagTab : MetaTab()
	private class InventoryWindow : MetaWindow("Inventory")
	private class RetryWindow : MetaWindow("Retry") {
		var attempts = 0
		var releases = 0
		override fun onShown() {
			disposeOnDetach { releases++ }
			if (++attempts == 1) error("initialization failed")
		}
	}
	private class Prompt : MetaDialog("Prompt", false) {
		var failOnHide = false
		val disposed get() = reactiveScope.isDisposed

		override fun onHidden() {
			if (failOnHide) error("failed to save")
		}
	}
	private lateinit var files: Files
	private lateinit var root: FileHandle
	private lateinit var windows: WindowConfig
	private lateinit var screens: ScreenConfig

	@BeforeEach
	fun install(@TempDir temp: File) {
		MetaHeadlessUi.install(uiManager = { MetaUiManager() }, toastManager = { MetaToastManager(toastStage()) })
		files = Gdx.files
		Gdx.files = object : Files by files {
			override fun external(path: String) = FileHandle(temp.resolve(path))
		}
		windows = WindowConfig()
		screens = ScreenConfig()
		MetaInject.global {
			singleton("gameName") { "Test" }
			singleton { windows }
			singleton { screens }
			singleton { MetaData() }
		}
		root = MetaInject.inject<MetaData>().dataRoot
	}

	@AfterEach
	fun dispose() {
		Gdx.files = files
		MetaHeadlessUi.dispose()
	}

	@ParameterizedTest
	@ValueSource(booleans = [false, true])
	fun `directly detached dialogs are forgotten even if their hide handler fails`(fail: Boolean) {
		windows.registerSingleton { Prompt() }
		val ui = MetaInject.inject<UIManager>()
		val stage = toastStage()
		val prompt = ui.showDialog(Prompt::class, false)
		// The layout-only renderer does not attach actors. Exercise real scene2d detachment here.
		stage.addActor(prompt)
		assertFalse(prompt.disposed)
		prompt.failOnHide = fail
		if (fail) assertFailsWith<IllegalStateException> { prompt.remove() } else prompt.remove()
		assertTrue(prompt.disposed)
		assertEquals(0, ui.currentlyActiveWindows.size)
	}

	private fun useStageRenderer() {
		MetaInject.global {
			singleton("default") { SpriteBatch().also { MetaHeadlessUi.own(it) } }
			singleton<FocusRenderer> { DefaultFocusRenderer() }
			singleton<UIRenderer> { MetaUIRenderer() }
		}
	}

	@Test
	fun `a displayed dialog fits the resized stage and restores its size when space returns`() {
		useStageRenderer()
		windows.registerSingleton {
			Prompt().apply {
				setDefaultSize(700f, 540f)
				contentTable.add().size(300f, 360f)
			}
		}
		val ui = MetaInject.inject<UIManager>()
		MetaInject.inject<UIRenderer>().uiScale.value = 1f
		ui.resize(1280, 720)
		val prompt = ui.showDialog(Prompt::class, true)
		assertEquals(700f, prompt.width)
		assertEquals(540f, prompt.height)
		assertFalse(prompt.contentViewport.isScrollY)

		ui.resize(640, 360)
		assertTrue(prompt.x >= MetaSpacing.MD && prompt.y >= MetaSpacing.MD)
		assertEquals(320f, prompt.x + prompt.width / 2f, 0.5f)
		assertEquals(180f, prompt.y + prompt.height / 2f, 0.5f)
		assertTrue(prompt.contentViewport.isScrollY)
		assertSame(prompt, prompt.stage.keyboardFocus)

		ui.resize(1280, 720)
		assertEquals(700f, prompt.width)
		assertEquals(540f, prompt.height)
		assertFalse(prompt.contentViewport.isScrollY)
		prompt.close()
	}

	@Test
	fun `failed window attachment tears down the partial presentation and allows retry`() {
		useStageRenderer()
		windows.registerSingleton("retry") { RetryWindow() }
		val ui = MetaInject.inject<UIManager>()
		val window = ui.getWindow(RetryWindow::class)
		val error = assertFailsWith<IllegalStateException> { ui.showWindow(RetryWindow::class) }
		assertEquals("initialization failed", error.message)
		assertFalse(window.hasParent())
		assertEquals(1, window.releases)
		assertEquals(0, ui.currentlyActiveWindows.size)
		assertSame(window, ui.showWindow(RetryWindow::class))
		assertTrue(window.hasParent())
		assertEquals(2, window.attempts)
		window.close()
		assertEquals(2, window.releases)
	}

	@Test
	fun `direct removal releases a registered window and records that it is closed`() {
		windows.registerSingleton("inventory") { InventoryWindow() }
		val ui = MetaInject.inject<UIManager>()
		val window = ui.showWindow(InventoryWindow::class)
		val stage = toastStage()
		stage.addActor(window)
		stage.root.clearChildren(false)

		assertEquals(0, ui.currentlyActiveWindows.size)
		assertFalse(ui.metaGet("inventory", MetaWindowData::class)!!.displayed)
	}

	@Test
	fun `a saved dialog cannot be restored as a normal window`() {
		screens.register("level") { Level() }
		windows.registerSingleton("PromptWindow") { Prompt() }
		val ui = MetaInject.inject<UIManager>()
		ui.changeScreen(Level::class)
		ui.metaSave("PromptWindow", MetaWindowData(displayed = true, dialog = true))
		ui.changeScreen(Level::class)
		assertEquals(0, ui.currentlyActiveWindows.size)
	}

	@Test
	fun `returning to a screen keeps the existing non singleton window only once`() {
		screens.register("level") { Level() }
		windows.register { InventoryWindow() }
		val ui = MetaInject.inject<UIManager>()
		ui.changeScreen(Level::class)
		val original = ui.showWindow(InventoryWindow::class)

		ui.changeScreen(Level::class)

		assertEquals(1, ui.currentlyActiveWindows.size)
		assertSame(original, ui.currentlyActiveWindows.first())
	}

	@Test
	fun `restoration uses registered names and leaves unrelated metadata alone`() {
		screens.register("level") { Level() }
		windows.register("inventory") { InventoryWindow() }
		val ui = MetaInject.inject<UIManager>()
		ui.changeScreen(Level::class)
		ui.metaSave("inventory", MetaWindowData(displayed = true, x = 42f))
		val unrelated = root.child("level").child("timeWindow")
		unrelated.writeString("keep", false)

		ui.changeScreen(Level::class)

		assertEquals("keep", unrelated.readString())
		assertEquals(1, ui.currentlyActiveWindows.size)
		assertEquals(42f, ui.currentlyActiveWindows.first().x)
	}

	@Test
	fun `case only window renames restore on both case sensitive and insensitive volumes`() {
		screens.register("level") { Level() }
		val legacyName = InventoryWindow::class.qualifiedName!!
		root.child("level").child(legacyName).writeString("{displayed:true}", false)
		windows.register(legacyName.lowercase()) { InventoryWindow() }

		val ui = MetaInject.inject<UIManager>()
		ui.changeScreen(Level::class)

		assertEquals(1, ui.currentlyActiveWindows.size)
	}

	@Test
	fun `registration never replaces current layout files with legacy copies`() {
		val level = root.child("level")
		val legacy = level.child(InventoryWindow::class.qualifiedName!!)
		legacy.writeString("older", false)
		val current = level.child("inventory")
		current.writeString("current", false)

		windows.registerSingleton("inventory") { InventoryWindow() }

		assertEquals("current", current.readString())
		assertEquals("older", legacy.readString())
	}

	@Test
	fun `a legacy screen is not moved inside an existing screen directory`() {
		val legacy = root.child(Level::class.qualifiedName!!)
		legacy.child("inventory").writeString("older", false)
		val current = root.child("level")
		current.child("inventory").writeString("current", false)

		screens.register("level") { Level() }

		assertEquals("current", current.child("inventory").readString())
		assertTrue(legacy.child("inventory").exists())
		assertFalse(current.child(legacy.name()).exists())
	}

	@Test
	fun `explicit legacy IDs migrate even if the build already renamed every class`() {
		root.child("old.Level").child("old.Inventory").writeString("{x:10}", false)
		root.child("old.Bag").child("old.Inventory").writeString("{x:25}", false)
		screens.register("level", "old.Level") { Level() }
		screens.registerTab<BagTab>("bag", "old.Bag")
		windows.registerSingleton("inventory", "old.Inventory") { InventoryWindow() }

		val ui = MetaInject.inject<UIManager>()
		ui.changeScreen(Level::class)
		assertEquals(10f, ui.metaGet("inventory", MetaWindowData::class)!!.x)
		ui.changeTab(BagTab::class)
		assertEquals(25f, ui.metaGet("inventory", MetaWindowData::class)!!.x)
		ui.metaSave("new-window", MetaWindowData(x = 75f))
		assertTrue(root.child("bag").child("new-window").readString().contains("75"))
		assertFailsWith<IllegalArgumentException> { screens.register("bag") { Level() } }
	}

	@Test
	fun `legacy screen and window names still migrate when no current layout exists`() {
		val legacy = root.child(Level::class.qualifiedName!!)
		legacy.child(InventoryWindow::class.qualifiedName!!).writeString("layout", false)

		screens.register("level") { Level() }
		windows.register("inventory") { InventoryWindow() }

		assertFalse(legacy.exists())
		assertEquals("layout", root.child("level").child("inventory").readString())
	}
}
