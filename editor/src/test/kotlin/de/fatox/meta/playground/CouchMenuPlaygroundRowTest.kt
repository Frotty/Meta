package de.fatox.meta.playground

import com.badlogic.gdx.scenes.scene2d.Stage
import com.badlogic.gdx.utils.viewport.ScreenViewport
import de.fatox.meta.injection.MetaInject.Companion.inject
import de.fatox.meta.reactive.ReactiveScope
import de.fatox.meta.test.MetaHeadlessUi
import de.fatox.meta.ui.MetaType
import de.fatox.meta.ui.UiControlHelper
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class CouchMenuPlaygroundRowTest {
	@Test
	fun `rows reserve their marker space and only the focused button shows its marker`() {
		MetaHeadlessUi.install()
		val scope = ReactiveScope()
		val stage = Stage(ScreenViewport()).apply { viewport.update(800, 600, true) }
		try {
			val controls = inject<UiControlHelper>()
			val large = CouchMenuPlaygroundRow("Play", MetaType.DISPLAY, 72f)
			val compact = CouchMenuPlaygroundRow("Settings", MetaType.HEADING, 54f)
			stage.addActor(large)
			stage.addActor(compact)
			large.bindFocus(scope, controls)
			compact.bindFocus(scope, controls)
			large.setBounds(0f, 90f, 320f, large.prefHeight)
			compact.setBounds(0f, 0f, 320f, compact.prefHeight)
			large.validate()
			compact.validate()
			assertEquals(72f, large.button.height)
			assertEquals(54f, compact.button.height)
			assertTrue(large.button.x > large.marker.width)
			assertEquals(large.button.x, compact.button.x)

			controls.focusFirstIn(stage.root, large.button)
			assertTrue(large.marker.isVisible)
			assertFalse(compact.marker.isVisible)
			controls.focusFirstIn(stage.root, compact.button)
			assertFalse(large.marker.isVisible)
			assertTrue(compact.marker.isVisible)
		} finally {
			scope.dispose()
			stage.dispose()
			MetaHeadlessUi.dispose()
		}
	}
}
