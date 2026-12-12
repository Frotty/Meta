package de.fatox.meta.playground

import com.badlogic.gdx.Input.Keys
import com.badlogic.gdx.scenes.scene2d.Stage
import com.badlogic.gdx.utils.viewport.ScreenViewport
import de.fatox.meta.injection.MetaInject.Companion.inject
import de.fatox.meta.input.MetaInputDevice
import de.fatox.meta.input.MetaPlayer
import de.fatox.meta.input.MetaUiAction
import de.fatox.meta.input.MetaUiInputBindings
import de.fatox.meta.test.DispatchingInput
import de.fatox.meta.test.MetaHeadlessUi
import de.fatox.meta.ui.UiControlHelper
import de.fatox.meta.ui.components.MetaPromptBar
import de.fatox.meta.ui.components.MetaSlider
import de.fatox.meta.ui.components.MetaTable
import de.fatox.meta.ui.components.MetaTextButton
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Test

class PlaygroundPromptsTest {
	@Test
	fun `slider hints follow the current axis bindings and exit paths`() {
		val input = DispatchingInput()
		MetaHeadlessUi.install(input = { input })
		val stage = Stage(ScreenViewport()).apply { viewport.update(800, 600, true) }
		try {
			val bindings = inject<MetaUiInputBindings>()
			val controls = inject<UiControlHelper>()
			val save = MetaTextButton("Save changes")
			val horizontal = MetaSlider(0f, 10f, 1f)
			val vertical = MetaSlider(0f, 10f, 1f, vertical = true).apply { setPosition(600f, 20f) }
			stage.addActor(MetaTable().apply {
				add(save)
				pack()
				setPosition(200f, 400f)
			})
			stage.addActor(MetaTable().apply {
				add(horizontal)
				pack()
				setPosition(200f, 200f)
			})
			stage.addActor(vertical)
			var entries = emptyList<MetaPromptBar.Entry>()
			val bar = MetaPromptBar().apply {
				bindEntries {
					entries = bindings.playgroundPrompts(MetaInputDevice.Keyboard, controls.focusedActor())
					entries
				}
			}
			stage.addActor(bar)
			controls.focusGallery(save)
			assertSame(save, controls.selectedActor)
			assertEquals("Activate", entries[1].label)
			input.keyDown(Keys.DOWN)
			input.keyUp(Keys.DOWN)
			assertSame(horizontal, controls.selectedActor)
			assertEquals("Adjust", entries[1].label)
			bindings.setKeyboardKeys(MetaUiAction.CONFIRM, Keys.SPACE)
			assertEquals("keyboard_space", entries[1].glyphs.single().name)
			input.keyDown(Keys.SPACE)
			input.keyUp(Keys.SPACE)
			assertEquals(listOf("Change value", "Done"), entries.map { it.label })
			assertEquals(listOf("keyboard_arrow_left", "keyboard_arrow_right"), entries.first().glyphs.map { it.name })
			assertEquals(listOf("keyboard_space", "keyboard_escape"), entries.last().glyphs.map { it.name })
			bindings.setKeyboardKeys(MetaUiAction.NAVIGATE_RIGHT, Keys.D)
			assertEquals("keyboard_d", entries.first().glyphs.last().name)

			controls.selectedActor = vertical
			assertEquals("Adjust", entries[1].label)
			input.keyDownFromController(MetaPlayer.ONE, Keys.ENTER)
			input.keyUpFromController(MetaPlayer.ONE, Keys.ENTER)
			assertEquals(listOf("keyboard_arrow_up", "keyboard_arrow_down"), entries.first().glyphs.map { it.name })
			vertical.isDisabled = true
			assertEquals(listOf("Navigate", "Back"), entries.map { it.label })
			vertical.disabledValue.booleanValue = false
			assertEquals("Adjust", entries[1].label)
		} finally {
			stage.dispose()
			MetaHeadlessUi.dispose()
		}
	}
}
