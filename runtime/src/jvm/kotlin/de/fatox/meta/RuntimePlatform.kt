package de.fatox.meta

import com.badlogic.gdx.graphics.glutils.ShaderProgram
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

internal object RuntimePlatform {
	fun initialize() {
		Thread.setDefaultUncaughtExceptionHandler(ExceptionHandler)
		// Keep the legacy GL 2.1 default unless the launcher already chose ANGLE or a core profile.
		if (ShaderProgram.prependVertexCode.isNullOrEmpty() && ShaderProgram.prependFragmentCode.isNullOrEmpty()) {
			ShaderProgram.prependVertexCode = "#version 120\n"
			ShaderProgram.prependFragmentCode = "#version 120\n"
		}
	}

	fun ioExecutor(): ExecutorService =
		Executors.newThreadPerTaskExecutor(Thread.ofVirtual().name("meta-io-", 0).factory())
}
