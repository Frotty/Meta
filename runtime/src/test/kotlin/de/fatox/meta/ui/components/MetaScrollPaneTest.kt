package de.fatox.meta.ui.components

import com.badlogic.gdx.Input.Keys
import com.badlogic.gdx.math.Vector2
import com.badlogic.gdx.scenes.scene2d.Actor
import com.badlogic.gdx.scenes.scene2d.Group
import com.badlogic.gdx.scenes.scene2d.Stage
import com.badlogic.gdx.scenes.scene2d.ui.ScrollPane
import com.badlogic.gdx.utils.viewport.ScreenViewport
import de.fatox.meta.api.MetaInputProcessor
import de.fatox.meta.injection.MetaInject.Companion.inject
import de.fatox.meta.input.MetaPlayer
import de.fatox.meta.test.DispatchingInput
import de.fatox.meta.test.GlCallRecorder
import de.fatox.meta.test.MetaHeadlessUi
import de.fatox.meta.ui.MetaSpacing
import de.fatox.meta.ui.UiControlHelper
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertSame
import kotlin.test.assertTrue

class MetaScrollPaneTest {
	private lateinit var stage: Stage
	private lateinit var focus: UiControlHelper

	@BeforeEach fun setUp() {
		MetaHeadlessUi.install(input = { DispatchingInput() })
		stage = Stage(ScreenViewport()).apply { viewport.update(800, 600, true) }
		focus = inject()
	}

	@AfterEach fun tearDown() {
		focus.dispose()
		stage.dispose()
		MetaHeadlessUi.dispose()
	}

	@Test
	fun `arrows and d-pad reveal controls on both axes with space for the fade`() {
		val input = inject<MetaInputProcessor>()
		val content = Group().apply { setSize(640f, 480f) }
		val first = content.button(28f, 420f)
		val right = content.button(300f, 420f)
		val down = content.button(300f, 180f)
		val pane = content.inPane()
		stage.addActor(pane)
		focus.focusFirstIn(pane, first)
		input.keyDown(Keys.RIGHT)
		input.keyUp(Keys.RIGHT)
		assertSame(right, focus.selectedActor)
		assertVisible(right, pane)
		val x = pane.visualScrollX
		assertTrue(x > 0f)
		input.keyDownFromController(MetaPlayer.ONE, Keys.DOWN)
		input.keyUpFromController(MetaPlayer.ONE, Keys.DOWN)
		assertSame(down, focus.selectedActor)
		assertVisible(down, pane)
		assertEquals(x, pane.visualScrollX, "vertical navigation must not shift a visible column")
		assertTrue(pane.visualScrollY > 0f)
		focus.selectedActor = first
		assertVisible(first, pane)
	}

	@Test
	fun `focus leaves one fade of space but a short list keeps half its height clear`() {
		val content = Group().apply { setSize(240f, 480f) }
		val target = content.button(90f, 150f)
		val pane = content.inPane()
		stage.addActor(pane)
		focus.selectedActor = target
		assertEquals(MetaSpacing.XL, target.localToAscendantCoordinates(pane, Vector2()).y)
		pane.height = 80f
		focus.selectedActor = target
		assertEquals(20f, target.localToAscendantCoordinates(pane, Vector2()).y)
	}

	@Test
	fun `nested panes reveal the final bounds before the first draw and after resuming navigation`() {
		val content = Group().apply { setSize(640f, 480f) }
		val target = content.button(300f, 100f)
		val inner = content.inPane().apply { setPosition(360f, 60f) }
		val outerContent = Group().apply {
			setSize(800f, 600f)
			addActor(inner)
		}
		val outer = outerContent.inPane()
		stage.addActor(outer)
		focus.activated = false
		focus.focusFirstIn(outer, target)
		focus.activated = true
		assertVisible(target, inner)
		assertVisible(target, outer)
		// A repeated focus request must leave an already visible target in place.
		val before = target.localToStageCoordinates(Vector2())
		focus.selectedActor = target
		assertEquals(before, target.localToStageCoordinates(Vector2()))
	}

	@Test
	fun `native text focus scrolls through a fitting inner pane and a wrapped table`() {
		val field = MetaTextField("Last")
		val rows = MetaTable().apply {
			add().height(440f).row()
			add(field).width(160f).height(40f)
		}
		val pane = MetaScrollPane(MetaScrollPane(rows)).apply {
			setScrollingDisabled(true, false)
			setBounds(0f, 0f, 240f, 120f)
		}
		stage.addActor(pane)
		stage.keyboardFocus = field
		assertTrue(pane.maxY > 0f)
		assertEquals(pane.maxY, pane.visualScrollY)
		assertSame(field, stage.keyboardFocus)
	}

	@Test
	fun `pointer focus does not move clipped targets and narrow viewports give priority to the control`() {
		val content = Group().apply { setSize(480f, 340f) }
		val target = content.button(60f, 292f)
		val pane = content.inPane().apply { setSize(80f, 40f) }
		stage.addActor(pane)
		pane.validate()
		focus.focusFromPointer(target)
		assertSame(target, focus.selectedActor)
		assertEquals(0f, pane.scrollX)
		assertEquals(0f, pane.scrollY)
		focus.selectedActor = target
		assertVisible(target, pane, 4f)
	}

	@Test
	fun `wheel hands off at either limit without changing which pane gets the reverse gesture`() {
		val inner = Group().apply { setSize(200f, 480f) }.inPane().apply { setPosition(0f, 360f) }
		val outer = Group().apply { setSize(200f, 480f); addActor(inner) }.inPane()
		stage.addActor(outer)
		stage.draw()
		updateMetaScrollFocus(stage, inner.actor)
		assertTrue(stage.scrolled(0f, 1f))
		assertEquals(100f, inner.scrollY)
		assertEquals(0f, outer.scrollY)
		inner.scrollY = inner.maxY - 5f
		stage.scrolled(0f, 1f)
		assertEquals(inner.maxY, inner.scrollY)
		assertEquals(0f, outer.scrollY)
		stage.scrolled(0f, 1f)
		assertEquals(100f, outer.scrollY)
		assertSame(inner, stage.scrollFocus)
		stage.scrolled(0f, -1f)
		assertEquals(inner.maxY - 100f, inner.scrollY)
		assertEquals(100f, outer.scrollY)
		inner.scrollY = 0f
		stage.scrolled(0f, -1f)
		assertEquals(0f, outer.scrollY)
	}

	@Test
	fun `shift wheel hands off horizontally through a vertical pane and never moves it`() {
		val input = inject<MetaInputProcessor>()
		val inner = Group().apply { setSize(640f, 480f) }.inPane().apply { setPosition(0f, 360f) }
		val middle = Group().apply { setSize(200f, 480f); addActor(inner) }.inPane().apply { setPosition(0f, 360f) }
		val outer = Group().apply { setSize(640f, 480f); addActor(middle) }.inPane()
		stage.addActor(outer)
		stage.draw()
		updateMetaScrollFocus(stage, inner.actor)
		input.keyDown(Keys.SHIFT_LEFT)
		stage.scrolled(0f, 1f)
		assertEquals(100f, inner.scrollX)
		assertEquals(0f, outer.scrollX)
		inner.scrollX = inner.maxX
		stage.scrolled(0f, 1f)
		assertEquals(100f, outer.scrollX)
		outer.scrollX = outer.maxX
		stage.scrolled(0f, 1f)
		input.keyUp(Keys.SHIFT_LEFT)
		assertEquals(0f, outer.scrollY)
		assertEquals(0f, middle.scrollY)
		assertEquals(0f, inner.scrollY)
		stage.scrolled(0f, 1f)
		assertEquals(100f, inner.scrollY)
	}

	@Test
	fun `nested fades restore the batch and fitting content skips the shader`() {
		val inner = Group().apply { setSize(640f, 480f) }.inPane().apply { setPosition(0f, 360f) }
		val outer = Group().apply { setSize(640f, 480f); addActor(inner) }.inPane()
		stage.addActor(outer)
		val original = stage.batch.shader
		val nested = GlCallRecorder.record { stage.draw() }
		assertSame(original, stage.batch.shader)
		assertEquals(6, nested.callsTo("glUniform4f"), "two uniforms for outer, inner and restored outer")
		assertEquals(0, nested.callsTo("glGenFramebuffer"))
		inner.setSize(640f, 480f)
		inner.setPosition(0f, 0f)
		outer.setSize(640f, 480f)
		val fitting = GlCallRecorder.record { stage.draw() }
		assertEquals(0, fitting.callsTo("glUniform4f"))
	}

	private fun Group.button(x: Float, y: Float) = MetaTextButton("Go").also {
		it.setBounds(x, y, 64f, 32f)
		addActor(it)
	}

	private fun Group.inPane() = MetaScrollPane(null, ScrollPane.ScrollPaneStyle()).apply {
		actor = this@inPane
		setSize(200f, 120f)
	}

	private fun assertVisible(actor: Actor, pane: ScrollPane, margin: Float = MetaSpacing.XL) {
		val pos = actor.localToAscendantCoordinates(pane, Vector2())
		assertTrue(pos.x >= margin && pos.x + actor.width <= pane.scrollWidth - margin, "x = ${pos.x}")
		assertTrue(pos.y >= margin && pos.y + actor.height <= pane.scrollHeight - margin, "y = ${pos.y}")
	}
}
