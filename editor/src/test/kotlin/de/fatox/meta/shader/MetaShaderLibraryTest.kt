package de.fatox.meta.shader

import com.badlogic.gdx.Files
import com.badlogic.gdx.Gdx
import com.badlogic.gdx.files.FileHandle
import com.badlogic.gdx.scenes.scene2d.EventListener
import com.badlogic.gdx.utils.Json
import de.fatox.meta.ide.MetaProjectManager
import de.fatox.meta.ide.ProjectManager
import de.fatox.meta.injection.MetaInject
import de.fatox.meta.test.MetaHeadlessUi
import java.nio.file.Path
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

class MetaShaderLibraryTest {
	@Test
	fun `startup and project changes retain one bundled default shader`(@TempDir directory: Path) {
		MetaHeadlessUi.install()
		val files = Gdx.files
		try {
			val bundledAssets = FileHandle("../assets")
			Gdx.files = object : Files by files {
				override fun internal(path: String): FileHandle = bundledAssets.child(path)
			}
			val projects = TestProjects()
			MetaInject.global {
				singleton(Json(), "default")
				singleton<ProjectManager>(projects)
			}

			val library = MetaShaderLibrary()
			assertEquals("shaders/Default.msh", library.defaultShaderPath)
			assertEquals("Default", library.getFirstShader().data.name)
			assertSame(library.getFirstShader(), library.getShaderHandle(library.defaultShaderPath))
			assertEquals(1, library.getLoadedShaders().size)

			val root = FileHandle(directory.toFile())
			val first = root.child("first")
			first.child("test.vert").writeString("void main() {}", false)
			first.child("test.frag").writeString("void main() {}", false)
			first.child("meta/shaders/custom.msh").writeString(
				"{name:Custom,vertexFilePath:test.vert,fragmentFilePath:test.frag}",
				false,
			)
			projects.open(first)
			library.loadProjectShaders()
			assertEquals(listOf("Default", "Custom"), library.getLoadedShaders().map { it.data.name })
			val custom = library.getLoadedShaders()[1]
			assertSame(custom, library.getShaderHandle("meta/shaders/custom.msh"))
			assertSame(custom, library.getShaderHandle("meta\\shaders\\custom.msh"))

			projects.open(root.child("second"))
			assertEquals(listOf("Default"), library.getLoadedShaders().map { it.data.name })
			assertSame(library.getFirstShader(), library.getShaderHandle(library.defaultShaderPath))
		} finally {
			Gdx.files = files
			MetaHeadlessUi.dispose()
		}
	}

	private class TestProjects : ProjectManager by MetaProjectManager() {
		private val onLoad = mutableListOf<EventListener>()
		override lateinit var currentProjectRoot: FileHandle
			private set
		override val hasCurrentProject: Boolean get() = ::currentProjectRoot.isInitialized

		override fun relativize(fh: FileHandle): String = currentProjectRoot.file().toPath().relativize(fh.file().toPath()).toString()

		override fun addOnLoadListener(listener: EventListener) {
			onLoad.add(listener)
		}

		fun open(root: FileHandle) {
			currentProjectRoot = root
			onLoad.forEach { it.handle(null) }
		}
	}
}
