package de.fatox.meta.ui

import com.badlogic.gdx.scenes.scene2d.InputEvent

/** A Scene2d activation gesture synthesized by keyboard or controller focus. */
internal class MetaSelectionEvent : InputEvent() {
	init {
		// UiControlHelper sends both halves directly to the actor. Stage.touchUp never runs to
		// unregister a pointer grab, so a later physical release would reach the old listeners.
		setTouchFocus(false)
	}
}
