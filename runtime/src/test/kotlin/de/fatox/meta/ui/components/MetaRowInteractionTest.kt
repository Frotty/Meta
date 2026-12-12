package de.fatox.meta.ui.components

import com.badlogic.gdx.math.Vector2
import com.badlogic.gdx.scenes.scene2d.Actor
import com.badlogic.gdx.scenes.scene2d.InputEvent
import com.badlogic.gdx.scenes.scene2d.ui.Button
import com.badlogic.gdx.scenes.scene2d.utils.BaseDrawable
import com.badlogic.gdx.utils.Array
import de.fatox.meta.api.extensions.onChange
import de.fatox.meta.test.MetaHeadlessUi
import de.fatox.meta.test.toastStage
import de.fatox.meta.ui.MetaButtonTier
import de.fatox.meta.ui.MetaSkin
import de.fatox.meta.ui.layout.MetaLayout
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotSame
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test

class MetaRowInteractionTest {
	@BeforeEach fun setUp() = MetaHeadlessUi.install()
	@AfterEach fun tearDown() = MetaHeadlessUi.dispose()

	@Test
	fun `label square and whitespace share one checkbox without moving its caption`() {
		val box = MetaCheckBox("Controller hints")
		val stage = toastStage()
		stage.addActor(box)
		box.setSize(300f, 40f)
		box.validate()
		MetaLayout.assertValid(box)
		val label = requireNotNull(box.label)
		val labelX = label.x
		var changes = 0
		box.onChange { changes++ }

		for (x in listOf(labelX + 6f, box.width - 4f, 16f)) {
			val before = box.isChecked
			box.clickAt(x)
			box.validate()
			assertEquals(!before, box.checkedValue.peek())
			assertEquals(!before, box.children.first().isVisible)
			assertEquals(labelX, label.x)
		}
		assertEquals(3, changes)
		box.checkedValue.value = false
		assertFalse(box.isChecked)
		assertEquals(3, changes)
		box.disabledValue.value = true
		assertNull(box.hit(labelX + 6f, 20f, true))
		box.setSize(110f, 40f)
		box.validate()
		MetaLayout.assertValid(box, checkClipping = false) // The caption ellipsizes within the row.
	}

	@Test
	fun `a trailing help action does not toggle the labeled checkbox`() {
		val box = MetaCheckBox("Hints", initialChecked = true)
		val help = MetaImageButton("ri-information-line")
		var actions = 0
		help.onChange { actions++ }
		box.add(help).size(32f)
		toastStage().addActor(box)
		box.setSize(220f, 40f)
		box.validate()
		help.clickAt(16f)
		assertEquals(1, actions)
		assertTrue(box.checkedValue.peek())
	}

	@Test
	fun `leading and trailing icon actions fit inside the row dividers at both densities`() {
		for (density in MetaActionRowDensity.entries) {
			val left = MetaImageButton("ri-eye-line", size = 18)
			val right = MetaImageButton("ri-menu-line")
			val row = MetaActionRow("Lighting", leading = left, interactiveLeading = true,
				trailing = right, interactiveTrailing = true, density = density)
			row.setSize(240f, density.height)
			MetaLayout.assertValid(row)
			for (button in listOf(left, right)) {
				val bottom = button.localToAscendantCoordinates(row, Vector2()).y
				assertEquals(density.verticalPad, bottom)
				assertEquals(density.height - density.verticalPad, bottom + button.height)
			}
		}
	}

	@Test
	fun `selection remains visible as focus moves and repeated activation keeps it checked`() {
		val list = MetaActionList<String> { item, select -> MetaActionRow(item).onActivate(select) }
		list.submit(listOf("First", "Second"))
		val stage = toastStage()
		stage.addActor(list)
		list.setSize(260f, 130f)
		list.validate()
		val first = list.rowsTable.children[0] as MetaActionRow
		val second = list.rowsTable.children[1] as MetaActionRow
		val button = first.children.first() as MetaButtonContainer
		val other = second.children.first() as MetaButtonContainer
		val skin = MetaSkin.skin()
		assertSame(skin.getDrawable("meta.list.row.up"), button.style.up)
		assertSame(skin.getDrawable("meta.list.row.over"), button.style.over)
		assertNotSame(button.style.up, MetaButtonContainer(MetaButtonTier.TERTIARY).style.up)

		list.selectedItemValue.value = "First"
		button.setMetaFocused(true)
		assertSame(skin.getDrawable("meta.button.checkedFocus"), button.background)
		button.setMetaFocused(false)
		other.setMetaFocused(true)
		assertSame(skin.getDrawable("meta.button.checked"), button.background)
		assertSame(skin.getDrawable("meta.button.focus"), other.background)
		repeat(2) {
			button.clickAt(30f)
			assertEquals("First", list.selectedItemValue.peek())
			assertTrue(button.checkedValue.peek())
			assertTrue(button.isChecked)
		}
		other.clickAt(30f)
		assertTrue(other.isChecked)
		assertFalse(button.isChecked)
	}

	@Test
	fun `list rebuilds keep selection by item and respect custom row artwork`() {
		val normal = BaseDrawable()
		val selected = BaseDrawable()
		val focusedSelection = BaseDrawable()
		val items = Array.with("First", "Second")
		val list = MetaListView(object : MetaArrayAdapter<String, MetaButtonContainer>(items) {
			override fun createView(item: String) = MetaButtonContainer(MetaButtonTier.TERTIARY).apply {
				style = Button.ButtonStyle(style).apply {
					up = normal
					checked = selected
					checkedFocused = focusedSelection
				}
			}
		})
		list.selectItem("Second")
		items.reverse()
		list.rebuildView()
		val row = list.mainTable.children.first() as MetaButtonContainer
		assertTrue(row.isChecked)
		assertSame(normal, row.style.up)
		row.setMetaFocused(true)
		assertSame(focusedSelection, row.background)
		row.setMetaFocused(false)
		assertSame(selected, row.background)

		items.removeIndex(0)
		list.rebuildView()
		assertNull(list.selectedItemValue.peek())
		assertFalse((list.mainTable.children.first() as MetaButtonContainer).isChecked)
		list.dispose()
	}

	@Test
	fun `list view controls selection without taking clicks from nested actions`() {
		val action = MetaImageButton("ri-menu-line")
		var actions = 0
		action.onChange { actions++ }
		val list = MetaListView(object : MetaArrayAdapter<String, MetaButtonContainer>(Array.with("First")) {
			override fun createView(item: String) = MetaButtonContainer(MetaButtonTier.TERTIARY).apply {
				add(MetaLabel(item)).growX()
				add(action).size(32f)
			}
		})
		val stage = toastStage()
		stage.addActor(list.mainTable)
		list.mainTable.setSize(280f, 90f)
		list.mainTable.validate()
		val row = list.mainTable.children.first() as MetaButtonContainer
		var activations = 0
		list.setItemClickListener { activations++ }
		action.clickAt(16f)
		assertEquals(1, actions)
		assertNull(list.selectedItemValue.peek())
		repeat(2) {
			row.clickAt(24f)
			assertTrue(row.isChecked)
			assertEquals("First", list.selectedItemValue.peek())
		}
		assertEquals(2, activations)
		row.isDisabled = true
		assertNull(row.hit(24f, row.height / 2f, true))
		list.dispose()
	}

	private fun Actor.clickAt(x: Float) {
		val point = localToStageCoordinates(Vector2(x, height / 2f))
		val hit = requireNotNull(stage.hit(point.x, point.y, true))
		for (type in listOf(InputEvent.Type.touchDown, InputEvent.Type.touchUp)) {
			hit.fire(InputEvent().apply {
				this.type = type
				this.stage = hit.stage
				stageX = point.x
				stageY = point.y
				pointer = 0
				button = 0
			})
		}
	}
}
