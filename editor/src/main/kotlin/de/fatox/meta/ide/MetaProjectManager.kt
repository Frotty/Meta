package de.fatox.meta.ide

import com.badlogic.gdx.files.FileHandle
import com.badlogic.gdx.scenes.scene2d.EventListener
import com.badlogic.gdx.utils.Array
import com.badlogic.gdx.utils.Json
import de.fatox.meta.api.extensions.MetaLoggerFactory
import de.fatox.meta.api.extensions.writeBytesAtomic
import de.fatox.meta.api.model.MetaProjectData
import de.fatox.meta.api.ui.UIManager
import de.fatox.meta.assets.MetaData
import de.fatox.meta.assets.MetaDataKey
import de.fatox.meta.assets.get
import de.fatox.meta.injection.MetaInject.Companion.lazyInject
import de.fatox.meta.lastProjectsKey
import de.fatox.meta.ui.MetaEditorUI
import de.fatox.meta.ui.tabs.ProjectHomeTab
import java.nio.file.Paths
import kotlin.reflect.KClass

private val log = MetaLoggerFactory.logger {}

class MetaProjectManager : ProjectManager {
	private val json: Json by lazyInject()
	private val editorUI: MetaEditorUI by lazyInject()
	private val metaData: MetaData by lazyInject()
	private val uiManager: UIManager by lazyInject()

	override lateinit var currentProject: MetaProjectData
		private set
	override val hasCurrentProject: Boolean
		get() = ::currentProject.isInitialized
	override lateinit var currentProjectRoot: FileHandle
		private set
	private val onLoadListeners = Array<EventListener>()

	override fun loadProject(projectFile: FileHandle): MetaProjectData? {
		val realFile = resolveProjectFile(projectFile)
		val metaProjectData = try {
			readProjectMetadata(realFile)
		} catch (e: Exception) {
			uiManager.showToast("Failed to load project: ${e.message}")
			return null
		}
		val projectRoot = realFile.parent()
		createFolders(projectRoot)
		editorUI.closeProjectTabs()
		currentProjectRoot = projectRoot
		currentProject = metaProjectData
		try {
			val lastProjects = if (metaData.has(lastProjectsKey)) metaData[lastProjectsKey] else Array()
			if (!lastProjects.contains(realFile.path(), false)) {
				val updated = Array(lastProjects).apply { add(realFile.path()) }
				metaData.save(lastProjectsKey, updated)
			}
		} catch (failure: Exception) {
			log.warn("Could not update the recent projects list for ${realFile.path()}", failure)
		}
		for (index in 0 until onLoadListeners.size) {
			onLoadListeners[index].handle(null)
		}
		editorUI.tryCloseTab("home")
		editorUI.openTab(ProjectHomeTab(metaProjectData))
		return metaProjectData
	}

	override fun saveProject(projectData: MetaProjectData) {
		writeProject(currentProjectRoot, projectData)
		uiManager.showToast("Project saved")
	}

	override fun newProject(location: FileHandle, projectData: MetaProjectData) {
		val projectRoot = if (location.name() == projectData.name) location else location.child(projectData.name)
		require(!projectRoot.child(MetaProjectData.PROJECT_FILE_NAME).exists()) {
			"A project named '${projectData.name}' already exists in this location"
		}
		writeProject(projectRoot, projectData)
		currentProjectRoot = projectRoot
		uiManager.showToast("Project created")
	}

	override fun verifyProjectFile(file: FileHandle): Boolean = try {
		readProjectMetadata(resolveProjectFile(file))
		true
	} catch (_: Exception) {
		false
	}

	private fun resolveProjectFile(file: FileHandle): FileHandle {
		val name = MetaProjectData.PROJECT_FILE_NAME
		return if (!file.isDirectory && file.name().endsWith(name)) file else file.child(name)
	}

	private fun readProjectMetadata(file: FileHandle): MetaProjectData =
		json.fromJson(MetaProjectData::class.java, file.readString())
			?.takeIf { it.isValid } ?: error("Invalid project metadata")

	private fun writeProject(root: FileHandle, data: MetaProjectData) {
		require(data.isValid) { "Project name cannot be blank" }
		createFolders(root)
		root.child(MetaProjectData.PROJECT_FILE_NAME).writeBytesAtomic(json.toJson(data).toByteArray())
	}

	private fun createFolders(root: FileHandle) {
		root.child("assets").mkdirs()
		root.child("scenes").mkdirs()
	}

	/**
	 * Read from disk so external edits appear even when the file's modification time stays the same.
	 */
	override fun <T : Any> get(key: String, type: KClass<out T>): T =
		when (val stored = metaData.read(MetaDataKey<T>(key), type, currentProjectRoot, cached = false)) {
			is MetaData.StoredValue.Present -> stored.value
			MetaData.StoredValue.Absent -> error("Project metadata '$key' does not exist")
			is MetaData.StoredValue.Unreadable ->
				error("Project metadata '$key' exists but could not be read: ${stored.cause}")
		}

	override fun save(key: String, obj: Any): FileHandle {
		return metaData.save(MetaDataKey(key), obj, currentProjectRoot)
	}

	override fun relativize(fh: FileHandle): String {
		val pathAbsolute = Paths.get(fh.file().absolutePath)
		val pathBase = Paths.get(currentProjectRoot.file().absolutePath)
		val pathRelative = pathBase.relativize(pathAbsolute)
		return pathRelative.toString()
	}

	override fun addOnLoadListener(listener: EventListener) {
		onLoadListeners.add(listener)
	}
}
