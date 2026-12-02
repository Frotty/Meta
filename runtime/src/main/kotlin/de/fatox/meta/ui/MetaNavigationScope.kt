package de.fatox.meta.ui

import de.fatox.meta.input.MetaUiAction

/**
 * Marks a scene2d Group as a navigation scope. Directional input searches the nearest scope first,
 * skipping its nested scopes. By default, focus stops at the edge.
 */
interface MetaNavigationScope {
	/** Directions that may search the surrounding focus context when this scope has no target. */
	val navigationExits: Set<MetaUiAction> get() = emptySet()
}
