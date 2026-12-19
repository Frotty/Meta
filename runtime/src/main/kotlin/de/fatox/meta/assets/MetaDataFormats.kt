package de.fatox.meta.assets

import com.badlogic.gdx.utils.JsonReader
import com.badlogic.gdx.utils.JsonValue
import com.badlogic.gdx.utils.JsonWriter
import de.fatox.meta.api.model.MetaAudioVideoData
import de.fatox.meta.api.model.MetaDisplayMode
import de.fatox.meta.api.model.MetaWindowData
import de.fatox.meta.api.ui.MetaDockLayoutData
import de.fatox.meta.input.MetaUiControllerBindingProfile
import de.fatox.meta.input.MetaUiInputProfile
import de.fatox.meta.input.MetaUiKeyboardBindingProfile
import kotlinx.serialization.KSerializer
import kotlinx.serialization.SerializationException
import kotlinx.serialization.descriptors.PrimitiveKind
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.descriptors.StructureKind
import kotlinx.serialization.json.Json
import kotlin.reflect.KClass

/** Class tokens are lookup keys only. Never resolve a class, constructor or field by a name from disk. */
internal class MetaDataFormats(private val allowLegacy: Boolean) {
	class Format<T : Any>(
		val serializer: KSerializer<T>,
		val defaults: () -> T,
		private val migrate: ((JsonValue) -> Unit)?,
	) {
		fun decode(text: String, legacySyntax: Boolean): T {
			try {
				return Json.decodeFromString(serializer, text)
			} catch (failure: SerializationException) {
				if (!legacySyntax) throw failure
				// Old libGDX minimal JSON allowed unquoted keys and values. Normalize the syntax
				// with its tree parser, without handing class selection back to Json.fromJson.
				val tree = JsonReader().parse(text)
				migrate?.invoke(tree)
				restoreLegacyStrings(tree, serializer.descriptor)
				return Json.decodeFromString(serializer, tree.toJson(JsonWriter.OutputType.json))
			}
		}

		// JsonReader retains the original spelling of a number in asString(). Restore it before
		// toJson turns an unquoted string such as 001 or 1e2 into the number 1 or 100.
		private fun restoreLegacyStrings(value: JsonValue, descriptor: SerialDescriptor) {
			if (descriptor.isInline) return restoreLegacyStrings(value, descriptor.getElementDescriptor(0))
			if (value.isNumber && descriptor.kind == PrimitiveKind.STRING) value.set(value.asString())
			var child = value.child
			while (child != null) {
				val index = when (descriptor.kind) {
					StructureKind.CLASS -> descriptor.getElementIndex(child.name ?: return)
					StructureKind.LIST -> 0
					StructureKind.MAP -> 1
					else -> return
				}
				if (index >= 0) restoreLegacyStrings(child, descriptor.getElementDescriptor(index))
				child = child.next
			}
		}

		fun encode(value: T): ByteArray = Json.encodeToString(serializer, value).toByteArray()
	}

	private val formats = mutableMapOf<KClass<*>, Format<*>>()

	init {
		register(MetaAudioVideoData::class, MetaAudioVideoData.serializer(), ::MetaAudioVideoData)
		register(MetaDisplayMode::class, MetaDisplayMode.serializer(), ::MetaDisplayMode)
		register(MetaWindowData::class, MetaWindowData.serializer(), ::MetaWindowData)
		register(MetaDockLayoutData::class, MetaDockLayoutData.serializer(), ::MetaDockLayoutData)
		register(MetaUiInputProfile::class, MetaUiInputProfile.serializer(), ::MetaUiInputProfile)
		register(MetaUiKeyboardBindingProfile::class, MetaUiKeyboardBindingProfile.serializer(), ::MetaUiKeyboardBindingProfile)
		register(MetaUiControllerBindingProfile::class, MetaUiControllerBindingProfile.serializer(), ::MetaUiControllerBindingProfile)
	}

	fun <T : Any> register(
		type: KClass<T>,
		serializer: KSerializer<T>,
		defaults: () -> T,
		migrate: ((JsonValue) -> Unit)? = null,
	) {
		check(type !in formats) { "A serializer is already registered for $type" }
		formats[type] = Format(serializer, defaults, migrate)
	}

	@Suppress("UNCHECKED_CAST")
	fun <T : Any> find(type: KClass<out T>): Format<T>? {
		val format = formats[type]
		require(format != null || allowLegacy) { "Register an explicit MetaData serializer for $type before use" }
		return format as Format<T>?
	}
}
