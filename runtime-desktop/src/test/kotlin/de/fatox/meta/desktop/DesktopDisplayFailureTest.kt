package de.fatox.meta.desktop

import com.badlogic.gdx.Gdx
import com.badlogic.gdx.backends.lwjgl3.Lwjgl3ApplicationConfiguration
import com.badlogic.gdx.backends.lwjgl3.Lwjgl3ApplicationConfiguration.GLEmulation
import com.badlogic.gdx.graphics.glutils.ShaderProgram
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals

internal class DesktopDisplayFailureTest {
	@Test
	fun `before window creation geometry and scale stay usable`() {
		val previous = Gdx.graphics
		try {
			Gdx.graphics = null
			val window = DesktopWindowHandler()
			window.modify(200, 200)
			window.focus()
			assertEquals(0, window.x)
			assertEquals(0, window.y)
			assertEquals(1f, DesktopMonitorHandler().osContentScale)
		} finally {
			Gdx.graphics = previous
		}
	}

	@Test
	fun `without the optional ANGLE runtime the fallback replaces stale GL33 shader prefixes`() {
		val vertex = ShaderProgram.prependVertexCode
		val fragment = ShaderProgram.prependFragmentCode
		try {
			val config = Lwjgl3ApplicationConfiguration()
			MetaDesktopGraphics.configureGL33(config)
			assertEquals(GLEmulation.GL20, MetaDesktopGraphics.configure2D(config))
			assertEquals("#version 120\n", ShaderProgram.prependVertexCode)
			assertEquals("#version 120\n", ShaderProgram.prependFragmentCode)
		} finally {
			ShaderProgram.prependVertexCode = vertex
			ShaderProgram.prependFragmentCode = fragment
		}
	}
}
