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
import de.fatox.meta.api.model.RenderTargetData
import de.fatox.meta.injection.MetaInject
import de.fatox.meta.test.AllocationProbe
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
	fun `fragment outputs follow explicit locations and ignore comments`(@TempDir directory: Path) {
		val fragment = FileHandle(directory.resolve("test.frag").toFile())
		fragment.writeString("""
			// layout(location = 0) out vec4 ignored;
			  layout ( location = 1, index = 0 ) out highp vec3 normals; // color attachment 1
			/* layout(location = 2) out vec4 unused; */
			layout(location=0) /* albedo */
				out vec4 color;
		""".trimIndent(), false)
		val handle = GLShaderHandle(fragment, fragment, fragment, GLShaderData())
		assertEquals(listOf(RenderTargetData("vec4", "color"), RenderTargetData("vec3", "normals")), handle.targets.toList())

		for (invalid in listOf("0", "2")) {
			fragment.writeString("layout(location=0) out vec4 a; layout(location=$invalid) out vec4 b;", false)
			assertFailsWith<IllegalArgumentException> { handle.fragmentHandle = fragment }
			assertEquals("normals", handle.targets[1].name)
		}
		fragment.writeString("void main() { gl_FragColor = vec4(1.0); }", false)
		handle.fragmentHandle = fragment
		assertEquals("gl_FragColor", handle.targets.single().name)
	}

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
		var builds = 0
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
						builds++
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
					(0 until colorCount).joinToString("\n") { "  layout(location = $it) out vec4 color$it; // target $it" },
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
							val before = builds
							handle.ensureAttachments(width, 16)
							assertEquals(before + 1, builds)
							handle.ensureAttachments(width, 16)
							if (AllocationProbe.isSupported) {
								assertEquals(0L, AllocationProbe.measure { handle.ensureAttachments(width, 16) })
							}
							assertEquals(before + 1, builds)
							assertEquals(emptyList(), events.filter { it.startsWith("blit") })
							assertNotSame(previousTextures, handle.colorTextures)
							previousTextures = handle.colorTextures
							val workingFramebuffer = handle.getFBO()
							events.clear()
							failNextBuild = true
							try {
								assertFailsWith<IllegalStateException> { handle.ensureAttachments(width + 8, 24) }
							} finally {
								failNextBuild = false
							}
							handle.ensureAttachments(width, 16)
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
						val before = builds
						handle.data.hasDepth = !hasDepth
						handle.ensureAttachments(64, 16)
						assertEquals(before + 1, builds)
						shader.shaderHandle.targets.add(RenderTargetData("vec4", "extra"))
						handle.ensureAttachments(64, 16)
						assertEquals(before + 2, builds)
						handle.ensureAttachments(64, 16)
						assertEquals(before + 2, builds)
						// A replacement GL binding invalidates even a pass with identical dimensions and outputs.
						Gdx.gl20 = object : GL20 by recorder {}
						try {
							handle.ensureAttachments(64, 16)
							assertEquals(before + 3, builds)
						} finally {
							Gdx.gl20 = recorder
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
