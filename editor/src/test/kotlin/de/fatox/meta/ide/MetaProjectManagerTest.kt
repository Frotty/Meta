package de.fatox.meta.ide

import com.badlogic.gdx.Files
import com.badlogic.gdx.Gdx
import com.badlogic.gdx.files.FileHandle
import com.badlogic.gdx.graphics.PerspectiveCamera
import com.badlogic.gdx.scenes.scene2d.Actor
import com.badlogic.gdx.scenes.scene2d.Group
import com.badlogic.gdx.scenes.scene2d.InputEvent
import com.badlogic.gdx.scenes.scene2d.ui.Window
import com.badlogic.gdx.scenes.scene2d.utils.ClickListener
import com.badlogic.gdx.utils.GdxRuntimeException
import com.badlogic.gdx.utils.Json
import de.fatox.meta.api.graphics.Renderer
import de.fatox.meta.api.model.GLShaderData
import de.fatox.meta.api.model.MetaProjectData
import de.fatox.meta.api.model.MetaSceneData
import de.fatox.meta.api.model.MetaShaderCompData
import de.fatox.meta.api.model.RenderBufferData
import de.fatox.meta.api.ui.UIManager
import de.fatox.meta.assets.MetaData
import de.fatox.meta.injection.MetaInject
import de.fatox.meta.shader.MetaFullscreenShader
import de.fatox.meta.shader.MetaShaderComposer
import de.fatox.meta.shader.MetaShaderLibrary
import de.fatox.meta.shader.ShaderComposition
import de.fatox.meta.test.MetaHeadlessUi
import de.fatox.meta.test.RecordingUiManager
import de.fatox.meta.test.toastStage
import de.fatox.meta.ui.MetaEditorUI
import de.fatox.meta.ui.components.MetaIconTextButton
import de.fatox.meta.ui.components.MetaSelectBox
import de.fatox.meta.ui.components.MetaTextButton
import de.fatox.meta.ui.dialogs.ShaderWizardDialog
import de.fatox.meta.ui.tabs.SceneTab
import de.fatox.meta.ui.tabs.WelcomeTab
import de.fatox.meta.ui.windows.AssetDiscovererWindow
import de.fatox.meta.ui.windows.ShaderComposerWindow
import java.nio.file.Path
import kotlin.reflect.KClass
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertInstanceOf
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

class MetaProjectManagerTest {
	@Test
	fun `blank project names cannot create or replace project metadata`(@TempDir directory: Path) {
		withEditor(directory) { manager, _ ->
			val root = FileHandle(directory.toFile())
			val blank = MetaProjectData("   ")
			assertThrows(IllegalArgumentException::class.java) { manager.newProject(root, blank) }
			manager.newProject(root, MetaProjectData("Project"))
			val project = manager.currentProjectRoot
			manager.loadProject(project)
			assertThrows(IllegalArgumentException::class.java) { manager.saveProject(blank) }
			assertEquals("Project", manager.loadProject(project)?.name)
		}
	}

	@Test
	fun `shader names cannot create files outside the flat discovery lists`(@TempDir directory: Path) {
		withEditor(directory) { manager, _ ->
			manager.newProject(FileHandle(directory.toFile()), MetaProjectData("Project"))
			val project = manager.currentProjectRoot
			project.child("src/test.vert").writeString("void main() {}", false)
			project.child("src/test.frag").writeString("void main() {}", false)
			manager.loadProject(project)
			val composer = MetaInject.inject<MetaShaderComposer>()
			val library = MetaInject.inject<MetaShaderLibrary>()
			for (name in listOf("Night/Rain", "Night\\Rain")) {
				assertThrows(IllegalArgumentException::class.java) { composer.newShaderComposition(name) }
				assertThrows(IllegalArgumentException::class.java) {
					library.newShader(GLShaderData(name, "src/test.vert", "src/test.frag"))
				}
			}
			assertFalse(project.child("meta/compositions/Night").exists())
			assertFalse(project.child("meta/shaders/Night").exists())
		}
	}

	@Test
	fun `opening the welcome tab does not require writable recent projects storage`(@TempDir directory: Path) {
		withEditor(directory) { _, _ ->
			val settings = FileHandle(directory.resolve("settings").toFile())
			settings.writeString("This path cannot be a directory", false)
			assertEquals("Home", WelcomeTab().tabTitle)
			assertEquals("This path cannot be a directory", settings.readString())
		}
	}

	@Test
	fun `an unwritable recent projects directory does not prevent opening a project`(@TempDir directory: Path) {
		withEditor(directory) { manager, editor ->
			val root = FileHandle(directory.toFile())
			root.child("settings").writeString("This path cannot be a directory", false)
			manager.newProject(root, MetaProjectData("Project"))
			assertEquals("Project", manager.loadProject(manager.currentProjectRoot)?.name)
			assertEquals("home@Project", editor.currentTab?.tabTitle)
		}
	}

	@Test
	fun `project file verification agrees with opening by directory or file`(@TempDir directory: Path) {
		withEditor(directory) { manager, _ ->
			val root = FileHandle(directory.toFile())
			manager.newProject(root, MetaProjectData("Project"))
			val project = manager.currentProjectRoot
			val projectFile = project.child(MetaProjectData.PROJECT_FILE_NAME)
			val unrelated = project.child("data.json").apply { writeString("{}", false) }
			assertFalse(manager.verifyProjectFile(unrelated))
			assertTrue(manager.verifyProjectFile(project))
			assertTrue(manager.verifyProjectFile(projectFile))
			assertEquals("Project", manager.loadProject(projectFile)?.name)
		}
	}

	@Test
	fun `a malformed shader does not prevent opening a project or indexing usable shaders`(@TempDir directory: Path) {
		withEditor(directory) { manager, editor ->
			val library = MetaInject.inject<MetaShaderLibrary>()
			manager.newProject(FileHandle(directory.toFile()), MetaProjectData("Project"))
			val project = manager.currentProjectRoot
			project.child("test.vert").writeString("void main() {}", false)
			project.child("test.frag").writeString("void main() {}", false)
			project.child("meta/shaders/broken.msh").writeString("null", false)
			project.child("meta/shaders/working.msh").writeString(
				Json().toJson(GLShaderData("Working", "test.vert", "test.frag")), false,
			)

			assertEquals("Project", manager.loadProject(project)?.name)
			assertEquals("home@Project", editor.currentTab?.tabTitle)
			assertEquals(listOf("Default", "Working"), library.getLoadedShaders().map { it.data.name })
		}
	}

	@Test
	fun `a malformed composition does not prevent opening other project files`(@TempDir directory: Path) {
		withEditor(directory) { manager, editor ->
			val composer = MetaInject.inject<MetaShaderComposer>()
			manager.newProject(FileHandle(directory.toFile()), MetaProjectData("Project"))
			val project = manager.currentProjectRoot
			project.child("meta/compositions/broken.mco").writeString("null", false)
			project.child("meta/compositions/working.mco").writeString(Json().toJson(MetaShaderCompData("working")), false)
			val brokenScene = project.child("scenes/broken.metascene").apply { writeString("null", false) }

			assertEquals("Project", manager.loadProject(project)?.name)
			assertEquals(listOf("working"), composer.compositions.map { it.data.name })
			MetaSceneManager().loadScene(brokenScene)
			assertEquals("home@Project", editor.currentTab?.tabTitle)
		}
	}

	@Test
	fun `saving a project preserves the loaded root after the folder is renamed`(@TempDir directory: Path) {
		withEditor(directory) { manager, _ ->
			val renamedFolder = FileHandle(directory.resolve("checked-out-project").toFile()).apply { mkdirs() }
			val projectFile = renamedFolder.child(MetaProjectData.PROJECT_FILE_NAME)
			projectFile.writeString(Json().toJson(MetaProjectData("Original")), false)
			manager.loadProject(renamedFolder)

			manager.saveProject(MetaProjectData("Renamed"))

			assertEquals(renamedFolder.path(), manager.currentProjectRoot.path())
			assertEquals("Renamed", Json().fromJson(MetaProjectData::class.java, projectFile).name)
			assertFalse(renamedFolder.child("Renamed").exists())
		}
	}

	@Test
	fun `opening a second project replaces the old project home`(@TempDir directory: Path) {
		withEditor(directory) { manager, editor ->
			val root = FileHandle(directory.toFile())
			manager.newProject(root, MetaProjectData("First"))
			manager.loadProject(root.child("First"))
			assertThrows(IllegalArgumentException::class.java) { manager.newProject(root, MetaProjectData("First")) }
			val browser = AssetDiscoverer().apply { setRoot("") }
			browser.openChild("assets")
			assertEquals("assets", browser.currentFolder?.name())
			manager.newProject(root, MetaProjectData("Second"))
			manager.loadProject(root.child("Second"))

			assertEquals(root.child("Second"), browser.currentFolder)
			assertEquals("home@Second", editor.currentTab?.tabTitle)
			assertFalse(editor.tryFocusTab("home@First"))
			assertNull(manager.loadProject(root.child("Missing")))
			assertEquals("home@Second", editor.currentTab?.tabTitle)
		}
	}

	@Test
	fun `closing a shader wizard returns file clicks to the asset browser`(@TempDir directory: Path) {
		lateinit var browser: AssetDiscovererWindow
		val ui = object : UIManager by RecordingUiManager() {
			override fun <T : Window> showWindow(windowClass: KClass<out T>): T = windowClass.java.cast(browser)
		}
		withEditor(directory, ui) { manager, _ ->
			val root = FileHandle(directory.toFile())
			manager.newProject(root, MetaProjectData("Project"))
			val project = manager.currentProjectRoot
			manager.loadProject(project)
			val file = project.child("level.metascene").apply { writeString("{}", false) }
			val opened = mutableListOf<FileHandle>()
			MetaInject.inject<AssetDiscoverer>().addOpenListener(file.extension()) { opened.add(it) }
			val stage = toastStage()
			browser = AssetDiscovererWindow().also(stage::addActor)
			val wizard = ShaderWizardDialog().also(stage::addActor)
			val choose = checkNotNull(wizard.findDescendant { it is MetaTextButton && it.text.toString() == "..." })
			val fileButton = checkNotNull(browser.findDescendant { it is MetaIconTextButton && it.text.toString() == file.name() })

			choose.click()
			wizard.remove()
			fileButton.click()
			assertEquals(listOf(file), opened)
		}
	}

	@Test
	fun `editing a copied composition saves the opened file and preserves the original`(@TempDir directory: Path) {
		withEditor(directory) { manager, _ ->
			manager.newProject(FileHandle(directory.toFile()), MetaProjectData("Project"))
			val project = manager.currentProjectRoot
			val original = project.child("meta/compositions/original.mco")
			val copy = original.sibling("copy.mco")
			val contents = Json().toJson(MetaShaderCompData("original"))
			original.writeString(contents, false)
			original.copyTo(copy)
			manager.loadProject(project)
			val composer = MetaInject.inject<MetaShaderComposer>()
			val copiedComposition = checkNotNull(composer.getComposition("copy"))
			composer.currentComposition = checkNotNull(composer.getComposition("original"))
			val window = ShaderComposerWindow().also(toastStage()::addActor)
			try {
				val selector = window.findDescendant { it is MetaSelectBox<*> } as MetaSelectBox<*>
				selector.selectedIndex = (0 until selector.items.size).first { selector.items[it].toString() == "copy" }
				assertSame(copiedComposition, composer.currentComposition)
				composer.addRenderBuffer(RenderBufferData())
				assertEquals(contents, original.readString())
				assertEquals(1, Json().fromJson(MetaShaderCompData::class.java, copy).renderBuffers.size)
			} finally {
				window.remove()
				copiedComposition.dispose()
			}
		}
	}

	@Test
	fun `scene paths prefer exact composition filenames on case-sensitive projects`(@TempDir directory: Path) {
		withEditor(directory) { manager, _ ->
			manager.newProject(FileHandle(directory.toFile()), MetaProjectData("Project"))
			manager.loadProject(manager.currentProjectRoot)
			val composer = MetaInject.inject<MetaShaderComposer>()
			val folder = manager.currentProjectRoot.child("meta/compositions")
			val upper = ShaderComposition(folder.child("City.mco"), MetaShaderCompData("City"))
			val lower = ShaderComposition(folder.child("city.mco"), MetaShaderCompData("city"))
			composer.addComposition(upper)
			composer.addComposition(lower)
			assertSame(lower, composer.getComposition("meta\\compositions\\city.mco"))
			assertSame(upper, composer.getComposition("City"))
			assertSame(upper, composer.getComposition("CITY"))
		}
	}

	@Test
	fun `adding and removing passes saves the composition immediately`(@TempDir directory: Path) {
		withEditor(directory) { manager, _ ->
			val root = FileHandle(directory.toFile())
			manager.newProject(root, MetaProjectData("Project"))
			manager.loadProject(manager.currentProjectRoot)
			val composer = MetaInject.inject<MetaShaderComposer>()
			composer.newShaderComposition("default")
			val composition = checkNotNull(composer.currentComposition)
			val geometry = composer.addRenderBuffer(RenderBufferData())
			val beforeRemoval = composer.changes.value
			composer.removeBufferHandle(geometry)

			assertEquals(beforeRemoval + 1, composer.changes.value)
			assertEquals(0, composition.bufferHandles.size)
			assertEquals(0, Json().fromJson(MetaShaderCompData::class.java, composition.compositionHandle).renderBuffers.size)

			val fullscreen = composer.addRenderBuffer(RenderBufferData().apply { inType = RenderBufferData.IN.FULLSCREEN })
			assertInstanceOf(MetaFullscreenShader::class.java, fullscreen.metaShader)
			composer.removeBufferHandle(fullscreen)
		}
	}

	@Test
	fun `a failed shader replacement keeps the working pass and its saved path`(@TempDir directory: Path) {
		withEditor(directory) { manager, _ ->
			val root = FileHandle(directory.toFile())
			manager.newProject(root, MetaProjectData("Project"))
			val project = manager.currentProjectRoot
			manager.loadProject(project)
			val composer = MetaInject.inject<MetaShaderComposer>()
			composer.newShaderComposition("default")
			val library = MetaInject.inject<MetaShaderLibrary>()
			val pass = composer.addRenderBuffer(RenderBufferData(library.defaultShaderPath))
			val workingShader = pass.metaShader
			project.child("test.vert").writeString("void main() {}", false)
			val fragment = project.child("test.frag").apply { writeString("void main() {}", false) }
			val replacement = checkNotNull(library.newShader(GLShaderData("replacement", "test.vert", "test.frag")))
			check(fragment.delete())

			try {
				assertThrows(GdxRuntimeException::class.java) { composer.changeShader(pass, replacement) }
				assertSame(workingShader, pass.metaShader)
				assertEquals(library.defaultShaderPath, pass.data.metaShaderPath)
			} finally {
				composer.removeBufferHandle(pass)
			}
		}
	}

	@Test
	fun `scenes with the same filename open independently and close on project switch`(@TempDir directory: Path) {
		withEditor(directory) { manager, editor ->
			val root = FileHandle(directory.toFile())
			manager.newProject(root, MetaProjectData("First"))
			manager.loadProject(root.child("First"))
			val composer = MetaInject.inject<MetaShaderComposer>()
			composer.newShaderComposition("default")
			assertThrows(IllegalArgumentException::class.java) { composer.newShaderComposition("default") }
			assertEquals("default", composer.currentComposition?.data?.name)
			val sceneManager = MetaSceneManager()
			val firstScene = sceneManager.createNew("same")
			assertEquals(firstScene, (editor.currentTab as SceneTab).sceneHandle)
			assertThrows(IllegalArgumentException::class.java) { sceneManager.createNew("same") }
			val otherFile = root.child("First/scenes/alternate/same.metascene")
			otherFile.writeString(Json().toJson(MetaSceneData("other")), false)
			sceneManager.loadScene(otherFile)
			assertEquals(otherFile, (editor.currentTab as SceneTab).sceneHandle.sceneFile)
			sceneManager.loadScene(firstScene.sceneFile)
			assertEquals(firstScene, (editor.currentTab as SceneTab).sceneHandle)

			manager.newProject(root, MetaProjectData("Second"))
			manager.loadProject(root.child("Second"))
			assertFalse(editor.tryFocusTab("same.metascene"))
			assertNull(composer.currentComposition)
			assertEquals(0, composer.compositions.size)
		}
	}

	private fun withEditor(directory: Path, ui: UIManager = RecordingUiManager(), test: (MetaProjectManager, MetaEditorUI) -> Unit) {
		MetaHeadlessUi.install(uiManager = { ui })
		val files = Gdx.files
		try {
			val bundledAssets = FileHandle("../assets")
			Gdx.files = object : Files by files {
				override fun internal(path: String): FileHandle = bundledAssets.child(path)
			}
			val editor = MetaEditorUI()
			val manager = MetaProjectManager()
			MetaInject.global {
				singleton(Json(), "default")
				singleton("editor-test", "gameName")
				singleton { MetaData(FileHandle(directory.resolve("settings").toFile())) }
				singleton(editor)
				singleton<ProjectManager>(manager)
				singleton { AssetDiscoverer() }
				singleton { MetaShaderLibrary() }
				singleton { MetaShaderComposer() }
				singleton { PerspectiveCamera() }
				singleton<Renderer> {
					object : Renderer {
						override fun render(x: Float, y: Float) = Unit
						override fun rebuild(width: Int, height: Int) = Unit
						override fun rebuildCache() = Unit
					}
				}
			}
			test(manager, editor)
		} finally {
			Gdx.files = files
			MetaHeadlessUi.dispose()
		}
	}

	private fun Actor.findDescendant(matches: (Actor) -> Boolean): Actor? {
		if (matches(this)) return this
		if (this is Group) {
			for (index in 0 until children.size) children[index].findDescendant(matches)?.let { return it }
		}
		return null
	}

	private fun Actor.click() {
		listeners.filterIsInstance<ClickListener>().last().clicked(InputEvent(), 0f, 0f)
	}
}
