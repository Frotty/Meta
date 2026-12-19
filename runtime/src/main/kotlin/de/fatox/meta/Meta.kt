package de.fatox.meta

import com.badlogic.gdx.Game
import com.badlogic.gdx.Gdx
import com.badlogic.gdx.Input
import com.badlogic.gdx.Screen
import com.badlogic.gdx.files.FileHandle
import com.badlogic.gdx.utils.TimeUtils
import de.fatox.meta.api.AssetProvider
import de.fatox.meta.api.GraphicsHandler
import de.fatox.meta.api.MetaInputProcessor
import de.fatox.meta.api.MonitorHandler
import de.fatox.meta.api.NoGraphicsHandler
import de.fatox.meta.api.NoMonitorHandler
import de.fatox.meta.api.NoSoundHandler
import de.fatox.meta.api.NoWindowHandler
import de.fatox.meta.api.SoundHandler
import de.fatox.meta.api.WindowHandler
import de.fatox.meta.api.extensions.MetaLoggerFactory
import de.fatox.meta.api.ui.UIManager
import de.fatox.meta.api.ui.WindowConfig
import de.fatox.meta.api.model.MetaAudioVideoData
import de.fatox.meta.api.model.MetaAudioVideoState
import de.fatox.meta.assets.MetaData
import de.fatox.meta.concurrent.MetaJobs
import de.fatox.meta.concurrent.MetaThreads
import de.fatox.meta.entity.MetaEntityWorld
import de.fatox.meta.injection.MetaInject
import de.fatox.meta.injection.MetaInject.Companion.lazyInject
import de.fatox.meta.input.KeyListener
import de.fatox.meta.input.MetaControllerListener
import de.fatox.meta.ui.tabs.MetaTab
import java.io.IOException
import java.nio.file.Files
import kotlin.reflect.KClass

@PublishedApi
internal fun canonicalAppStorageName(appName: String): String =
	appName.replace(Regex("[^A-Za-z0-9._-]"), "_").lowercase(java.util.Locale.ROOT)

class ScreenConfig {
	internal val nameToClass: MutableMap<String, KClass<out Screen>> = mutableMapOf()
	internal val classToName: MutableMap<KClass<out Screen>, String> = mutableMapOf()
	internal val screenCreators: MutableMap<String, () -> Screen> = mutableMapOf()
	internal val tabNames = mutableMapOf<KClass<out MetaTab>, String>()

	/** Screens and tabs use the same directory namespace. Register a stable ID before changeTab. */
	inline fun <reified T : MetaTab> registerTab(name: String, legacyName: String? = T::class.qualifiedName) =
		registerTab(T::class, name, legacyName)

	@PublishedApi
	internal fun registerTab(type: KClass<out MetaTab>, name: String, legacyName: String?) {
		require(name.isNotBlank() && type !in tabNames && name !in nameToClass && name !in tabNames.values) {
			"Missing or duplicate tab layout ID: $name"
		}
		tabNames[type] = name
		migrateScreenLayout(name, legacyName)
	}

	@PublishedApi
	internal fun <T : Screen> register(screenClass: KClass<T>, name: String, creator: () -> T) {
		require(name !in nameToClass && name !in tabNames.values) { "Name already registered: $name" }

		nameToClass[name] = screenClass
		classToName[screenClass] = name
		screenCreators[name] = creator
	}
}
val logger = MetaLoggerFactory.logger {}

/** A legacy layout can coexist with a newer one after a rollback or a sync. Keep both in that case. */
@PublishedApi
internal fun FileHandle.migrateLayoutName(name: String) {
	if (name() == name) return
	val destination = sibling(name)
	if (destination.exists()) return
	try {
		// FileHandle.moveTo can fall back to copying over a file or nesting a directory in its target.
		Files.move(file().toPath(), destination.file().toPath())
	} catch (failure: IOException) {
		logger.warn("Could not migrate layout $this to $destination", failure)
	}
}

inline fun <reified T : Screen> ScreenConfig.register(
	name: String = T::class.qualifiedName ?: "",
	noinline creator: () -> T,
) = register(name, T::class.qualifiedName, creator)

/** Pass the old persisted ID explicitly when the current build has already renamed the class. */
inline fun <reified T : Screen> ScreenConfig.register(
	name: String,
	legacyName: String?,
	noinline creator: () -> T,
) {
	register(T::class, name, creator)
	migrateScreenLayout(name, legacyName)
}

@PublishedApi
internal fun migrateScreenLayout(name: String, legacyName: String?) {
	if (legacyName == null) return
	val gameName: String = canonicalAppStorageName(MetaInject.inject("gameName"))
	val screenFolders = Gdx.files.external(".$gameName").child(MetaData.GLOBAL_DATA_FOLDER_NAME).list()
	for (index in screenFolders.indices) {
		val screenId = screenFolders[index]
		if (screenId.isDirectory && screenId.name().equals(legacyName, ignoreCase = true)) {
			screenId.migrateLayoutName(name)
		}
	}
}

abstract class Meta(
	val windowHandler: WindowHandler = NoWindowHandler,
	val monitorHandler: MonitorHandler = NoMonitorHandler,
	val soundHandler: SoundHandler = NoSoundHandler,
	val graphicsHandler: GraphicsHandler = NoGraphicsHandler,
) : Game() {
	protected val firstScreen: Screen by lazyInject()
	protected val uiManager: UIManager by lazyInject()
	private val screenConfig: ScreenConfig by lazyInject()
	private val metaInput: MetaInputProcessor by lazyInject()
	private val metaData: MetaData by lazyInject()
	private val assetProvider: AssetProvider by lazyInject()

	private var lastChange: Long = 0
	private lateinit var lastScreen: Screen

	private val lastScreenName: String get() = screenConfig.classToName[lastScreen::class]!!

	init {
		RuntimePlatform.initialize()
	}

	abstract fun config()
	abstract fun MetaInject.injection()
	abstract fun ScreenConfig.screens()
	abstract fun WindowConfig.windows()

	open fun iconified(isIconified: Boolean) = Unit
	open fun maximized(isMaximized: Boolean) = Unit
	open fun onFocusLost() = Unit
	open fun onFocusGained() = Unit

	final override fun create() {
		instance = this
		// Claimed before anything else runs, so every later guard has an owner to compare against. This is the
		// render thread: libGDX calls create() on it and calls render() on it forever after.
		MetaThreads.claimMainThread()
		MetaJobs.beginSession()
		// Before anything else resolves a service. The platform handlers are constructor arguments, but engine code
		// reaches them through the injection graph rather than through `instance`: a static singleton is not
		// resolvable in a unit test, and reaching for one was why MetaAudioVideoData, MultisampleFBO and the sound
		// system had no coverage. Registered first so MetaModule's No*Handler defaults find these already present
		// and leave them alone, and so a game's own `injection()` can still replace one deliberately.
		MetaInject.global {
			singleton<WindowHandler> { windowHandler }
			singleton<MonitorHandler> { monitorHandler }
			singleton<SoundHandler> { soundHandler }
			singleton<GraphicsHandler> { graphicsHandler }
		}
		MetaInject.injection()
		MetaModule.initialize()
		uiManager.windowHandler = windowHandler
		MetaInject.global { singleton("default") { ScreenConfig().apply { screens() } } }
		MetaInject.global { singleton("default") { WindowConfig().apply { windows() } } }
		config()
		MetaAudioVideoState.initialize(metaData.read(audioVideoDataKey, MetaAudioVideoData::class))

		metaInput.addGlobalKeyListener(Input.Keys.ENTER, 0, object : KeyListener() {
			override fun onEvent() {
				if (Gdx.input.isKeyPressed(Input.Keys.ALT_LEFT)) {
					Gdx.app.postRunnable {
						MetaAudioVideoState.update(applyDisplay = true) {
							if (!fullscreen) captureWindowedBounds()
							fullscreen = !fullscreen
							if (!fullscreen) borderless = false
						}
					}
				}
			}
		})
		changeScreen(firstScreen)
	}

	/**
	 * Applies finished background work, then renders the frame.
	 *
	 * Here rather than in `UIRenderer.update()` because that is called by each screen and a screen may not call it
	 * at all - a drain point a consumer can forget is not a drain point. Before `super.render()`, so a result that
	 * rebuilds UI is visible in the frame that follows it rather than the one after.
	 *
	 * An override that does not call `super.render()` stops background results being applied; if you need to take
	 * over the frame, call [MetaJobs.drainCompletions] yourself.
	 */
	override fun render() {
		MetaJobs.drainCompletions()
		super.render()
		// After the frame, so the tally covers exactly one frame's transform accesses. Without this it accumulates
		// for the life of the application and eventually reports ordinary gameplay as a bulk loop.
		MetaEntityWorld.endFrame()
	}

	override fun dispose() {
		var firstFailure: Throwable? = null
		fun cleanup(action: () -> Unit) {
			try {
				action()
			} catch (failure: Throwable) {
				val previous = firstFailure
				if (previous == null) firstFailure = failure
				else if (failure !== previous) previous.addSuppressed(failure)
			}
		}
		// Hide the active screen while it can still release its bindings, input and scoped jobs.
		cleanup { super.dispose() }
		cleanup { MetaJobs.shutdown() }
		cleanup { uiManager.dispose() }
		cleanup { MetaControllerListener.endSession() }
		cleanup { assetProvider.dispose() }
		cleanup { MetaThreads.releaseMainThread() }
		firstFailure?.let { throw it }
	}

	@Suppress("unused")
	companion object {
		@JvmStatic
		lateinit var instance: Meta
			private set

		/**
		 * The running application, or null when there is none.
		 *
		 * A consuming game extends this class, so in a running game [instance] is always assigned. This exists for
		 * the case where it is not: a unit test, which never boots an application. Engine code should not reach for
		 * either accessor to find a service - platform handlers live in the injection graph precisely so that a
		 * test can supply them. [canChangeScreen] is the one legitimate caller, because "no application" genuinely
		 * means "nothing to throttle".
		 */
		@JvmStatic
		val instanceOrNull: Meta?
			get() = if (::instance.isInitialized) instance else null

		/**
		 * Whether enough time has passed since the last screen change to make another.
		 *
		 * True when there is no [Meta] application: the throttle exists to stop this class swapping screens twice
		 * in a frame, and an application that manages its own screens has nothing here to throttle.
		 */
		@JvmStatic
		fun canChangeScreen(): Boolean {
			val running = instanceOrNull ?: return true
			return TimeUtils.millis() > running.lastChange + 150
		}

		@JvmStatic
		fun newLastScreen() {
			changeScreen(instance.screenConfig.screenCreators[instance.lastScreenName]!!())
		}

		@JvmStatic
		fun changeScreen(newScreen: Screen) {
			if (!canChangeScreen()) return

			instance.lastChange = TimeUtils.millis()
			val oldScreen: Screen? = instance.getScreen()
			if (oldScreen != null && oldScreen::class != newScreen::class) {
				instance.lastScreen = oldScreen
			}
			Gdx.app.postRunnable { instance.setScreen(newScreen) }
		}

		@JvmStatic
		fun isTypeOfLastScreen(type: KClass<out Screen>): Boolean = instance.lastScreen::class == type
	}
}

