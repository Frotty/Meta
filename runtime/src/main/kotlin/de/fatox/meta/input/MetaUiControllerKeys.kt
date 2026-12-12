package de.fatox.meta.input

import com.badlogic.gdx.InputProcessor

/** Navigation cursors need the originating player. Other processors still receive the ordinary key. */
internal interface ControllerKeyProcessor {
	fun controllerKey(player: MetaPlayer, keycode: Int, down: Boolean)
}

internal fun InputProcessor.dispatchKey(keycode: Int, down: Boolean, controllerPlayer: MetaPlayer?) {
	if (controllerPlayer != null && this is ControllerKeyProcessor) controllerKey(controllerPlayer, keycode, down)
	else if (down) keyDown(keycode) else keyUp(keycode)
}

/**
 * Encodes controller actions for non-primary players onto Meta's existing input-processor path.
 *
 * Player one deliberately keeps the ordinary arrow/enter/escape keycodes: existing screen key listeners and the
 * registered singleton cursor must behave exactly as they did before controller assignment existed. Later players
 * use a private range that cannot collide with libGDX keycodes, so every global processor can receive the event while
 * only the [de.fatox.meta.ui.UiControlHelper] for the encoded player acts on it.
 */
internal object MetaUiControllerKeys {
	private const val BASE = 0x40000000
	private val actionCount = MetaUiAction.entries.size
	private val maxPlayerIndex = (Int.MAX_VALUE - BASE) / actionCount

	fun keyFor(player: MetaPlayer, action: MetaUiAction, bindings: MetaUiInputBindings): Int {
		if (player == MetaPlayer.ONE) return bindings.canonicalKeyFor(action)
		require(player.index <= maxPlayerIndex) { "Player index ${player.index} is too large for controller routing" }
		return BASE + player.index * actionCount + action.ordinal
	}

	fun actionFor(player: MetaPlayer, keycode: Int): MetaUiAction? {
		if (player == MetaPlayer.ONE || keycode < BASE) return null
		val encoded = keycode - BASE
		if (encoded / actionCount != player.index) return null
		return MetaUiAction.entries.getOrNull(encoded % actionCount)
	}

	/** Decode translated pad input independently of any changes to the keyboard profile. */
	fun controllerActionFor(player: MetaPlayer, keycode: Int, bindings: MetaUiInputBindings): MetaUiAction? {
		if (player != MetaPlayer.ONE) return actionFor(player, keycode)
		for (index in MetaUiAction.entries.indices) {
			val action = MetaUiAction.entries[index]
			if (bindings.canonicalKeyFor(action) == keycode) return action
		}
		return null
	}

	fun playerFor(keycode: Int): MetaPlayer? {
		if (keycode < BASE) return null
		return MetaPlayer((keycode - BASE) / actionCount)
	}
}
