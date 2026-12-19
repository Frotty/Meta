package de.fatox.meta.api.graphics

import com.badlogic.gdx.Gdx
import com.badlogic.gdx.graphics.GL20
import com.badlogic.gdx.graphics.GL30
import com.badlogic.gdx.graphics.Texture
import com.badlogic.gdx.graphics.glutils.FrameBuffer
import com.badlogic.gdx.utils.Array
import de.fatox.meta.api.extensions.MetaLoggerFactory
import de.fatox.meta.api.extensions.debug
import de.fatox.meta.api.model.RenderBufferData
import de.fatox.meta.graphics.buffer.MetaFrameBuffer
import de.fatox.meta.graphics.buffer.MultisampleFBO
import de.fatox.meta.graphics.buffer.NoMetaFrameBuffer

private val log = MetaLoggerFactory.logger {}
private val emptyArray: Array<out Texture> = Array(0)

class RenderBufferHandle(var data: RenderBufferData, var metaShader: MetaGLShader) {

	private var metaFrameBuffer: MetaFrameBuffer = NoMetaFrameBuffer
	private var resolveTarget: FrameBuffer? = null
	private var gl: GL20? = null
	private var colorCount = 0
	private var depth = false
	var colorTextures: Array<out Texture> = emptyArray
		private set

	/** Reuse this pass across unrelated composition edits. [rebuild] still forces replacement. */
	fun ensureAttachments(width: Int, height: Int) {
		val source = metaFrameBuffer as? MultisampleFBO
		if (source != null && gl === Gdx.gl20 && resolveTarget === source.nonMultisampledFbo &&
			source.width == width && source.height == height &&
			colorCount == metaShader.shaderHandle.targets.size && depth == data.hasDepth
		) return
		rebuild(width, height)
	}

	fun rebuild(width: Int, height: Int) {
		log.debug { "rebuilt width=$width height=$height" }
		val targetsNum = metaShader.shaderHandle.targets.size
		val builder = MultisampleFBO.FrameBufferBuilder(width, height)
		repeat(targetsNum) {
			builder.addColorTextureAttachment(GL30.GL_RGBA8, GL30.GL_RGBA, GL30.GL_UNSIGNED_BYTE)
		}
		if (data.hasDepth) {
			builder.addDepthTextureAttachment(GL30.GL_DEPTH_COMPONENT32F, GL30.GL_FLOAT)
		}
		val source = builder.build()
		val textures = try {
			val target = checkNotNull(source.nonMultisampledFbo) { "Framebuffer has no resolve target" }
			if (targetsNum > 1) target.textureAttachments else Array.with(target.colorBufferTexture)
		} catch (failure: Throwable) {
			source.dispose()
			throw failure
		}
		val previous = metaFrameBuffer
		metaFrameBuffer = source
		resolveTarget = source.nonMultisampledFbo
		gl = Gdx.gl20
		colorCount = targetsNum
		depth = data.hasDepth
		colorTextures = textures
		previous.dispose()
	}

	val height: Int
		get() = metaFrameBuffer.height

	val width: Int
		get() = metaFrameBuffer.width


	fun begin() {
		metaFrameBuffer.begin()
	}

	fun end() {
		metaFrameBuffer.end()
		val source = metaFrameBuffer as? MultisampleFBO ?: return
		source.resolveAttachments(requireNotNull(source.nonMultisampledFbo))
	}

	@Deprecated("Viewport coordinates were never applied; use end()", ReplaceWith("end()"))
	fun end(@Suppress("UNUSED_PARAMETER") x: Float, @Suppress("UNUSED_PARAMETER") y: Float) = end()

	fun getFBO(): Int = metaFrameBuffer.getFBO()

	fun dispose() {
		metaFrameBuffer.dispose()
		metaFrameBuffer = NoMetaFrameBuffer
		resolveTarget = null
		colorTextures = emptyArray
		gl = null
		metaShader.dispose()
	}
}
