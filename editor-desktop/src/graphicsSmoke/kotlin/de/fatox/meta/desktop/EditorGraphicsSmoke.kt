package de.fatox.meta.desktop

import com.badlogic.gdx.ApplicationAdapter
import com.badlogic.gdx.Gdx
import com.badlogic.gdx.backends.lwjgl3.Lwjgl3Application
import com.badlogic.gdx.backends.lwjgl3.Lwjgl3ApplicationConfiguration
import com.badlogic.gdx.backends.lwjgl3.Lwjgl3ApplicationConfiguration.GLEmulation
import com.badlogic.gdx.graphics.GL20
import com.badlogic.gdx.graphics.GL30
import com.badlogic.gdx.graphics.Pixmap
import com.badlogic.gdx.graphics.glutils.FrameBuffer
import com.badlogic.gdx.utils.BufferUtils
import com.badlogic.gdx.utils.Json
import de.fatox.meta.api.GraphicsHandler
import de.fatox.meta.api.graphics.RenderBufferHandle
import de.fatox.meta.api.model.RenderBufferData
import de.fatox.meta.ide.MetaProjectManager
import de.fatox.meta.ide.ProjectManager
import de.fatox.meta.injection.MetaInject
import de.fatox.meta.shader.MetaFullscreenShader
import de.fatox.meta.shader.MetaShaderLibrary
import kotlin.time.measureTime

/** Run explicitly with verifyEditorGraphics on a desktop with an OpenGL context. */
fun main() {
	for (samples in listOf(0, 4)) {
		val config = Lwjgl3ApplicationConfiguration().apply {
			setInitialVisible(false)
			disableAudio(true)
			setWindowedMode(64, 64)
			setBackBufferConfig(8, 8, 8, 8, 16, 0, samples)
			setOpenGLEmulation(GLEmulation.GL30, 3, 2)
		}
		Lwjgl3Application(object : ApplicationAdapter() {
			override fun create() {
				try {
					verifyGraphics(samples)
				} finally {
					MetaInject.global(clear = true) {}
					Gdx.app.exit()
				}
			}
		}, config)
	}
}

private fun verifyGraphics(samples: Int) {
	MetaInject.global(clear = true) {
		singleton(Json(), "default")
		singleton<ProjectManager> { MetaProjectManager() }
		singleton<GraphicsHandler> { DesktopGraphicsHandler() }
	}
	lateinit var pass: RenderBufferHandle
	val startup = measureTime {
		val library = MetaShaderLibrary()
		val shader = MetaFullscreenShader(checkNotNull(library.getShaderHandle(library.defaultShaderPath)))
		pass = RenderBufferHandle(RenderBufferData().apply { hasDepth = true }, shader)
	}
	println("Window samples=$samples, first default shader load and compile=$startup")
	try {
		for (width in listOf(16, 32)) {
			val single = FrameBuffer(Pixmap.Format.RGBA8888, width, 16, false)
			try {
				val rebuild = measureTime { pass.rebuild(width, 16) }
				check(pass.width == width && pass.height == 16)
				repeat(2) { frame ->
					single.begin()
					clearRed(frame)
					single.end()
					checkPixel(single.framebufferHandle, width, frame, "single-sample framebuffer")

					pass.begin()
					clearRed(frame)
					pass.end()
					val readback = Gdx.gl.glGenFramebuffer()
					try {
						Gdx.gl30.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, readback)
						Gdx.gl30.glFramebufferTexture2D(GL30.GL_READ_FRAMEBUFFER, GL20.GL_COLOR_ATTACHMENT0,
							GL20.GL_TEXTURE_2D, pass.colorTextures.first().textureObjectHandle, 0)
						checkPixel(readback, width, frame, "resolved framebuffer")
					} finally {
						Gdx.gl.glDeleteFramebuffer(readback)
					}
				}
				println("Verified two frames at ${width}x16, multisample framebuffer rebuild=$rebuild")
			} finally {
				single.dispose()
			}
		}
	} finally {
		pass.dispose()
	}
}

private fun clearRed(frame: Int) {
	Gdx.gl.glClearColor(frame.toFloat(), 0f, 0f, 1f)
	Gdx.gl.glClear(GL20.GL_COLOR_BUFFER_BIT)
}

private fun checkPixel(framebuffer: Int, width: Int, frame: Int, description: String) {
	val pixel = BufferUtils.newByteBuffer(4)
	Gdx.gl30.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, framebuffer)
	try {
		Gdx.gl.glReadPixels(width / 2, 8, 1, 1, GL20.GL_RGBA, GL20.GL_UNSIGNED_BYTE, pixel)
		val red = pixel[0].toInt() and 255
		val error = Gdx.gl.glGetError()
		check(error == GL20.GL_NO_ERROR && red == frame * 255) {
			"$description at ${width}x16, frame $frame read red=$red with GL error $error"
		}
	} finally {
		Gdx.gl30.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, 0)
	}
}
