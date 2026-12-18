package de.fatox.meta.ui.components

import com.badlogic.gdx.Input
import com.badlogic.gdx.math.Vector2
import com.badlogic.gdx.scenes.scene2d.Actor
import com.badlogic.gdx.scenes.scene2d.InputEvent
import com.badlogic.gdx.scenes.scene2d.Stage
import com.badlogic.gdx.scenes.scene2d.Touchable
import com.badlogic.gdx.utils.viewport.ScreenViewport
import de.fatox.meta.injection.MetaInject.Companion.inject
import de.fatox.meta.reactive.effect
import de.fatox.meta.reactive.signal
import de.fatox.meta.test.MetaHeadlessUi
import de.fatox.meta.ui.MetaFocus
import de.fatox.meta.ui.MetaSkin
import de.fatox.meta.ui.MetaSpacing
import de.fatox.meta.ui.UiControlHelper
import de.fatox.meta.ui.windows.MetaWindow
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test

class MetaMenuShortcutTest {
	@BeforeEach fun setUp() = MetaHeadlessUi.install()
	@AfterEach fun tearDown() = MetaHeadlessUi.dispose()

	@Test
	fun `optional window menu follows its button and releases navigation with the window`() {
		val stage = Stage(ScreenViewport()).apply { viewport.update(640, 360, true) }
		val toggle = MetaCheckBox("Group items")
		val menu = MetaMenu("Options").apply { addItem(toggle) }
		val window = object : MetaWindow("Tools", resizable = true, closeButton = true) {
			fun options(menu: MetaMenu?) = setOptionsMenu(menu)
		}
		fun click(actor: Actor) {
			val point = actor.localToStageCoordinates(Vector2(actor.width / 2f, actor.height / 2f))
			assertTrue(stage.hit(point.x, point.y, true).isDescendantOf(actor))
			stage.stageToScreenCoordinates(point)
			stage.touchDown(point.x.toInt(), point.y.toInt(), 0, Input.Buttons.LEFT)
			assertFalse(window.isDragging)
			stage.touchUp(point.x.toInt(), point.y.toInt(), 0, Input.Buttons.LEFT)
		}
		try {
			window.setDefault(420f, 100f, 220f, 240f)
			stage.addActor(window)
			assertNull(window.findActor<Actor>("meta.window.options"))
			window.options(menu)
			stage.draw()
			val button = window.findActor<Actor>("meta.window.options")
			val before = stage.root.captureListeners.size
			val helper = inject<UiControlHelper>()
			click(button)
			assertTrue(menu.openValue.peek())
			assertSame(toggle, helper.selectedActor)
			assertTrue(menu.right <= stage.width)
			val top = menu.top
			window.moveBy(-150f, -20f)
			stage.act(0f)
			assertEquals(top - 20f, menu.top, 0.01f)
			click(toggle)
			assertTrue(toggle.isChecked)
			assertTrue(menu.openValue.peek())
			click(button)
			assertNull(menu.stage)
			click(button)
			window.isVisible = false
			assertFalse(helper.hasTransientControls)
			assertNull(menu.stage)
			window.isVisible = true
			stage.act(1f)
			stage.draw()
			click(button)
			assertTrue(menu.openValue.peek())
			window.remove()
			assertNull(menu.stage)
			assertFalse(helper.hasTransientControls)
			assertEquals(before, stage.root.captureListeners.size)
		} finally {
			stage.dispose()
		}
	}

	@Test
	fun `tall menus stay anchored and scroll by wheel and focus through resize and reopening`() {
		val stage = Stage(ScreenViewport()).apply { viewport.update(640, 360, true) }
		val menu = MetaMenu("Window")
		val items = List(14) { MetaMenuItem("Window $it") }
		items.forEach { menu.addItem(it) }
		menu.addSeparator()
		val helper = inject<UiControlHelper>()
		val before = stage.root.captureListeners.size
		try {
			menu.showMenu(stage, 630f, 340f)
			val pane = menu.children.first() as MetaScrollPane
			assertEquals(stage.width, menu.right, 0.01f)
			assertEquals(340f, menu.top, 0.01f)
			assertTrue(menu.y >= 0f)
			assertSame(items.first(), helper.selectedActor)
			assertTrue(pane.maxY > 0f)
			val first = items.first()
			val height = first.prefHeight
			MetaFocus.assign(null, first)
			assertTrue(MetaFocus.isHandledByActor(first))
			assertSame(MetaSkin.skin().getDrawable("meta.menu.item.focus"), first.background)
			assertEquals(height, first.prefHeight)
			assertTrue(first.localToAscendantCoordinates(menu, Vector2()).x >= MetaSpacing.XS)
			val point = first.localToStageCoordinates(Vector2(first.width / 2f, first.height / 2f))
			val hit = stage.hit(point.x, point.y, true)
			assertTrue(hit.isDescendantOf(first))
			updateMetaScrollFocus(stage, hit)
			assertSame(pane, stage.scrollFocus)
			pane.fire(InputEvent().apply {
				type = InputEvent.Type.scrolled
				scrollAmountY = 1f
			})
			assertTrue(pane.scrollY > 0f)

			helper.selectedActor = items.last()
			assertEquals(pane.visualScrollY, pane.scrollY)
			val last = items.last()
			MetaFocus.assign(first, last)
			assertSame(MetaSkin.skin().getDrawable("meta.menu.item"), first.background)
			last.localToStageCoordinates(point.set(last.width / 2f, last.height / 2f))
			assertTrue(stage.hit(point.x, point.y, true).isDescendantOf(last))
			stage.viewport.update(640, 220, true)
			stage.act(0f)
			assertEquals(220f, menu.height, 0.01f)
			last.localToStageCoordinates(point.set(last.width / 2f, last.height / 2f))
			assertTrue(point.y in 0f..stage.height && stage.hit(point.x, point.y, true).isDescendantOf(last))

			stage.viewport.update(640, 900, true)
			stage.act(0f)
			assertSame(first, menu.children.first())
			assertSame(last, helper.selectedActor)
			assertNull(stage.scrollFocus)
			assertEquals(before + 1, stage.root.captureListeners.size)
			menu.showMenu(stage, 0f, 20f)
			assertEquals(20f, menu.y, 0.01f)
			assertSame(first, helper.selectedActor)
			stage.viewport.update(640, 180, true)
			stage.act(0f)
			assertTrue(menu.children.first() is MetaScrollPane)
			stage.root.removeActor(menu)
			assertSame(first, menu.children.first())
			assertFalse(helper.hasTransientControls)
			assertEquals(before, stage.root.captureListeners.size)
		} finally {
			menu.remove()
			stage.dispose()
		}
	}

	@Test
	fun `removing a menu bar or its popup releases the stage capture listener`() {
		val stage = Stage()
		try {
			val menu = MetaMenu("File").apply { addItem(MetaMenuItem("Save")) }
			val bar = MetaMenuBar().apply { addMenu(menu) }
			val captureListeners = stage.root.captureListeners.size
			stage.addActor(bar.table)
			bar.toggle(menu)
			assertSame(menu, bar.activeMenuValue.peek())
			assertEquals(captureListeners + 1, stage.root.captureListeners.size)

			bar.table.remove()
			assertNull(menu.stage)
			assertNull(bar.activeMenuValue.peek())
			assertFalse(menu.openValue.peek())
			assertEquals(captureListeners, stage.root.captureListeners.size)

			stage.addActor(bar.table)
			bar.toggle(menu)
			assertTrue(menu.openValue.peek())
			stage.root.removeActor(menu)
			assertNull(bar.activeMenuValue.peek())
			assertFalse(menu.openValue.peek())
			assertEquals(captureListeners, stage.root.captureListeners.size)
		} finally {
			stage.dispose()
		}
	}

	@Test
	fun `rebound shortcuts repack the open popup and clear without leaving a gap`() {
		val stage = Stage(ScreenViewport())
		stage.viewport.update(640, 480, true)
		val item = MetaMenuItem("Save")
		val menu = MetaMenu("File").apply { addItem(item) }
		val binding = signal(emptyList<MetaInputGlyph>())
		val displayBinding = effect { item.shortcutGlyphs = binding.value }
		try {
			menu.showMenu(stage, stage.width - 1f, stage.height)
			val originalWidth = menu.width
			val originalX = menu.x
			val originalChildren = item.children.size
			val chord = listOf(
				MetaInputGlyphs.key(Input.Keys.CONTROL_LEFT, "Ctrl"),
				MetaInputGlyphs.key(Input.Keys.S, "S"),
			)

			binding.value = chord
			val prompt = item.children.peek() as MetaInputPrompt
			assertEquals(chord, item.shortcutGlyphs)
			assertTrue(menu.width > originalWidth)
			assertTrue(menu.x < originalX)
			assertEquals(stage.width, menu.x + menu.width, 0.01f)
			assertTrue(prompt.x + prompt.width <= item.width)
			assertEquals(Touchable.disabled, prompt.touchable)
			assertSame(item, item.hit(prompt.x + prompt.width / 2f, prompt.y + prompt.height / 2f, true))

			item.isDisabled = true
			binding.value = listOf(MetaInputGlyphs.face(MetaPadFamily.XBOX, MetaFaceButton.SOUTH))
			assertSame(prompt, item.children.peek())
			assertTrue(prompt.color.a < 1f)
			item.isDisabled = false
			assertEquals(1f, prompt.color.a)

			binding.value = emptyList()
			assertEquals(originalChildren, item.children.size)
			assertEquals(originalWidth, menu.width, 0.01f)
			assertEquals(originalX, menu.x, 0.01f)
			assertTrue(menu.openValue.peek())
		} finally {
			displayBinding.dispose()
			menu.remove()
			stage.dispose()
		}
	}
}
