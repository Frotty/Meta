package de.fatox.meta.ide

import com.badlogic.gdx.files.FileHandle
import com.badlogic.gdx.utils.Array
import com.badlogic.gdx.utils.ObjectMap
import de.fatox.meta.injection.MetaInject.Companion.lazyInject
import de.fatox.meta.reactive.ReactiveValue
import de.fatox.meta.reactive.intSignal

class AssetDiscoverer {
	private val projectManager: ProjectManager by lazyInject()
	private val revision = intSignal(0)
	internal val changes: ReactiveValue<Int> get() = revision

	var root: FileHandle? = null
		private set
	var currentFolder: FileHandle? = null
		private set
	var currentChildFolders: Array<FileHandle>? = null
		private set
	var currentChildFiles: Array<FileHandle>? = null
		private set
	private val fileOpenListeners = ObjectMap<String, AssetOpenListener>()
	private var followsProject = false

	fun openFolder(fileHandle: FileHandle?) {
		currentFolder = fileHandle
		refresh()
	}

	fun openChild(name: String?) {
		if (name.isNullOrEmpty()) return
		val child = currentFolder?.child(name) ?: return
		if (child.isDirectory) openFolder(child)
	}

	fun refresh() {
		val folders = Array<FileHandle>()
		val files = Array<FileHandle>()
		val children = currentFolder?.list() ?: emptyArray()
		for (index in children.indices) {
			val child = children[index]
			if (child.isDirectory) {
				folders.add(child)
			} else {
				files.add(child)
			}
		}
		currentChildFolders = folders
		currentChildFiles = files
		revision.updateInt { it + 1 }
	}

	fun openFile(fileHandle: FileHandle) {
		fileOpenListeners.get(fileHandle.extension())?.onOpen(fileHandle)
	}

	fun addOpenListener(extension: String, listener: AssetOpenListener) {
		fileOpenListeners.put(extension, listener)
	}

	fun setRoot(path: String) {
		if (!followsProject) {
			followsProject = true
			projectManager.addOnLoadListener {
				setRoot("")
				false
			}
		}
		val projectRoot = projectManager.currentProjectRoot
		setRoot(if (path.isEmpty()) projectRoot else projectRoot.child(path))
	}

	fun setRoot(root: FileHandle?) {
		this.root = root
		currentFolder = root
		refresh()
	}
}
