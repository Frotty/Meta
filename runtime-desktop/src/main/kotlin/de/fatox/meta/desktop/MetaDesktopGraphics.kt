package de.fatox.meta.desktop

import com.badlogic.gdx.backends.lwjgl3.Lwjgl3ApplicationConfiguration
import com.badlogic.gdx.backends.lwjgl3.Lwjgl3ApplicationConfiguration.GLEmulation
import com.badlogic.gdx.graphics.glutils.ShaderProgram
import org.lwjgl.glfw.GLFW
import org.lwjgl.system.Library
import org.lwjgl.system.Platform

/** Configure once before starting LWJGL. The shader prefixes are process-wide. */
object MetaDesktopGraphics {
	/**
	 * For sprite games without GL30 features. The game opts into ANGLE by packaging gdx-lwjgl3-angle
	 * and LWJGL GLES natives. Return the selected profile so the launcher can report it.
	 */
	fun configure2D(config: Lwjgl3ApplicationConfiguration, preferAngle: Boolean = true): GLEmulation {
		if (preferAngle && Platform.get() == Platform.WINDOWS && Platform.getArchitecture() == Platform.Architecture.X64 &&
			angleAvailable()) {
			GLFW.glfwInitHint(GLFW.GLFW_ANGLE_PLATFORM_TYPE, GLFW.GLFW_ANGLE_PLATFORM_TYPE_D3D11)
			config.setOpenGLEmulation(GLEmulation.ANGLE_GLES20, 0, 0)
			ShaderProgram.prependVertexCode = "#version 100\n"
			ShaderProgram.prependFragmentCode = "#version 100\nprecision mediump float;\n"
			return GLEmulation.ANGLE_GLES20
		}
		config.setOpenGLEmulation(GLEmulation.GL20, 2, 1)
		ShaderProgram.prependVertexCode = "#version 120\n"
		ShaderProgram.prependFragmentCode = "#version 120\n"
		return GLEmulation.GL20
	}

	private fun angleAvailable(): Boolean {
		val loader = javaClass.classLoader
		if (loader.getResource("com/badlogic/gdx/backends/lwjgl3/angle/ANGLELoader.class") == null ||
			loader.getResource("org/lwjgl/opengles/GLES.class") == null ||
			loader.getResource("windows64/libGLESv2.dll") == null || loader.getResource("windows64/libEGL.dll") == null
		) return false
		try {
			// Preflight JNI without initializing GLES until libGDX has loaded ANGLE's DLLs.
			Library.loadSystem("org.lwjgl.opengles", Platform.mapLibraryNameBundled("lwjgl_opengles"))
			return true
		} catch (failure: UnsatisfiedLinkError) {
			Lwjgl3ApplicationConfiguration.errorStream.println("ANGLE binding unavailable, using OpenGL: $failure")
		} catch (failure: SecurityException) {
			Lwjgl3ApplicationConfiguration.errorStream.println("Cannot load ANGLE binding, using OpenGL: $failure")
		}
		return false
	}

	/** Desktop GL for multiple render targets, explicit fragment locations and multisample textures. */
	fun configureGL33(config: Lwjgl3ApplicationConfiguration) {
		config.setOpenGLEmulation(GLEmulation.GL30, 3, 3)
		// SpriteBatch and scene2d use the legacy spellings even on a core context.
		val common = "#version 330 core\n#define texture2D texture\n#define textureCube texture\n"
		ShaderProgram.prependVertexCode = common + "#define attribute in\n#define varying out\n"
		ShaderProgram.prependFragmentCode = common +
			"#define varying in\nout vec4 metaFragColor;\n#define gl_FragColor metaFragColor\n"
	}
}
