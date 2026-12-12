package de.fatox.meta.shader

import com.badlogic.gdx.Gdx
import com.badlogic.gdx.files.FileHandle
import com.badlogic.gdx.utils.Array
import com.badlogic.gdx.utils.Json
import com.badlogic.gdx.utils.ObjectMap
import de.fatox.meta.api.extensions.MetaLoggerFactory
import de.fatox.meta.api.graphics.GLShaderHandle
import de.fatox.meta.api.graphics.MetaGLShader
import de.fatox.meta.api.model.GLShaderData
import de.fatox.meta.api.model.RenderBufferData
import de.fatox.meta.ide.ProjectManager
import de.fatox.meta.injection.MetaInject.Companion.lazyInject
import de.fatox.meta.reactive.ReactiveValue
import de.fatox.meta.reactive.intSignal

private const val META_SHADER_SUFFIX = ".msh"
private const val INTERNAL_SHADER_PATH = "meta/shaders"
private const val DEFAULT_SHADER_PATH = "shaders/Default.msh"
private val log = MetaLoggerFactory.logger {}

// Project loading discovers shaders and compositions directly in their respective folders.
internal fun requireShaderFileName(name: String) {
	require(name.isNotBlank() && '/' !in name && '\\' !in name) { "Enter a file name without folder separators" }
}

class MetaShaderLibrary {
	private val projectManager: ProjectManager by lazyInject()
	private val json: Json by lazyInject()

	private val loadedShaders = ObjectMap<String, GLShaderHandle>()
	private val metaShaders = Array<GLShaderHandle>()

	/** Bumped whenever the set of loaded shaders changes; observe via `changes.subscribe { ... }`. */
	private val _changes = intSignal(0)
	val changes: ReactiveValue<Int> get() = _changes

	private fun notifyChanged() = _changes.updateInt { it + 1 }

	val defaultShaderPath: String
		get() = DEFAULT_SHADER_PATH

	init {
		projectManager.addOnLoadListener {
			reloadProjectShaders()
			false
		}
		reloadProjectShaders()
	}

	private fun reloadProjectShaders() {
		loadedShaders.clear()
		metaShaders.clear()
		val defaultShader = requireNotNull(loadShader(Gdx.files.internal(DEFAULT_SHADER_PATH), false)) {
			"Bundled default shader is missing its vertex or fragment source"
		}
		loadedShaders.put(DEFAULT_SHADER_PATH, defaultShader)
		loadProjectShaders()
	}

	fun loadShader(shaderHandle: FileHandle, projectFile: Boolean): GLShaderHandle? {
		val shaderData = json.fromJson(GLShaderData::class.java, shaderHandle.readString()) ?: return null
		val vertexPath = shaderData.vertexFilePath.replace('\\', '/')
		val fragmentPath = shaderData.fragmentFilePath.replace('\\', '/')
		val vertHandle = if (projectFile) projectManager.currentProjectRoot.child(vertexPath) else Gdx.files.internal(vertexPath)
		val fragHandle = if (projectFile) projectManager.currentProjectRoot.child(fragmentPath) else Gdx.files.internal(fragmentPath)
		if (vertHandle.exists() && !vertHandle.isDirectory && fragHandle.exists() && !fragHandle.isDirectory) {
			val handle = GLShaderHandle(shaderHandle, vertHandle, fragHandle, shaderData)
			val key = (if (projectFile) projectManager.relativize(shaderHandle) else shaderHandle.path()).replace('\\', '/')
			val previous = loadedShaders.put(key, handle)
			val index = metaShaders.indexOf(previous, true)
			if (index >= 0) metaShaders[index] = handle else metaShaders.add(handle)
			return handle
		}
		return null
	}

	fun newShader(data: GLShaderData): GLShaderHandle? {
		requireShaderFileName(data.name)
		val key = INTERNAL_SHADER_PATH + "/" + data.name + META_SHADER_SUFFIX
		val root = projectManager.currentProjectRoot
		require(!root.child(key).exists()) { "A shader named '${data.name}' already exists" }
		val vertex = root.child(data.vertexFilePath.replace('\\', '/'))
		val fragment = root.child(data.fragmentFilePath.replace('\\', '/'))
		if (!vertex.exists() || vertex.isDirectory || !fragment.exists() || fragment.isDirectory) return null
		val newShaderHandle = projectManager.save(key, data)
		val loadShader = loadShader(newShaderHandle, true)
		notifyChanged()
		return loadShader
	}


	fun getLoadedShaders(): Array<GLShaderHandle> {
		return metaShaders
	}

	fun getFirstShader(): GLShaderHandle {
		return metaShaders.first()
	}

	fun getShaderHandle(metaShaderPath: String): GLShaderHandle? = loadedShaders[metaShaderPath.replace('\\', '/')]

	internal fun createPassShader(path: String, inputType: RenderBufferData.IN): MetaGLShader {
		val handle = getShaderHandle(path) ?: getFirstShader()
		val shader = when (inputType) {
			RenderBufferData.IN.GEOMETRY -> MetaGeoShader(handle)
			RenderBufferData.IN.FULLSCREEN -> MetaFullscreenShader(handle)
		}
		try {
			shader.init()
		} catch (failure: Throwable) {
			try {
				shader.dispose()
			} catch (cleanupFailure: Throwable) {
				if (cleanupFailure !== failure) failure.addSuppressed(cleanupFailure)
			}
			throw failure
		}
		return shader
	}

	fun loadProjectShaders() {
		if (projectManager.hasCurrentProject) {
			val shaderFolder = projectManager.currentProjectRoot.child(INTERNAL_SHADER_PATH)
			if (shaderFolder.exists()) {
				val shaderFiles = shaderFolder.list { pathname -> pathname.name.endsWith(META_SHADER_SUFFIX) }
				for (index in shaderFiles.indices) {
					val file = shaderFiles[index]
					try {
						if (loadShader(file, true) == null) log.warn("Could not load project shader ${file.path()}")
					} catch (failure: RuntimeException) {
						log.warn("Could not load project shader ${file.path()}", failure)
					}
				}
			}
		}
		notifyChanged()
	}
}
