package de.fatox.meta.playground

import com.badlogic.gdx.Input.Keys
import com.badlogic.gdx.math.Vector2
import com.badlogic.gdx.scenes.scene2d.Actor
import com.badlogic.gdx.scenes.scene2d.Group
import com.badlogic.gdx.scenes.scene2d.Stage
import com.badlogic.gdx.utils.viewport.ScreenViewport
import de.fatox.meta.injection.MetaInject.Companion.inject
import de.fatox.meta.test.DispatchingInput
import de.fatox.meta.test.MetaHeadlessUi
import de.fatox.meta.test.RecordingUiManager
import de.fatox.meta.ui.UiControlHelper
import de.fatox.meta.ui.components.MetaButtonContainer
import de.fatox.meta.ui.components.MetaCheckBox
import de.fatox.meta.ui.components.MetaSettingsSearch
import de.fatox.meta.ui.components.MetaTextField
import de.fatox.meta.ui.layout.MetaLayout
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class PlaygroundSettingsTest {
	@Test
	fun `opening a preference in the compact gallery reveals a clickable row and keeps navigation in the window`() {
		val input = DispatchingInput()
		MetaHeadlessUi.install(input = { input }, uiManager = ::RecordingUiManager)
		val stage = Stage(ScreenViewport()).apply { viewport.update(800, 600, true) }
		val focus = inject<UiControlHelper>()
		try {
			val window = ControlsPlaygroundWindow()
			stage.addActor(window)
			window.setBounds(20f, 20f, 550f, 340f)
			stage.draw()
			val searchField = window.findControl { it is MetaTextField && it.messageText == "Search settings" } as MetaTextField
			searchField.text = "toggle"
			stage.draw()
			val results = window.findControl { it is MetaSettingsSearch } as MetaSettingsSearch
			val result = results.findControl { it is MetaButtonContainer }!!
			focus.focusFirstIn(window, result)
			input.keyDown(Keys.ENTER)
			input.keyUp(Keys.ENTER)
			val checkbox = focus.selectedActor as MetaCheckBox
			assertEquals("Confirm changes", checkbox.label!!.text.toString())
			assertEquals("", searchField.text)
			stage.draw()
			MetaLayout.assertValid(checkbox)
			val center = checkbox.localToStageCoordinates(Vector2(checkbox.width / 2f, checkbox.height / 2f))
			assertSame(checkbox, stage.hit(center.x, center.y, true))
			assertTrue(checkbox.isChecked)
			input.keyDown(Keys.ENTER)
			input.keyUp(Keys.ENTER)
			assertFalse(checkbox.isChecked)
			input.keyDown(Keys.DOWN)
			input.keyUp(Keys.DOWN)
			assertEquals("Text guidance", (focus.selectedActor as MetaCheckBox).label!!.text.toString())
		} finally {
			focus.dispose()
			stage.dispose()
			MetaHeadlessUi.dispose()
		}
	}

	private fun Group.findControl(matches: (Actor) -> Boolean): Actor? {
		for (i in 0 until children.size) {
			val child = children[i]
			if (matches(child)) return child
			if (child is Group) child.findControl(matches)?.let { return it }
		}
		return null
	}
}
