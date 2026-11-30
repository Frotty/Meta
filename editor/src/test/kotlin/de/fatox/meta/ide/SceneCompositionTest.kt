package de.fatox.meta.ide

import com.badlogic.gdx.files.FileHandle
import com.badlogic.gdx.utils.Json
import de.fatox.meta.api.model.MetaProjectData
import de.fatox.meta.api.model.MetaSceneData
import de.fatox.meta.api.model.MetaShaderCompData
import de.fatox.meta.injection.MetaInject
import de.fatox.meta.shader.MetaSceneHandle
import de.fatox.meta.shader.ShaderComposition
import de.fatox.meta.test.MetaHeadlessUi
import de.fatox.meta.test.RecordingUiManager
import java.nio.file.Path
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

class SceneCompositionTest {
	@Test
	fun `selecting and clearing a composition saves the path the scene reopens with`(@TempDir directory: Path) {
		MetaHeadlessUi.install(uiManager = { RecordingUiManager() })
		try {
			val json = Json()
			MetaInject.global {
				singleton(json, "default")
				singleton { AssetDiscoverer() }
			}
			val projectManager = MetaProjectManager()
			projectManager.newProject(FileHandle(directory.toFile()), MetaProjectData("project"))
			val project = projectManager.currentProjectRoot
			val sceneManager = MetaSceneManager()
			val sceneFile = project.child("scenes/test.metascene")
			val scene = MetaSceneHandle(MetaSceneData("test"), null, sceneFile)
			val compositionFile = project.child("meta/compositions/default.mco")
			val composition = ShaderComposition(compositionFile, MetaShaderCompData("default"))

			sceneManager.selectComposition(scene, composition, projectManager)
			assertSame(composition, scene.shaderComposition)
			val writtenScene = json.fromJson(MetaSceneData::class.java, sceneFile)
			assertEquals(projectManager.relativize(compositionFile), writtenScene.compositionPath)

			sceneManager.selectComposition(scene, null, projectManager)
			assertNull(scene.shaderComposition)
			assertEquals("", json.fromJson(MetaSceneData::class.java, sceneFile).compositionPath)
		} finally {
			MetaHeadlessUi.dispose()
		}
	}
}
