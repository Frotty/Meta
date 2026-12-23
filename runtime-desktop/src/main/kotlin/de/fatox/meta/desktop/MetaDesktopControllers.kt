package de.fatox.meta.desktop

import com.badlogic.gdx.controllers.Controllers

object MetaDesktopControllers {
	/** For example "SDL 3.4.0", or "SDL unavailable". */
	val version: String get() = SdlControllerManager.version

	/** Call before anything uses libGDX's `Controllers`. The manager itself starts on first use. */
	fun install() {
		Controllers.preferredManager = SdlControllerManager::class.java.name
	}
}
