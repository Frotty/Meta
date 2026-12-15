package de.fatox.meta

import com.badlogic.gdx.graphics.glutils.ShaderProgram
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger

internal object RuntimePlatform {
	private val threadId = AtomicInteger()

	fun initialize() {
		// Android owns the process crash handler. Only configure libGDX here.
		ShaderProgram.prependVertexCode = "#version 100\n"
		ShaderProgram.prependFragmentCode = "#version 100\nprecision mediump float;\n"
	}

	fun ioExecutor(): ExecutorService = Executors.newFixedThreadPool(3) { task ->
		Thread(task, "meta-io-" + threadId.incrementAndGet()).apply { isDaemon = true }
	}
}
