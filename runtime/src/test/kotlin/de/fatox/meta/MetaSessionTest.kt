package de.fatox.meta

import com.badlogic.gdx.Application
import com.badlogic.gdx.Gdx
import com.badlogic.gdx.Screen
import com.badlogic.gdx.ScreenAdapter
import com.badlogic.gdx.files.FileHandle
import com.badlogic.gdx.graphics.glutils.ShaderProgram
import de.fatox.meta.api.AssetProvider
import de.fatox.meta.api.MetaInputProcessor
import de.fatox.meta.api.model.MetaAudioVideoState
import de.fatox.meta.api.model.MetaDisplayTransition
import de.fatox.meta.api.ui.UIManager
import de.fatox.meta.api.ui.WindowConfig
import de.fatox.meta.assets.MetaAssetProvider
import de.fatox.meta.assets.MetaData
import de.fatox.meta.concurrent.MetaJobs
import de.fatox.meta.injection.MetaInject
import de.fatox.meta.test.DispatchingInput
import de.fatox.meta.test.GdxTestEnvironment
import de.fatox.meta.test.RecordingUiManager
import org.junit.jupiter.api.io.TempDir
import java.io.File
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class MetaSessionTest {
	private class App(private val root: File) : Meta() {
		val initial = ScreenAdapter()
		override fun config() = Unit
		override fun ScreenConfig.screens() = Unit
		override fun WindowConfig.windows() = Unit
		override fun MetaInject.injection() {
			singleton<Screen> { initial }
			singleton<UIManager> { RecordingUiManager() }
			singleton<MetaInputProcessor> { DispatchingInput() }
			singleton<AssetProvider> { MetaAssetProvider() }
			singleton { MetaData(FileHandle(root)) }
		}
	}

	@Test
	fun queuedScreensAndDisplayRepairsBelongToTheirOriginalApplication(@TempDir temp: File) {
		GdxTestEnvironment.ensure()
		val host = Gdx.app
		val settings = MetaAudioVideoState.current()
		val handler = Thread.getDefaultUncaughtExceptionHandler()
		val vertex = ShaderProgram.prependVertexCode
		val fragment = ShaderProgram.prependFragmentCode
		val callbacks = ArrayDeque<Runnable>()
		Gdx.app = object : Application by host {
			override fun postRunnable(runnable: Runnable) { callbacks.addLast(runnable) }
		}
		try {
			MetaInject.global(clear = true) {}
			val first = App(temp)
			first.create()
			val staleScreen = callbacks.removeFirst()
			val transition = MetaDisplayTransition.begin()
			MetaDisplayTransition.finishAfterCallbacks(transition = transition)
			val staleRepair = callbacks.removeFirst()
			first.dispose()
			assertNull(Meta.instanceOrNull)
			assertFalse(MetaDisplayTransition.inProgress)

			MetaInject.global(clear = true) {}
			val second = App(temp)
			second.create()
			try {
				callbacks.removeFirst().run()
				staleScreen.run()
				staleRepair.run()
				assertSame(second.initial, second.screen)
				assertTrue(callbacks.isEmpty())
			} finally {
				second.dispose()
			}
		} finally {
			Gdx.app = host
			MetaInject.global(clear = true) {}
			MetaJobs.beginSession()
			MetaAudioVideoState.replace(settings, persist = false)
			Thread.setDefaultUncaughtExceptionHandler(handler)
			ShaderProgram.prependVertexCode = vertex
			ShaderProgram.prependFragmentCode = fragment
		}
	}
}
