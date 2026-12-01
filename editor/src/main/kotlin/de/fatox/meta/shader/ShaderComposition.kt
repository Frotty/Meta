package de.fatox.meta.shader

import com.badlogic.gdx.files.FileHandle
import com.badlogic.gdx.utils.Array
import de.fatox.meta.api.extensions.MetaLoggerFactory
import de.fatox.meta.api.graphics.GLShaderHandle
import de.fatox.meta.api.graphics.MetaGLShader
import de.fatox.meta.api.graphics.RenderBufferHandle
import de.fatox.meta.api.model.MetaShaderCompData
import de.fatox.meta.api.model.RenderBufferData
import de.fatox.meta.ide.ProjectManager
import de.fatox.meta.injection.MetaInject.Companion.lazyInject

class ShaderComposition(val compositionHandle: FileHandle, var data: MetaShaderCompData) {
	private val shaderLibrary: MetaShaderLibrary by lazyInject()
	private val projectManager: ProjectManager by lazyInject()

	private val log = MetaLoggerFactory.logger {  }

	val bufferHandles = Array<RenderBufferHandle>()

	val outputBuffer: RenderBufferHandle?
		get() = if (bufferHandles.isEmpty) null else bufferHandles.peek()

	init {
		loadExisting()
	}

	private fun loadExisting() {
		for (i in 0 until data.renderBuffers.size) {
			val renderBufferData = data.renderBuffers.get(i)
			bufferHandles.add(RenderBufferHandle(renderBufferData, assignShader(renderBufferData)))
		}
		log.debug("Loaded <" + bufferHandles.size + "> buffers")
	}

	private fun assignShader(renderBufferData: RenderBufferData): MetaGLShader {
		val metaShaderHandle = shaderLibrary.getShaderHandle(renderBufferData.metaShaderPath) ?: shaderLibrary.getFirstShader()
		return when (renderBufferData.inType) {
			RenderBufferData.IN.GEOMETRY -> {
				val metaGeoShader = MetaGeoShader(metaShaderHandle)
				metaGeoShader.init()
				metaGeoShader
			}
			RenderBufferData.IN.FULLSCREEN -> {
				val metaFSShader = MetaFullscreenShader(metaShaderHandle)
				metaFSShader.init()
				metaFSShader
			}
		}
	}

	fun setType(handle: RenderBufferHandle, intype: RenderBufferData.IN) {
		handle.data.inType = intype
		handle.metaShader.dispose()
		handle.metaShader = assignShader(handle.data)
	}

	fun addBufferHandle(bufferHandle: RenderBufferHandle) {
		if (!bufferHandles.contains(bufferHandle, true)) {
			bufferHandles.add(bufferHandle)
			data.renderBuffers.add(bufferHandle.data)
		}
	}

	override fun toString(): String {
		return data.name
	}

	fun removeBufferHandle(handle: RenderBufferHandle) {
		if (bufferHandles.removeValue(handle, true)) {
			data.renderBuffers.removeValue(handle.data, true)
			handle.dispose()
		}
	}

	fun setShader(handle: RenderBufferHandle, selected: GLShaderHandle) {
		val default = shaderLibrary.defaultShaderPath
		handle.data.metaShaderPath = if (selected === shaderLibrary.getShaderHandle(default)) {
			default
		} else projectManager.relativize(selected.shaderHandle)
		handle.metaShader.dispose()
		handle.metaShader = assignShader(handle.data)
	}

	/** Releases the GL resources (framebuffers, color textures, shader programs) every buffer handle owns. */
	fun dispose() {
		for (index in 0 until bufferHandles.size) {
			bufferHandles[index].dispose()
		}
	}
}
