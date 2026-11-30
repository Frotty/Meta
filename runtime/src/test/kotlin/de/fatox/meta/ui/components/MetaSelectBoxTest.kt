package de.fatox.meta.ui.components

import com.badlogic.gdx.scenes.scene2d.Stage
import de.fatox.meta.injection.MetaInject.Companion.inject
import de.fatox.meta.test.MetaHeadlessUi
import de.fatox.meta.ui.UiControlHelper
import org.junit.jupiter.api.AfterEach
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
