package de.fatox.meta.desktop

import com.badlogic.gdx.ApplicationAdapter
import com.badlogic.gdx.Gdx
import com.badlogic.gdx.backends.lwjgl3.Lwjgl3Application
import com.badlogic.gdx.backends.lwjgl3.Lwjgl3ApplicationConfiguration
import com.badlogic.gdx.backends.lwjgl3.Lwjgl3ApplicationConfiguration.GLEmulation
import com.badlogic.gdx.graphics.GL20
import com.badlogic.gdx.graphics.GL30
import com.badlogic.gdx.graphics.Pixmap
import com.badlogic.gdx.graphics.g2d.SpriteBatch
import com.badlogic.gdx.graphics.glutils.FrameBuffer
import com.badlogic.gdx.graphics.glutils.ShaderProgram
import com.badlogic.gdx.utils.BufferUtils
import com.badlogic.gdx.utils.GdxRuntimeException
import com.badlogic.gdx.utils.Json
import de.fatox.meta.Meta
import de.fatox.meta.ScreenConfig
import de.fatox.meta.api.GraphicsHandler
import de.fatox.meta.api.ui.WindowConfig
import de.fatox.meta.api.graphics.RenderBufferHandle
import de.fatox.meta.api.model.RenderBufferData
import de.fatox.meta.graphics.buffer.MultisampleFBO
import de.fatox.meta.ide.MetaProjectManager
import de.fatox.meta.ide.ProjectManager
import de.fatox.meta.injection.MetaInject
import de.fatox.meta.shader.MetaFullscreenShader
import de.fatox.meta.shader.MetaShaderLibrary
import de.fatox.meta.ui.MetaSkin
import de.fatox.meta.ui.components.MetaSegmentedMeter
import kotlin.time.measureTime

/** Run explicitly with verifyEditorGraphics on a desktop with an OpenGL context. */
fun main(args: Array<String>) {
	val profile = args.single()
	val samples = if (profile == "gl33-msaa") 4 else 0
	val editor = profile.startsWith("gl33")
	val angle = profile == "angle"
	// Window callbacks must be safe before a Meta application listener has been created.
	DesktopWindowHandler().apply {
		focusGained()
		maximized(true)
		check(isMaximized)
		iconified(true)
		focusLost()
	}
	val config = Lwjgl3ApplicationConfiguration().apply {
		setInitialVisible(false)
		disableAudio(true)
		setWindowedMode(64, 64)
		setBackBufferConfig(8, 8, 8, 8, 16, 0, samples)
		if (editor) MetaDesktopGraphics.configureGL33(this)
		else check(MetaDesktopGraphics.configure2D(this, preferAngle = angle) ==
			if (angle) GLEmulation.ANGLE_GLES20 else GLEmulation.GL20)
	}
	// Reproduce a launcher that constructs the game after choosing its context. The first
	// SpriteBatch below must still compile with the selected profile, including ANGLE.
	val handler = Thread.getDefaultUncaughtExceptionHandler()
	try {
		class ProbeGame : Meta() {
			override fun config() = Unit
			override fun MetaInject.injection() = Unit
			override fun ScreenConfig.screens() = Unit
			override fun WindowConfig.windows() = Unit
		}
		ProbeGame()
	} finally {
		Thread.setDefaultUncaughtExceptionHandler(handler)
	}
	Lwjgl3Application(object : ApplicationAdapter() {
		override fun create() {
			try {
				val renderer = Gdx.gl.glGetString(GL20.GL_RENDERER)
				println("$profile renderer=$renderer")
				if (angle) check(renderer.contains("ANGLE") && renderer.contains("Direct3D11"))
				verifyMeter()
				if (editor) verifyGraphics(samples) else verifyMultisamplingGuard()
			} finally {
				MetaInject.global(clear = true) {}
				Gdx.app.exit()
			}
		}
	}, config)
}

private fun verifyMultisamplingGuard() {
	MetaInject.global { singleton<GraphicsHandler> { DesktopGraphicsHandler() } }
	val builder = MultisampleFBO.FrameBufferBuilder(16, 16)
	builder.addColorTextureAttachment(GL30.GL_RGBA8, GL20.GL_RGBA, GL20.GL_UNSIGNED_BYTE)
	val failure = runCatching { builder.build().dispose() }.exceptionOrNull()
	check(failure is GdxRuntimeException && failure.message.orEmpty().contains("OpenGL 3.2")) {
		"Expected a capability error before allocating multisample textures, got $failure"
	}
	check(Gdx.gl.glGetError() == GL20.GL_NO_ERROR)
}

private fun verifyMeter() {
	MetaSkin.initialize()
	val batch = SpriteBatch()
	try {
		val meter = MetaSegmentedMeter(4).apply {
			setBounds(0f, 0f, 64f, 16f)
			snapTo(0.75f)
			fraction = 0.25f
		}
		batch.projectionMatrix.setToOrtho2D(0f, 0f, 64f, 64f)
		// Window managers can enlarge a tiny decorated window. Sample a fixed physical viewport.
		Gdx.gl.glViewport(0, 0, 64, 64)
		clearRed(0)
		batch.begin()
		meter.draw(batch, 1f)
		batch.end()
		val pixels = BufferUtils.newByteBuffer(64 * 4)
		Gdx.gl.glReadPixels(0, 8, 64, 1, GL20.GL_RGBA, GL20.GL_UNSIGNED_BYTE, pixels)
		check(Gdx.gl.glGetError() == GL20.GL_NO_ERROR)
		fun red(x: Int) = pixels[x * 4].toInt() and 255
		check(red(8) in 95..115 && red(24) in 210..235 && red(56) in 50..70) {
			"Unexpected fill, trail or track: ${red(8)}, ${red(24)}, ${red(56)}"
		}
	} finally {
		batch.dispose()
		MetaSkin.dispose()
	}
}

private fun verifyGraphics(samples: Int) {
	for (name in listOf("lightpoint", "ssao", "ssaoblur", "composite")) {
		val shader = ShaderProgram(Gdx.files.internal("shaders/$name.vert"), Gdx.files.internal("shaders/$name.frag"))
		try {
			check(shader.isCompiled) { "$name: ${shader.log}" }
		} finally {
			shader.dispose()
		}
	}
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
