package de.fatox.meta.api.ui

import com.badlogic.gdx.Gdx
import com.badlogic.gdx.Input
import com.badlogic.gdx.Screen
import com.badlogic.gdx.scenes.scene2d.Actor
import com.badlogic.gdx.scenes.scene2d.InputEvent
import com.badlogic.gdx.scenes.scene2d.ui.Table
import com.badlogic.gdx.scenes.scene2d.ui.Window
import com.badlogic.gdx.scenes.scene2d.utils.ClickListener
import com.badlogic.gdx.scenes.scene2d.utils.Disableable
import com.badlogic.gdx.utils.Array
import com.badlogic.gdx.utils.Disposable
import de.fatox.meta.ScreenConfig
import de.fatox.meta.api.WindowHandler
import de.fatox.meta.api.extensions.MetaLoggerFactory
import de.fatox.meta.assets.MetaData
import de.fatox.meta.canonicalAppStorageName
import de.fatox.meta.injection.MetaInject
import de.fatox.meta.migrateLayoutName
import de.fatox.meta.reactive.ReactiveScope
import de.fatox.meta.reactive.ReactiveValue
import de.fatox.meta.ui.bindDisabled
import de.fatox.meta.ui.components.MetaMenuBar
import de.fatox.meta.ui.tabs.MetaTab
import de.fatox.meta.ui.windows.MetaDialog
import de.fatox.meta.ui.windows.MetaWindow
import kotlin.reflect.KClass

class WindowConfig {
	internal val nameToClass: MutableMap<String, KClass<out Window>> = mutableMapOf()
	internal val classToName: MutableMap<KClass<out Window>, String> = mutableMapOf()
	internal val creators: MutableMap<String, () -> Window> = mutableMapOf()
	internal val singletons: MutableMap<String, () -> Window> = mutableMapOf()
	internal val singletonCache: MutableMap<String, Window> = mutableMapOf()

	internal fun nameOf(windowClass: KClass<out Window>): String = classToName.getValue(windowClass)

	@Suppress("UNCHECKED_CAST")
	internal fun <T : Window> create(name: String): T =
		singletonCache[name] as T?
			?: singletons[name]?.invoke()?.also { singletonCache[name] = it } as T?
			?: creators.getValue(name)() as T

	internal fun <T : Window> create(windowClass: KClass<out T>): T = create(nameOf(windowClass))

	internal fun disposeCachedWindows() {
		val cachedWindows = singletonCache.values.toTypedArray()
		for (index in cachedWindows.indices) {
			val window = cachedWindows[index]
			if (window is Disposable) {
				runCatching { window.dispose() }
					.onFailure { logger.error("Failed to dispose cached window ${window.javaClass.name}", it) }
			}
		}
		singletonCache.clear()
	}

	@PublishedApi
	internal fun <T : MetaWindow> register(windowClass: KClass<T>, name: String, creator: () -> T) =
		registerInternal(windowClass, name, creators, creator)

	@PublishedApi
	internal fun <T : MetaWindow> registerSingleton(windowClass: KClass<T>, name: String, creator: () -> T) =
		registerInternal(windowClass, name, singletons, creator)

	private fun <T : MetaWindow> registerInternal(
		windowClass: KClass<T>,
		name: String,
		map: MutableMap<String, () -> Window>,
		creator: () -> T
	) {
		require(nameToClass[name] == null) { "Name already registered: $name" }

		nameToClass[name] = windowClass
		classToName[windowClass] = name
		map[name] = creator
	}
}

inline fun <reified T : MetaWindow> WindowConfig.register(
	name: String = T::class.qualifiedName ?: "",
	noinline creator: () -> T,
) = register(name, T::class.qualifiedName, creator)

inline fun <reified T : MetaWindow> WindowConfig.register(
	name: String,
	legacyName: String?,
	noinline creator: () -> T,
) {
	register(T::class, name, creator)
	migrateWindowLayout(name, legacyName)
}

inline fun <reified T : MetaWindow> WindowConfig.registerSingleton(
	name: String = T::class.qualifiedName ?: "",
	noinline creator: () -> T,
) = registerSingleton(name, T::class.qualifiedName, creator)

inline fun <reified T : MetaWindow> WindowConfig.registerSingleton(
	name: String,
	legacyName: String?,
	noinline creator: () -> T,
) {
	registerSingleton(T::class, name, creator)
	migrateWindowLayout(name, legacyName)
}

val logger = MetaLoggerFactory.logger {}

inline fun <reified T : MetaWindow> handleLegacyName(name: String) =
	migrateWindowLayout(name, T::class.qualifiedName)

@PublishedApi
internal fun migrateWindowLayout(name: String, legacyName: String?) {
	if (legacyName == null || legacyName == name) return
	val gameName: String = canonicalAppStorageName(MetaInject.inject("gameName"))
	val screenFolders = Gdx.files.external(".$gameName").child(MetaData.GLOBAL_DATA_FOLDER_NAME).list()
	for (screenIndex in screenFolders.indices) {
		val screenId = screenFolders[screenIndex]
		if (screenId.isDirectory) {
			val windowFiles = screenId.list()
			for (windowIndex in windowFiles.indices) {
				val windowId = windowFiles[windowIndex]
				if (windowId.name() != legacyName) continue
				windowId.migrateLayoutName(name)
				break
			}
		}
	}
}

interface UIManager : Disposable {
	companion object {
		const val DEFAULT_TOAST_SECONDS = 3.5f
		const val IMPORTANT_TOAST_SECONDS = 5f
		const val ACTION_TOAST_SECONDS = 90f
	}

	var windowHandler: WindowHandler
	fun moveWindow(x: Int, y: Int)
	fun resize(width: Int, height: Int)

	fun <T : Screen> changeScreen(screenClass: KClass<T>)

	fun <T : MetaTab> changeTab(tabClass: KClass<T>)

	fun addTable(table: Table?, growX: Boolean, growY: Boolean)

	/** Adds any Scene2D actor to the screen flow. Prefer this over [addTable] for Meta flex/grid/stack layouts. */
	fun addActor(actor: Actor?, growX: Boolean, growY: Boolean) {
		when (actor) {
			null -> addTable(null, growX, growY)
			is Table -> addTable(actor, growX, growY)
			else -> error("This UIManager implementation only supports Table actors")
		}
	}

	fun <T : Window> showWindow(windowClass: KClass<out T>): T

	/**
	 * Temporarily presents [window] alone without detaching or toggling visibility on any existing window.
	 * Dispose the returned lease on every exit path; leases are nest-safe and idempotent.
	 */
	fun temporarilyHideOtherWindows(window: Window): Disposable {
		hideOtherWindowsAndPreventNew(window)
		var disposed = false
		return Disposable {
			if (disposed) return@Disposable
			disposed = true
			restoreOtherWindowsAndAllowNew()
		}
	}

	/** Legacy paired API. Prefer the scoped [temporarilyHideOtherWindows] lease. */
	fun hideOtherWindowsAndPreventNew(window: Window)
	/** Legacy paired API. Prefer disposing the lease returned by [temporarilyHideOtherWindows]. */
	fun restoreOtherWindowsAndAllowNew()
	fun <T : MetaDialog> showDialog(dialogClass: KClass<out T>, showBackdrop: Boolean): T
	fun setMainMenuBar(menuBar: MetaMenuBar?)
	fun <T : Window> getWindow(windowClass: KClass<out T>): T
	fun closeWindow(window: Window)
	fun updateWindow(window: Window)
	fun updateWindow(window: Window, interaction: MetaWindowInteraction) = updateWindow(window)
	/** Applies an interaction live; [finished] commits its final persisted state. */
	fun updateWindow(window: Window, interaction: MetaWindowInteraction, finished: Boolean) {
		if (finished) updateWindow(window, interaction)
	}
	/** Updates or clears the edge-dock preview for an actively moved window. */
	fun previewWindowDock(window: Window?) = Unit
	/** Enables/disables edge docking for the current screen and immediately re-lays out persisted docks. */
	fun configureWindowDocking(config: MetaDockConfig?) = Unit
	/** Places [window] in a persisted left/right sidebar slot. A fill slot receives remaining vertical space. */
	fun dockWindow(window: Window, side: MetaDockSide, order: Int, height: Float = window.height, fill: Boolean = false) = Unit
	/** Removes [window] from its sidebar and restores its last persisted floating bounds. */
	fun undockWindow(window: Window) = Unit
	fun bringWindowsToFront()
	fun metaHas(name: String): Boolean
	fun <T : Any> metaGet(name: String, c: KClass<out T>): T?
	fun metaSave(name: String, windowData: Any)
	/** Notifies the manager that a dialog has been detached from the stage, so it can release the shared backdrop. */
	fun onDialogRemoved(dialog: MetaDialog)

	/** A dialog can be hidden without leaving the stage. Re-evaluate modal input and the backdrop. */
	fun onDialogVisibilityChanged(dialog: MetaDialog) = Unit

	/** Shows a transient toast notification that always renders above windows, dialogs and the modal backdrop. */
	fun showToast(message: String, duration: Float = DEFAULT_TOAST_SECONDS)

	/** Shows a custom [Table] as a toast that always renders above windows, dialogs and the modal backdrop. */
	fun showToast(table: Table, duration: Float = DEFAULT_TOAST_SECONDS)

	/** Shows a semantically styled toast with type-owned lifetime and optional action/dismiss behavior. */
	fun showToast(spec: MetaToastSpec) {
		showToast(spec.message, spec.autoDismissSeconds ?: ACTION_TOAST_SECONDS)
	}

	/** Clears all visible toast notifications. Use sparingly, mainly when an actionable toast was accepted. */
	fun clearToasts()

	/**
	 * Sets the current screen's contextual bottom overlay. A modal dialog temporarily replaces this with its own
	 * [MetaDialog.bottomOverlay], or suppresses it when the dialog has no overlay. The manager owns presentation and
	 * z-order only; the consumer owns the actor and its content.
	 */
	fun setBottomOverlay(overlay: Actor?) = Unit

	/** Re-derives the contextual overlay after a shown dialog changes [MetaDialog.bottomOverlay]. */
	fun onDialogBottomOverlayChanged(dialog: MetaDialog) = Unit

	val currentlyActiveWindows: Array<Window>
	val windowConfig: WindowConfig

	/** UI surface size in UI units (DPI-scaled). Use these to place/size windows - not `Gdx.graphics.width/height`,
	 *  which are physical pixels and will be wrong on HiDPI (off by the active `uiScale`). */
	val uiWidth: Float
	val uiHeight: Float

	/**
	 * Reactive flag that is true while showing new windows is suppressed (a modal flow is active). Bind UI to it,
	 * e.g. `actor.bindDisabled { uiManager.preventShowWindowState() }`, instead of registering an observer.
	 */
	val preventShowWindowState: ReactiveValue<Boolean>
	val preventShowWindow: Boolean

	@Deprecated("Bind to preventShowWindowState instead, e.g. actor.bindDisabled { uiManager.preventShowWindowState() }.")
	val preventShowWindowObservers: Array<(Boolean) -> Unit>

	val screenConfig: ScreenConfig

	override fun dispose() = Unit
}

inline fun <reified T : Any> UIManager.metaGet(name: String): T? = metaGet(name, T::class)

inline fun <reified T : MetaWindow> UIManager.getWindow(config: T.() -> Unit = {}): T =
	getWindow(T::class).apply(config)

inline fun <reified T : MetaWindow> UIManager.showWindow(config: T.() -> Unit = {}): T =
	showWindow(T::class).apply(config)

inline fun <reified T : MetaDialog> UIManager.showDialog(config: T.() -> Unit = {}): T =
	showDialog(T::class, true).apply(config)

inline fun <reified T : MetaDialog> UIManager.showDialog(config: T.() -> Unit = {}, showBackdrop: Boolean): T =
	showDialog(T::class, showBackdrop).apply(config)

inline fun <reified T : Screen> UIManager.changeScreen(): Unit = changeScreen(T::class)

/**
 * Wires [actor] to open window [W] on click. Pass the owning presentation's [scope] (e.g. a `MetaWindow.reactiveScope`
 * or a screen-owned [ReactiveScope]) to also disable the actor while a modal flow suppresses new windows: the binding
 * observes the app-lifetime [UIManager.preventShowWindowState] signal, so it MUST be owned by a disposable scope or it
 * would retain the actor forever. Without a scope no binding is created (showing is still blocked by the manager).
 */
inline fun <reified W : MetaWindow> UIManager.showWindowOnClick(
	actor: Actor,
	button: Int = Input.Buttons.LEFT,
	scope: ReactiveScope? = null,
	crossinline config: W.() -> Unit = {},
): Actor {
	if (scope != null && actor is Disableable) scope.register(actor.bindDisabled { preventShowWindowState.value })
	actor.addListener(object : ClickListener(button) {
		override fun clicked(event: InputEvent, x: Float, y: Float) {
			showWindow(config)
		}
	})
	return actor
}

/**
 * Wires [actor] to open dialog [D] on click. See [showWindowOnClick] for the [scope] parameter: it owns the
 * disabled-while-modal binding; without a scope no binding is created (showing is still blocked by the manager).
 */
inline fun <reified D : MetaDialog> UIManager.showDialogOnClick(
	actor: Actor,
	button: Int = Input.Buttons.LEFT,
	scope: ReactiveScope? = null,
	crossinline config: D.() -> Unit = {},
): Actor {
	if (scope != null && actor is Disableable) scope.register(actor.bindDisabled { preventShowWindowState.value })
	actor.addListener(object : ClickListener(button) {
		override fun clicked(event: InputEvent, x: Float, y: Float) {
			showDialog(config)
		}
	})
	return actor
}
