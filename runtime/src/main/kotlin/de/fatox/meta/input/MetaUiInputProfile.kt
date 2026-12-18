package de.fatox.meta.input

/**
 * Persistable representation of Meta UI menu/navigation bindings.
 *
 * Keep this class simple and mutable: libGDX Json can round-trip it without custom serializers, and games can store it
 * inside their own settings data if they do not want to use MetaData directly.
 */
@kotlinx.serialization.Serializable
@kotlinx.serialization.SerialName("meta.input-profile")
class MetaUiInputProfile {
	var version = VERSION
	var horizontalAxis = 0
	var verticalAxis = 1
	var axisNavigationEnabled = true
	var keyboardBindings: Array<MetaUiKeyboardBindingProfile> = emptyArray()
	var controllerBindings: Array<MetaUiControllerBindingProfile> = emptyArray()

	companion object {
		const val VERSION = 1

		fun defaults(): MetaUiInputProfile = MetaUiInputBindings().toProfile()
	}
}

@kotlinx.serialization.Serializable
@kotlinx.serialization.SerialName("meta.keyboard-binding")
class MetaUiKeyboardBindingProfile() {
	var action: String = ""
	var keycodes: IntArray = IntArray(0)

	constructor(action: MetaUiAction, keycodes: IntArray) : this() {
		this.action = action.wireId
		this.keycodes = keycodes.copyOf()
	}
}

@kotlinx.serialization.Serializable
@kotlinx.serialization.SerialName("meta.controller-binding")
class MetaUiControllerBindingProfile() {
	var action: String = ""
	var semanticButtons: Array<String> = emptyArray()
	var rawButtonCodes: IntArray = IntArray(0)

	constructor(action: MetaUiAction, bindings: List<MetaControllerButtonBinding>) : this() {
		this.action = action.wireId
		val semanticButtons = ArrayList<String>(bindings.size)
		val rawButtonCodes = ArrayList<Int>(bindings.size)
		for (i in bindings.indices) {
			val binding = bindings[i]
			binding.semanticButton?.let { semanticButtons.add(it.wireId) }
			binding.rawButtonCode?.let { rawButtonCodes.add(it) }
		}
		this.semanticButtons = semanticButtons.toTypedArray()
		this.rawButtonCodes = rawButtonCodes.toIntArray()
	}
}
