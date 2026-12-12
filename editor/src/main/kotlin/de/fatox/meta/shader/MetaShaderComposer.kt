package de.fatox.meta.shader

import com.badlogic.gdx.files.FileHandle
import com.badlogic.gdx.utils.Array
import com.badlogic.gdx.utils.Json
import de.fatox.meta.api.extensions.MetaLoggerFactory
import de.fatox.meta.api.graphics.GLShaderHandle
import de.fatox.meta.api.graphics.RenderBufferHandle
import de.fatox.meta.api.model.MetaShaderCompData
import de.fatox.meta.api.model.RenderBufferData
import de.fatox.meta.ide.ProjectManager
import de.fatox.meta.injection.MetaInject.Companion.inject
import de.fatox.meta.injection.MetaInject.Companion.lazyInject
import de.fatox.meta.reactive.ReactiveValue
import de.fatox.meta.reactive.batch
import de.fatox.meta.reactive.intSignal

const val META_COMP_SUFFIX = ".mco"
const val META_COMP_PATH = "meta/compositions/"
private val log = MetaLoggerFactory.logger {}

class MetaShaderComposer {
	private val projectManager: ProjectManager by lazyInject()
	private val json: Json by lazyInject()
	// The library must register its project-load callback before compositions resolve their shaders.
	private val shaderLibrary: MetaShaderLibrary = inject()

	val compositions = Array<ShaderComposition>(2)

	/** Bumped on every composition mutation; observe via `changes.subscribe { ... }`. */
	private val _changes = intSignal(0)
	val changes: ReactiveValue<Int> get() = _changes

	private fun notifyChanged() = _changes.updateInt { it + 1 }

	var currentComposition: ShaderComposition? = null
		set(value) {
			field = value
			notifyChanged()
		}

	init {
		projectManager.addOnLoadListener {
			loadProjectCompositions()
			false
		}
		loadProjectCompositions()
	}

	fun loadProjectCompositions() {
		if (!projectManager.hasCurrentProject) return
		val compositionFiles = projectManager.currentProjectRoot.child(META_COMP_PATH)
			.list { pathname -> pathname.name.endsWith(META_COMP_SUFFIX) }
		val loaded = ArrayList<ShaderComposition>(compositionFiles.size)
		for (index in compositionFiles.indices) {
			val file = compositionFiles[index]
			try {
				val data = json.fromJson(MetaShaderCompData::class.java, file.readString()) ?: error("Invalid composition metadata")
				loaded.add(ShaderComposition(file, data))
			} catch (failure: RuntimeException) {
				log.warn("Could not load shader composition ${file.path()}", failure)
			}
		}
		batch {
			for (index in 0 until compositions.size) {
				compositions[index].dispose()
			}
			compositions.clear()
			for (index in loaded.indices) compositions.add(loaded[index])
			currentComposition = loaded.lastOrNull()
		}
	}

	fun addComposition(composition: ShaderComposition?) {
		if (composition != null) {
			compositions.add(composition)
			currentComposition = composition
		}
	}

	private fun saveComposition(composition: ShaderComposition): FileHandle {
		// Copies and renamed files can still carry the original display name.
		val path = projectManager.relativize(composition.compositionHandle)
		return projectManager.save(path, composition.data)
	}

	fun getComposition(compositionPath: String): ShaderComposition? {
		// Normalize to '/' so a path serialized on one OS (backslash on Windows) still resolves on another.
		var path = compositionPath.replace('\\', '/')
		if (!path.contains('/')) {
			path = META_COMP_PATH + path + META_COMP_SUFFIX
		}
		var fallback: ShaderComposition? = null
		for (index in 0 until compositions.size) {
			val comp = compositions[index]
			val relativizedPath = projectManager.relativize(comp.compositionHandle).replace('\\', '/')
			if (relativizedPath == path) return comp
			if (fallback == null && relativizedPath.equals(path, ignoreCase = true)) fallback = comp
		}
		return fallback
	}

	fun setType(handle: RenderBufferHandle, intype: RenderBufferData.IN) {
		if (handle.data.inType != intype) {
			currentComposition?.let {
				it.setType(handle, intype)
				saveComposition(it)
				notifyChanged()
			}
		}
	}

	fun addRenderBuffer(data: RenderBufferData): RenderBufferHandle {
		val bufferHandle = RenderBufferHandle(data, shaderLibrary.createPassShader(data.metaShaderPath, data.inType))
		currentComposition?.let {
			it.addBufferHandle(bufferHandle)
			saveComposition(it)
		}
		notifyChanged()
		return bufferHandle
	}

	fun newShaderComposition(name: String) {
		requireShaderFileName(name)
		val fileHandle = projectManager.currentProjectRoot.child(META_COMP_PATH + name + META_COMP_SUFFIX)
		require(!fileHandle.exists()) { "A shader composition named '$name' already exists" }
		val metaShaderCompData = MetaShaderCompData(name)
		val shaderComposition = ShaderComposition(fileHandle, metaShaderCompData)
		saveComposition(shaderComposition)
		addComposition(shaderComposition)
	}

	fun removeBufferHandle(handle: RenderBufferHandle) {
		currentComposition?.let {
			it.removeBufferHandle(handle)
			saveComposition(it)
			notifyChanged()
		}
	}

	fun changeShader(handle: RenderBufferHandle, selected: GLShaderHandle) {
		if (shaderLibrary.getShaderHandle(handle.data.metaShaderPath) != selected) {
			currentComposition?.let {
				it.setShader(handle, selected)
				saveComposition(it)
				notifyChanged()
			}
		}
	}

	fun changeDepth(handle: RenderBufferHandle, selected: Boolean) {
		if (handle.data.hasDepth != selected) {
			currentComposition?.let {
				handle.data.hasDepth = selected
				saveComposition(it)
				notifyChanged()
			}
		}
	}
}
