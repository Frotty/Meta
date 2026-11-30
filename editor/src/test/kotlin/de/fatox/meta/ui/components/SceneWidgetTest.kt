package de.fatox.meta.ui.components

import com.badlogic.gdx.files.FileHandle
import com.badlogic.gdx.scenes.scene2d.Stage
import de.fatox.meta.api.graphics.Renderer
import de.fatox.meta.api.model.MetaSceneData
import de.fatox.meta.reactive.intSignal
import de.fatox.meta.shader.MetaSceneHandle
import de.fatox.meta.test.MetaHeadlessUi
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class SceneWidgetTest {
	@Test
	fun `only the attached scene rebuilds its framebuffer when compositions change`() {
		MetaHeadlessUi.install()
		try {
			val stage = Stage()
			try {
				val renderer = RecordingRenderer()
				val changes = intSignal(0)
				val firstScene = SceneWidget(MetaSceneHandle(MetaSceneData(), null, FileHandle("first.metascene")), renderer, changes)
				val secondScene = SceneWidget(MetaSceneHandle(MetaSceneData(), null, FileHandle("second.metascene")), renderer, changes)
				firstScene.setSize(320f, 240f)
				secondScene.setSize(640f, 480f)
				stage.addActor(firstScene)
				stage.draw()
				assertEquals(listOf(320 to 240), renderer.sizes)

				changes.intValue = 1
				stage.draw()
				assertEquals(listOf(320 to 240, 320 to 240), renderer.sizes)

				firstScene.remove()
				stage.addActor(secondScene)
				changes.intValue = 2
				firstScene.validate()
				stage.draw()
				assertEquals(listOf(320 to 240, 320 to 240, 640 to 480), renderer.sizes)
			} finally {
				stage.dispose()
			}
		} finally {
			MetaHeadlessUi.dispose()
		}
	}

	private class RecordingRenderer : Renderer {
		val sizes = mutableListOf<Pair<Int, Int>>()

		override fun render(x: Float, y: Float) = Unit
		override fun rebuildCache() = Unit
		override fun rebuild(width: Int, height: Int) {
			sizes.add(width to height)
		}
	}
}
