package de.fatox.meta.assets

import de.fatox.meta.api.model.MetaAudioVideoData
import de.fatox.meta.api.model.MetaDisplayMode
import de.fatox.meta.api.model.MetaWindowData
import de.fatox.meta.api.ui.MetaDockLayoutData
import de.fatox.meta.input.MetaUiControllerBindingProfile
import de.fatox.meta.input.MetaUiInputProfile
import de.fatox.meta.input.MetaUiKeyboardBindingProfile
import org.junit.jupiter.api.Test
import java.lang.reflect.Modifier
import kotlin.test.assertTrue

/**
 * Generated serializers define the keys written by MetaData. Games may also embed these models
 * in libGDX Json settings, so keep checking the original JVM field names for those callers.
 */
class PersistedFieldNamesTest {
	@Test
	fun `persisted field names are pinned`() {
		val pinned: List<Pair<Class<*>, List<String>>> = listOf(
			MetaAudioVideoData::class.java to listOf(
				"profile", "hd", "resizeable", "borderless", "fullscreen", "x", "y", "width", "height",
				"displayMode", "vsyncEnabled", "maxFps", "videoDebug", "masterVolume", "musicVolume", "soundVolume",
				"metaDisplayMode", "runWithUI", "windowedBoundsInitialized", "maximized",
			),
			MetaDisplayMode::class.java to listOf(
				"width", "height", "refreshRate", "bitsPerPixel", "monitorIndex",
			),
			MetaWindowData::class.java to listOf(
				"name", "x", "y", "width", "height", "displayed", "dialog", "viewportWidth", "viewportHeight",
				"horizontalAnchor", "verticalAnchor", "horizontalDistance", "verticalDistance",
				"dockSide", "dockOrder", "dockHeight", "dockFill",
			),
			MetaDockLayoutData::class.java to listOf("leftWidth", "rightWidth"),
			MetaUiInputProfile::class.java to listOf(
				"version", "horizontalAxis", "verticalAxis", "axisNavigationEnabled",
				"keyboardBindings", "controllerBindings",
			),
			MetaUiKeyboardBindingProfile::class.java to listOf("action", "keycodes"),
			MetaUiControllerBindingProfile::class.java to listOf("action", "semanticButtons", "rawButtonCodes"),
		)

		val formats = MetaDataFormats(allowLegacy = false)
		val missing = ArrayList<String>()
		for (index in pinned.indices) {
			val (type, names) = pinned[index]
			val descriptor = checkNotNull(formats.find(type.kotlin)).serializer.descriptor
			val keys = (0 until descriptor.elementsCount).map(descriptor::getElementName)
			val declared = type.declaredFields
				.filter { !Modifier.isStatic(it.modifiers) && !it.isSynthetic }
				.map { it.name }
				.toSet()
			for (nameIndex in names.indices) {
				val name = names[nameIndex]
				if (name !in keys) missing.add("generated ${type.simpleName}.$name")
				if (name !in declared) missing.add("legacy ${type.simpleName}.$name")
			}
		}

		assertTrue(
			missing.isEmpty(),
			"persisted field(s) renamed or removed: $missing. Every save already written uses the old name, so " +
				"this is a data migration, not a rename. Restore the name, or decide explicitly what happens to " +
				"existing saves and re-pin here.",
		)
	}
}
