package de.fatox.meta.ui.components

import com.badlogic.gdx.Input.Keys
import com.badlogic.gdx.graphics.Texture
import com.badlogic.gdx.graphics.g2d.Batch
import com.badlogic.gdx.graphics.g2d.SpriteBatch
import com.badlogic.gdx.math.Matrix4
import com.badlogic.gdx.scenes.scene2d.Stage
import com.badlogic.gdx.utils.viewport.ScreenViewport
import de.fatox.meta.injection.MetaInject.Companion.inject
import de.fatox.meta.test.MetaHeadlessUi
import de.fatox.meta.ui.MetaSpacing
import de.fatox.meta.ui.UiControlHelper
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test

class MetaSelectBoxTest {
	@BeforeEach fun setUp() = MetaHeadlessUi.install()
	@AfterEach fun tearDown() = MetaHeadlessUi.dispose()

	@Test
	fun `a translated parent at fractional scale leaves the selected text on the physical grid`() {
		val scale = 1.25f
		MetaHeadlessUi.uiScale.value = scale
		val box = object : MetaSelectBox<String>() {
			fun drawSelection(batch: Batch) = drawItem(batch, style.font, "English", 7f, 23f, 240f)
		}
		val batch = object : SpriteBatch() {
			var vertexCount = 0
			override fun draw(texture: Texture, spriteVertices: FloatArray, offset: Int, count: Int) {
				val matrix = transformMatrix.`val`
				for (i in offset until offset + count step 5) {
					val x = (spriteVertices[i] + matrix[Matrix4.M03]) * scale
					val y = (spriteVertices[i + 1] + matrix[Matrix4.M13]) * scale
					assertEquals(kotlin.math.round(x), x, 0.001f)
					assertEquals(kotlin.math.round(y), y, 0.001f)
					vertexCount++
				}
			}
		}
		try {
			batch.transformMatrix = Matrix4().setToTranslation(713f, 578f, 0f)
			box.drawSelection(batch)
			assertEquals(4 * "English".length, batch.vertexCount)
		} finally {
			batch.dispose()
		}
	}

	@Test
	fun `opening above or below leaves a gap without pushing the popup off stage`() {
		val stage = Stage(ScreenViewport()).apply { viewport.update(480, 320, true) }
		try {
			val select = MetaSelectBox<String>().apply {
				setBounds(20f, 0f, 240f, 40f)
				setMetaFocused(true)
			}
			stage.addActor(select)
			val popup = select.scrollPane
			for (count in listOf(3, 30)) {
				select.setItems(*Array(count) { "Option $it" })
				select.selectedIndex = count - 1
				for (below in listOf(true, false)) {
					select.y = if (below) stage.height - select.height - 20f else 20f
					select.showScrollPane()
					val gap = if (below) select.y - popup.top else popup.y - select.top
					assertEquals(MetaSpacing.XS, gap, 0.001f)
					assertTrue(popup.y >= 0f && popup.top <= stage.height)
					assertEquals(count == 30, popup.isScrollY)
					assertEquals(popup.maxY, popup.visualScrollY, 0.001f)
					select.hideScrollPane()
					repeat(2) { stage.act(1f) }
				}
			}
		} finally {
			stage.dispose()
		}
	}

	@Test
	fun `scrolling follows the highlighted option before it is committed`() {
		val stage = Stage(ScreenViewport()).apply { viewport.update(480, 320, true) }
		try {
			val select = MetaSelectBox<String>().apply {
				setBounds(20f, 260f, 240f, 40f)
				setItems("English", "German", "French", "Italian", "Polish", "Spanish")
				setMaxListCount(3)
			}
			stage.addActor(select)
			select.showScrollPane()
			val popup = select.scrollPane
			assertTrue(popup.maxY > 0f)
			stage.keyDown(Keys.UP)
			assertEquals("Spanish", select.list.selected)
			assertEquals(popup.maxY, popup.visualScrollY, 0.001f)
			stage.keyDown(Keys.DOWN)
			assertEquals(0f, popup.visualScrollY, 0.001f)
			stage.keyTyped('p')
			assertEquals("Polish", select.list.selected)
			assertTrue(popup.visualScrollY + popup.scrollHeight >= 5f * select.list.itemHeight)
			assertEquals("English", select.selected)
			select.hideScrollPane()
		} finally {
			stage.dispose()
		}
	}

	@Test
	fun `an empty or detached box leaves UI navigation active`() {
		val stage = Stage()
		try {
			val helper = inject<UiControlHelper>()
			val select = MetaSelectBox<String>()
			stage.addActor(select)
			select.showScrollPane()
			assertFalse(select.dropdownOpenValue.peek())
			assertTrue(helper.activated)

			select.setItems("Display", "Audio")
			select.remove()
			select.showScrollPane()
			assertFalse(select.dropdownOpenValue.peek())
			assertTrue(helper.activated)
		} finally {
			stage.dispose()
		}
	}

	@Test
	fun `removing an open dropdown restores navigation and allows reopening`() {
		val stage = Stage()
		try {
			val helper = inject<UiControlHelper>()
			val select = MetaSelectBox<String>().apply { setItems("Display", "Audio") }
			stage.addActor(select)
			select.showScrollPane()
			assertTrue(select.dropdownOpenValue.peek())
			assertFalse(helper.activated)
			assertTrue(helper.hasTransientControls)

			select.scrollPane.remove()
			assertFalse(select.dropdownOpenValue.peek())
			assertTrue(helper.activated)
			assertFalse(helper.hasTransientControls)

			select.showScrollPane()
			assertSame(stage, select.scrollPane.stage)
			assertTrue(select.dropdownOpenValue.peek())
			select.remove()
			assertFalse(select.dropdownOpenValue.peek())
			assertTrue(helper.activated)
			assertFalse(helper.hasTransientControls)
			stage.act(1f)
			stage.act(1f)
			assertNull(select.scrollPane.stage)
		} finally {
			stage.dispose()
		}
	}
}
