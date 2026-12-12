package de.fatox.meta.shader

import com.badlogic.gdx.files.FileHandle
import com.badlogic.gdx.utils.Array
import de.fatox.meta.api.extensions.MetaLoggerFactory
import de.fatox.meta.api.graphics.GLShaderHandle
import de.fatox.meta.api.graphics.RenderBufferHandle
import de.fatox.meta.api.model.MetaShaderCompData
import de.fatox.meta.api.model.RenderBufferData
import de.fatox.meta.ide.ProjectManager
import de.fatox.meta.injection.MetaInject.Companion.lazyInject

class ShaderComposition(val compositionHandle: FileHandle, var data: MetaShaderCompData) {
	private val shaderLibrary: MetaShaderLibrary by lazyInject()
	private val projectManager: ProjectManager by lazyInject()
	// The file name distinguishes copies with identical metadata in both composition selectors.
	private val fileName = compositionHandle.nameWithoutExtension()

	private val log = MetaLoggerFactory.logger {  }

	val bufferHandles = Array<RenderBufferHandle>()

	val outputBuffer: RenderBufferHandle?
		get() = if (bufferHandles.isEmpty) null else bufferHandles.peek()

	init {
		try {
			loadExisting()
		} catch (failure: Throwable) {
			for (index in 0 until bufferHandles.size) {
				try {
					bufferHandles[index].dispose()
				} catch (cleanupFailure: Throwable) {
					if (cleanupFailure !== failure) failure.addSuppressed(cleanupFailure)
				}
			}
			throw failure
		}
	}

	private fun loadExisting() {
		for (i in 0 until data.renderBuffers.size) {
			val renderBufferData = data.renderBuffers.get(i)
			val shader = shaderLibrary.createPassShader(renderBufferData.metaShaderPath, renderBufferData.inType)
			bufferHandles.add(RenderBufferHandle(renderBufferData, shader))
		}
		log.debug("Loaded <" + bufferHandles.size + "> buffers")
	}

	fun setType(handle: RenderBufferHandle, intype: RenderBufferData.IN) {
		replaceShader(handle, handle.data.metaShaderPath, intype)
	}

	fun addBufferHandle(bufferHandle: RenderBufferHandle) {
		if (!bufferHandles.contains(bufferHandle, true)) {
			bufferHandles.add(bufferHandle)
			data.renderBuffers.add(bufferHandle.data)
		}
	}

	override fun toString(): String = fileName

	fun removeBufferHandle(handle: RenderBufferHandle) {
		if (bufferHandles.removeValue(handle, true)) {
			data.renderBuffers.removeValue(handle.data, true)
			handle.dispose()
		}
	}

	fun setShader(handle: RenderBufferHandle, selected: GLShaderHandle) {
		val default = shaderLibrary.defaultShaderPath
		val path = if (selected === shaderLibrary.getShaderHandle(default)) {
			default
		} else projectManager.relativize(selected.shaderHandle)
		replaceShader(handle, path, handle.data.inType)
	}

	private fun replaceShader(handle: RenderBufferHandle, path: String, inputType: RenderBufferData.IN) {
		val shader = shaderLibrary.createPassShader(path, inputType)
		val previousShader = handle.metaShader
		handle.metaShader = shader
		handle.data.metaShaderPath = path
		handle.data.inType = inputType
		previousShader.dispose()
	}

	/** Releases the GL resources (framebuffers, color textures, shader programs) every buffer handle owns. */
	fun dispose() {
		for (index in 0 until bufferHandles.size) {
			bufferHandles[index].dispose()
		}
	}
}
