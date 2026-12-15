package de.fatox.meta

import com.badlogic.gdx.graphics.glutils.ShaderProgram
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

internal object RuntimePlatform {
	fun initialize() {
		Thread.setDefaultUncaughtExceptionHandler(ExceptionHandler)
		// Legacy GLSL 120 works with macOS GL 2.1. ANGLE launchers can override it before creating resources.
		ShaderProgram.prependVertexCode = "#version 120\n"
		ShaderProgram.prependFragmentCode = "#version 120\n"
	}

	fun ioExecutor(): ExecutorService =
		Executors.newThreadPerTaskExecutor(Thread.ofVirtual().name("meta-io-", 0).factory())
}
