package de.fatox.meta.graphics.buffer

import com.badlogic.gdx.Gdx
import com.badlogic.gdx.Graphics
import com.badlogic.gdx.files.FileHandle
import com.badlogic.gdx.graphics.Camera
import com.badlogic.gdx.graphics.GL20
import com.badlogic.gdx.graphics.GL30
import com.badlogic.gdx.graphics.g3d.Renderable
import com.badlogic.gdx.graphics.g3d.utils.RenderContext
import com.badlogic.gdx.graphics.glutils.GLFrameBuffer.FrameBufferBuilder
import de.fatox.meta.api.GraphicsHandler
import de.fatox.meta.api.NoGraphicsHandler
import de.fatox.meta.api.graphics.GLShaderHandle
import de.fatox.meta.api.graphics.MetaGLShader
import de.fatox.meta.api.graphics.RenderBufferHandle
import de.fatox.meta.api.model.GLShaderData
import de.fatox.meta.api.model.RenderBufferData
import de.fatox.meta.injection.MetaInject
import de.fatox.meta.test.GdxTestEnvironment
import de.fatox.meta.test.HeadlessGL20
import java.lang.reflect.Proxy
import java.nio.IntBuffer
import java.nio.file.Path
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotSame
import kotlin.test.assertSame
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

class RenderBufferResolveTest {
	@Test
	fun `ending an MRT pass restores the viewport in backbuffer pixels`() {
		GdxTestEnvironment.ensure()
		HeadlessGL20.install()
		val gl = Gdx.gl20
		val graphics = Gdx.graphics
		var viewport = emptyList<Int>()
		val recorder = Proxy.newProxyInstance(GL20::class.java.classLoader, arrayOf(GL20::class.java)) { _, method, args ->
			if (method.name == "glViewport") viewport = args.map { it as Int }
			method.invoke(gl, *(args ?: emptyArray()))
		} as GL20
		Gdx.graphics = object : Graphics by graphics {
			override fun getWidth() = 640
			override fun getHeight() = 360
			override fun getBackBufferWidth() = 1280
			override fun getBackBufferHeight() = 720
		}
		Gdx.gl20 = recorder
		Gdx.gl = recorder
		MetaInject.global(clear = true) { singleton<GraphicsHandler> { NoGraphicsHandler } }
		try {
			val framebuffer = MRTFrameBuffer(32, 16, 1, false)
			try {
				framebuffer.begin()
				assertEquals(listOf(0, 0, 32, 16), viewport)
				framebuffer.end()
				assertEquals(listOf(0, 0, 1280, 720), viewport)
				framebuffer.end(1, 2, 24, 12)
				assertEquals(listOf(1, 2, 24, 12), viewport)
			} finally {
				framebuffer.dispose()
			}
		} finally {
			MetaInject.global(clear = true) {}
			Gdx.graphics = graphics
			HeadlessGL20.uninstall()
		}
	}

	@Test
	fun `completed passes resolve every color and only configured depth after drawing`(@TempDir directory: Path) {
		GdxTestEnvironment.ensure()
		HeadlessGL20.install()
		val gl = Gdx.gl20
		val graphics = Gdx.graphics
		val previousGl30 = Gdx.gl30
		val events = mutableListOf<String>()
		var failNextBuild = false
		val recorder = Proxy.newProxyInstance(GL30::class.java.classLoader, arrayOf(GL30::class.java)) { _, method, args ->
			when (method.name) {
				"glCheckFramebufferStatus" -> GL20.GL_FRAMEBUFFER_COMPLETE
				"glReadBuffer" -> events.add("read ${args[0]}")
				"glDrawBuffers" -> {
					val buffer = args[1] as IntBuffer
					if (args[0] == 1) events.add("draw ${buffer.get(buffer.position())}") else Unit
				}
				"glBlitFramebuffer" -> events.add("blit ${args[2]}x${args[3]} mask=${args[8]}")
				"glClear" -> events.add("clear")
				"glDeleteFramebuffer" -> events.add("delete ${args[0]}")
				else -> if (method.declaringClass == GL20::class.java) method.invoke(gl, *(args ?: emptyArray())) else null
			}
		} as GL30
		Gdx.graphics = object : Graphics by graphics {
			override fun isGL30Available() = true
		}
		Gdx.gl30 = recorder
		Gdx.gl20 = recorder
		Gdx.gl = recorder
		MetaInject.global(clear = true) {
			singleton<GraphicsHandler> {
				object : GraphicsHandler by NoGraphicsHandler {
					override fun build(fbo: MultisampleFBO) {
						if (failNextBuild) error("Could not allocate the replacement framebuffer")
						val target = FrameBufferBuilder(fbo.width, fbo.height)
						fbo.framebufferHandle = Gdx.gl20.glGenFramebuffer()
						val specs = fbo.bufferBuilder.textureAttachmentSpecs
						fbo.textureAttachments = specs.size
						for (index in 0 until specs.size) {
							val spec = specs[index]
							if (spec.isDepth) {
								target.addDepthTextureAttachment(spec.internalFormat, spec.type)
							} else {
								target.addColorTextureAttachment(spec.internalFormat, spec.format, spec.type)
							}
						}
						fbo.nonMultisampledFbo = target.build()
					}
				}
			}
		}

		val root = FileHandle(directory.toFile())
		val vertex = root.child("test.vert").apply { writeString("void main() {}", false) }
		val fragment = root.child("test.frag")
		try {
			for (colorCount in 1..2) {
				fragment.writeString(
					(0 until colorCount).joinToString("\n") { "layout(location = $it) out vec4 color$it;" },
					false,
				)
				for (hasDepth in listOf(false, true)) {
					val shader = object : MetaGLShader(GLShaderHandle(fragment, vertex, fragment, GLShaderData())) {
						override fun init() = Unit
						override fun begin(camera: Camera, context: RenderContext) = Unit
						override fun render(renderable: Renderable) = Unit
					}
					val handle = RenderBufferHandle(RenderBufferData().apply { this.hasDepth = hasDepth }, shader)
					try {
						var previousTextures: Any? = null
						for (width in listOf(32, 64)) {
							events.clear()
							handle.rebuild(width, 16)
							assertEquals(emptyList(), events.filter { it.startsWith("blit") })
							assertNotSame(previousTextures, handle.colorTextures)
							previousTextures = handle.colorTextures
							val workingFramebuffer = handle.getFBO()
							events.clear()
							failNextBuild = true
							try {
								assertFailsWith<IllegalStateException> { handle.rebuild(width + 8, 24) }
							} finally {
								failNextBuild = false
							}
							assertEquals(workingFramebuffer, handle.getFBO())
							assertSame(previousTextures, handle.colorTextures)
							assertEquals(emptyList(), events.filter { it.startsWith("delete") })
							repeat(2) {
								events.clear()
								handle.begin()
								Gdx.gl.glClear(GL20.GL_COLOR_BUFFER_BIT)
								handle.end()
								assertEquals(buildList {
									add("clear")
									for (attachment in 0 until colorCount) {
										add("read ${GL30.GL_COLOR_ATTACHMENT0 + attachment}")
										add("draw ${GL30.GL_COLOR_ATTACHMENT0 + attachment}")
										add("blit ${width}x16 mask=${GL20.GL_COLOR_BUFFER_BIT}")
									}
									if (hasDepth) add("blit ${width}x16 mask=${GL20.GL_DEPTH_BUFFER_BIT}")
								}, events)
							}
						}
					} finally {
						handle.dispose()
					}
				}
			}
		} finally {
			MetaInject.global(clear = true) {}
			Gdx.gl30 = previousGl30
			Gdx.graphics = graphics
			HeadlessGL20.uninstall()
		}
	}
}
