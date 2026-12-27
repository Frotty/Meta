package de.fatox.meta.ui.components

import com.badlogic.gdx.Input.Buttons
import com.badlogic.gdx.Input.Keys
import com.badlogic.gdx.graphics.Color
import com.badlogic.gdx.math.Vector2
import com.badlogic.gdx.scenes.scene2d.Actor
import com.badlogic.gdx.scenes.scene2d.Group
import com.badlogic.gdx.scenes.scene2d.InputEvent
import com.badlogic.gdx.scenes.scene2d.Stage
import com.badlogic.gdx.utils.viewport.ScreenViewport
import de.fatox.meta.api.MetaInputProcessor
import de.fatox.meta.api.graphics.FontType
import de.fatox.meta.injection.MetaInject.Companion.inject
import de.fatox.meta.input.MetaPlayer
import de.fatox.meta.reactive.computed
import de.fatox.meta.reactive.intSignal
import de.fatox.meta.reactive.signal
import de.fatox.meta.test.DispatchingInput
import de.fatox.meta.test.MetaHeadlessUi
import de.fatox.meta.ui.MetaColor
import de.fatox.meta.ui.UiControlHelper
import de.fatox.meta.ui.layout.MetaLayout
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestInstance
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotSame
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

@TestInstance(TestInstance.Lifecycle.PER_METHOD)
class MetaMenuListTest {
	private lateinit var stage: Stage
	private lateinit var focus: UiControlHelper
	private lateinit var input: MetaInputProcessor
	private val entries = signal(listOf("Play", "Options", "Quit"))
	private val selected = intSignal(0)
	private val enabled = signal(true)
	private val style = signal(MetaMenuStyle(alignment = MetaFlexAlign.START))
	private val activations = mutableListOf<Int>()
	private val selections = mutableListOf<Int>()

	@BeforeEach fun setUp() {
		MetaHeadlessUi.install(input = { DispatchingInput() })
		stage = Stage(ScreenViewport()).apply { viewport.update(800, 600, true) }
		focus = inject()
		input = inject()
	}

	@AfterEach fun tearDown() {
		stage.dispose()
		focus.dispose()
		MetaHeadlessUi.dispose()
	}

	private fun menu(
		confined: Boolean = true,
		wrap: Boolean = true,
		marker: ((Int) -> Actor)? = null,
	) = MetaMenuList(
		entries, selected, { style() },
		onSelect = { selected.intValue = it; selections.add(it) },
		onActivate = { activations.add(it) },
		enabled = enabled, marker = marker, rowName = { "choice.$it" },
		wrapNavigation = wrap, confineFocus = confined,
	).apply {
		this@MetaMenuListTest.stage.addActor(this)
		setBounds(150f, 150f, prefWidth, prefHeight)
		validate()
	}

	private fun press(key: Int) {
		input.keyDown(key)
		input.keyUp(key)
	}

	@Test fun `pointer and controller use the keyboard cursor and activate exactly once`() {
		val menu = menu()
		menu.takeFocus()
		press(Keys.UP)
		assertEquals(2, selected.peekInt())
		input.keyDownFromController(MetaPlayer.ONE, Keys.DOWN)
		input.keyUpFromController(MetaPlayer.ONE, Keys.DOWN)
		assertSame(menu.rowAt(0), focus.selectedActor)
		press(Keys.DOWN)
		press(Keys.ENTER)
		assertEquals(listOf(1), activations)

		val quit = menu.rowAt(2)
		quit.fire(InputEvent().apply { type = InputEvent.Type.enter; pointer = -1 })
		assertSame(quit, focus.selectedActor)
		assertEquals(2, selected.peekInt())
		press(Keys.UP)
		assertEquals(1, selected.peekInt())

		val label = (quit as Group).children[1]
		val point = label.localToStageCoordinates(Vector2(label.width / 2f, label.height / 2f))
		assertSame(quit, stage.hit(point.x, point.y, true))
		stage.stageToScreenCoordinates(point)
		stage.touchDown(point.x.toInt(), point.y.toInt(), 0, Buttons.LEFT)
		stage.touchUp(point.x.toInt(), point.y.toInt(), 0, Buttons.LEFT)
		assertEquals(listOf(1, 2), activations)
		assertEquals(listOf(0, 2, 0, 1, 2, 1, 2), selections)
	}

	@Test fun `confirm leaves no synthetic touch focus for a later mouse release`() {
		val menu = menu()
		menu.takeFocus()
		press(Keys.ENTER)
		assertEquals(listOf(0), activations)
		assertFalse(stage.touchUp(0, 0, 0, Buttons.LEFT))
	}

	@Test fun `an external selection moves confirm with its marker while the menu owns focus`() {
		val menu = menu()
		menu.takeFocus()
		selected.intValue = 2
		assertTrue((menu.rowAt(2) as Group).children[0].isVisible)
		press(Keys.ENTER)
		assertEquals(listOf(2), activations)
		assertSame(menu.rowAt(2), focus.focusedActor.value)

		style.value = style().copy(fontType = FontType.REGULAR)
		menu.pack()
		selected.intValue = 1
		input.keyDownFromController(MetaPlayer.ONE, Keys.ENTER)
		input.keyUpFromController(MetaPlayer.ONE, Keys.ENTER)
		assertEquals(listOf(2, 1), activations)
	}

	@Test fun `selection changes respect an embedded cursor and leave other controls and modals alone`() {
		val menu = menu(confined = false, wrap = false)
		val other = MetaTextButton("More").apply { setBounds(150f, 50f, 120f, 40f) }
		stage.addActor(other)
		focus.focusFirstIn(stage.root, other)
		selected.intValue = 1
		assertSame(other, focus.selectedActor)
		menu.takeFocus()
		selected.intValue = 2
		assertSame(menu.rowAt(2), focus.selectedActor)
		press(Keys.DOWN)
		assertSame(other, focus.selectedActor)

		menu.takeFocus()
		val modal = Group()
		val action = MetaTextButton("Cancel")
		modal.addActor(action)
		stage.addActor(modal)
		focus.setModalFocus(modal, stage.root)
		focus.focusFirstIn(modal, action)
		selected.intValue = 0
		assertSame(action, focus.selectedActor)
		focus.setModalFocus(null, stage.root)
		assertSame(menu.rowAt(2), focus.selectedActor)
		assertEquals(2, selected.peekInt())
	}

	@Test fun `pointer entry beats the previous choice when another button suppresses the marker`() {
		val other = MetaTextButton("Other")
		stage.addActor(other)
		val menu = MetaMenuList(
			entries, computed { if (focus.focusedActor() === other) -1 else selected.intValue },
			onSelect = { selected.intValue = it; selections.add(it) }, onActivate = {},
		)
		stage.addActor(menu)
		menu.pack()
		menu.focusRow(2)
		focus.selectedActor = other
		assertFalse((menu.rowAt(2) as Group).children[0].isVisible)
		menu.rowAt(0).fire(InputEvent().apply { type = InputEvent.Type.enter; pointer = -1 })
		assertSame(menu.rowAt(0), focus.selectedActor)
		assertEquals(listOf(2, 0), selections)
		assertEquals(0, selected.peekInt())
		assertTrue((menu.rowAt(0) as Group).children[0].isVisible)
	}

	@Test fun `responsive type and translations preserve live rows and reserve the marker gutter`() {
		var markers = 0
		val menu = menu(marker = { markers++; Actor().apply { color.set(Color.MAGENTA) } })
		val first = menu.rowAt(0) as Group
		val second = menu.rowAt(1) as Group
		menu.focusRow(1)
		assertFalse(first.children[0].isVisible)
		assertTrue(second.children[0].isVisible)
		assertEquals(MetaColor.ACCENT, second.children[1].color)
		assertEquals(first.children[1].x, second.children[1].x)
		MetaLayout.assertValid(menu)

		style.value = style().copy(fontSize = 48, markerWidth = 22.5f, markerHeight = 32f, markerGap = 9f, rowGap = 12f)
		entries.value = listOf("Spielen", "Einstellungen", "Beenden")
		menu.pack()
		MetaLayout.assertValid(menu)
		assertEquals(3, markers)
		assertSame(second, menu.rowAt(1))
		assertSame(second, focus.selectedActor)
		assertEquals("choice.1", second.name)
		assertTrue((second.children[1] as MetaLabel).textEquals("Einstellungen"))
		assertEquals(31.5f, second.children[1].x)
		assertEquals(Color.MAGENTA, second.children[0].color)
		assertEquals(12f, first.y - second.top, .01f)
	}

	@Test fun `rebuilding preserves focus only for its owner and clearing drops the detached cursor`() {
		val menu = menu()
		menu.focusRow(2)
		val old = menu.rowAt(2)
		style.value = style().copy(fontType = FontType.REGULAR)
		assertNotSame(old, focus.selectedActor)
		assertSame(menu.rowAt(2), focus.selectedActor)
		entries.value = listOf("Only")
		assertSame(menu.rowAt(0), focus.selectedActor)
		assertEquals(0, selected.peekInt())
		entries.value = emptyList()
		assertNull(focus.focusedActor.value)
		menu.takeFocus()
		menu.activate(0)
		assertTrue(activations.isEmpty())

		val other = MetaTextButton("Other")
		stage.addActor(other)
		focus.selectedActor = other
		entries.value = listOf("Again", "Quit")
		assertSame(other, focus.focusedActor.value)
	}

	@Test fun `detaching suspends bindings and disabling or disposal prevents stale activation`() {
		val menu = menu()
		menu.takeFocus()
		menu.remove()
		assertNull(focus.focusedActor.value)
		entries.value = listOf("Continue", "Back")
		assertEquals(3, menu.children.size)
		menu.activate(1)
		stage.addActor(menu)
		menu.pack()
		assertEquals(2, menu.children.size)
		menu.takeFocus()
		enabled.value = false
		assertNull(focus.focusedActor.value)
		menu.activate(1)
		menu.focusRow(0)
		press(Keys.ENTER)
		assertTrue(activations.isEmpty())
		enabled.value = true
		menu.activate(1)
		assertEquals(listOf(0, 0, 1), selections)
		menu.dispose()
		menu.dispose()
		menu.activate(0)
		assertNull(focus.focusedActor.value)
		assertEquals(listOf(1), activations)
	}

	@Test fun `embedded menus can leave through their edges while confined menus stop there`() {
		val below = MetaTextButton("Extra").apply { setBounds(150f, 50f, 100f, 42f) }
		stage.addActor(below)
		val confined = menu(wrap = false)
		confined.focusRow(2)
		press(Keys.DOWN)
		assertSame(confined.rowAt(2), focus.selectedActor)
		confined.remove()

		val embedded = menu(confined = false, wrap = false)
		focus.focusFirstIn(stage.root, below)
		embedded.takeFocus()
		assertSame(embedded.rowAt(2), focus.selectedActor)
		press(Keys.DOWN)
		assertSame(below, focus.selectedActor)
	}
}
