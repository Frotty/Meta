package de.fatox.meta.assets

import com.badlogic.gdx.files.FileHandle
import com.badlogic.gdx.utils.Json
import de.fatox.meta.api.model.MetaAudioVideoData
import de.fatox.meta.api.model.MetaDisplayMode
import de.fatox.meta.api.model.MetaWindowData
import de.fatox.meta.api.ui.MetaDockLayoutData
import de.fatox.meta.assets.MetaData.StoredValue
import de.fatox.meta.input.MetaUiInputProfile
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import javax.crypto.KeyGenerator
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

class MetaDataFormatsTest {
	@TempDir lateinit var directory: File
	private val root get() = FileHandle(directory)
	private val slot = MetaDataKey<MetaAudioVideoData>("slot")
	private val settings = MetaAudioVideoData(
		profile = "Voyager 你好", maxFps = 144, masterVolume = 0.125f,
		metaDisplayMode = MetaDisplayMode(3840, 2160, 144, 32, 1),
	)

	@Test
	fun `legacy profile identifiers keep their spelling and numeric settings remain numbers`() {
		val legacy = Json()
		for (name in listOf("001", "123", "1e2", "-90", "Main")) {
			val expected = MetaAudioVideoData(profile = name, maxFps = 240)
			val file = root.child("slot")
			file.writeString(legacy.toJson(expected), false)
			val store = MetaData.strict(root)
			val migrated = store[slot]
			assertEquals(expected, migrated)
			assertFalse(root.child("slot.corrupt").exists())
			store.save(slot, migrated)
			assertTrue("\"profile\":\"$name\"" in file.readString())
			assertTrue("\"maxFps\":240" in file.readString())
			assertEquals(expected, MetaData.strict(root)[slot])
		}
	}

	@Test
	fun `old minimal files and new standard files work in both directions`() {
		val legacy = Json()
		val store = MetaData.strict(root)
		fun <T : Any> roundTrip(name: String, data: T) {
			val key = MetaDataKey<T>(name)
			val file = root.child(name)
			val original = legacy.toJson(data)
			file.writeString(original, false, "UTF-8")
			val loaded = store.read(key, data::class).valueOrNull!!
			assertEquals(original, legacy.toJson(loaded))
			store.save(key, loaded)
			val generated = file.readString("UTF-8")
			assertTrue(generated.startsWith("{\""))
			assertEquals(original, legacy.toJson(legacy.fromJson(data.javaClass, generated)))
			assertEquals(original, legacy.toJson(MetaData.strict(root).get(key, data::class)))
		}
		roundTrip("video", settings)
		roundTrip("window", MetaWindowData(x = 24f, displayed = true, dockSide = "left"))
		roundTrip("dock", MetaDockLayoutData(100f, 275.5f))
		roundTrip("input", MetaUiInputProfile.defaults())
		assertEquals("{}", store.save(slot, MetaAudioVideoData()).readString())
	}

	@Serializable @SerialName("game.record")
	private data class Before(val score: Int)

	@Serializable @SerialName("game.record")
	private data class A(@SerialName("score") val b: Int)

	@Serializable @SerialName("game.record")
	private data class Future(val score: Int, val token: String)

	@Test
	fun `strict stores use registered factories and wire names even without a no-arg constructor`() {
		val key = MetaDataKey<A>("game")
		val store = MetaData.strict(root)
		assertFailsWith<IllegalArgumentException> { store.getOrCreate(key, A::class) }
		assertFailsWith<IllegalArgumentException> { store.save(key, A(3)) }
		assertFalse(store.has(key))
		store.register(A::class, A.serializer()) { A(7) }
		assertEquals(A(7), store.getOrCreate(key, A::class))
		assertEquals("""{"score":7}""", root.child("game").readString())
		assertFailsWith<IllegalStateException> { store.register(A::class, A.serializer()) { A(8) } }
	}

	@Test
	fun `class tags in an old JSON file cannot direct the generated reader to another type`() {
		root.child("slot").writeString("""{class:de.fatox.meta.api.model.MetaWindowData,x:100}""", false)
		assertEquals(StoredValue.Absent, MetaData(root).read(slot))
		assertTrue(directory.listFiles()!!.single().name.contains(MetaData.CORRUPT_SUFFIX))
	}

	private fun aes() = KeyGenerator.getInstance("AES").apply { init(128) }.generateKey()

	@Serializable @SerialName("game.links")
	private data class Links(val links: Map<String, List<String>> = emptyMap())

	@Test
	fun `migrate a legacy map only on decode failure and never rewrite on read`() {
		val key = MetaDataKey<Links>("links")
		val file = root.child(key.name)
		val old = """{links:{class:old.Map,world:[001,1e2,hello]}}"""
		file.writeString(old, false)
		var attempts = 0
		fun open() = MetaData.strict(root).apply {
			registerMigrating(Links::class, Links.serializer(), { tree ->
				attempts++
				val map = tree.get("links")
				if (map?.getString("class", null) == "old.Map") map.remove("class")
			}, ::Links)
		}
		val store = open()
		val expected = Links(mapOf("world" to listOf("001", "1e2", "hello")))
		assertEquals(expected, store[key])
		assertEquals(old, file.readString())
		assertTrue(store.trySave(key, expected))
		assertFalse("old.Map" in file.readString())
		assertEquals(expected, open()[key])
		assertEquals(1, attempts)
	}

	@Test
	fun `strict rollback and failed migration protect originals until a successful reread`() {
		val key = MetaDataKey<A>("game")
		val file = root.child(key.name)
		val store = MetaData.strict(root).apply {
			registerMigrating(A::class, A.serializer(), { require(!it.has("unsupported")) }) { A(0) }
		}
		for (original in listOf("""{"score":7,"token":"future"}""", "{unsupported:1}", "{score:")) {
			file.writeString(original, false)
			assertIs<StoredValue.Unreadable>(store.read(key))
			assertEquals(A(0), store.getOrCreate(key, A::class))
			assertFalse(store.trySave(key, A(42)))
			assertEquals(original, file.readString())
			assertEquals(1, directory.listFiles()!!.size)
		}
		file.writeString("{score:12}", false)
		assertEquals(A(12), store[key])
		assertTrue(store.trySave(key, A(13)))
		assertEquals("""{"score":13}""", file.readString())
		assertFailsWith<IllegalArgumentException> {
			MetaData.encrypted(root, aes()).registerMigrating(A::class, A.serializer(), {}) { A(0) }
		}
	}

	@Test
	fun `authenticated data stays readable after a class and property rename`() {
		val secret = aes()
		val original = MetaData.encrypted(root, secret)
		original.register(Before::class, Before.serializer()) { Before(0) }
		original.save(MetaDataKey("points"), Before(42))
		val updated = MetaData.encrypted(root, secret)
		updated.register(A::class, A.serializer()) { A(0) }
		assertEquals(A(42), updated[MetaDataKey<A>("points")])
	}

	@Test
	fun `a newer authenticated schema survives rollback without exposing the payload in diagnostics`() {
		val secret = aes()
		val newer = MetaData.encrypted(root, secret)
		newer.register(Future::class, Future.serializer()) { Future(0, "") }
		val file = newer.save(MetaDataKey("points"), Future(10, "private record"))
		val bytes = file.readBytes()
		val older = MetaData.encrypted(root, secret)
		older.register(Before::class, Before.serializer()) { Before(0) }
		val key = MetaDataKey<Before>("points")
		val failure = assertIs<StoredValue.Unreadable>(older.read(key))
		assertFalse(failure.cause.stackTraceToString().contains("private record"))
		assertFalse(older.trySave(key, Before(1)))
		assertContentEquals(bytes, file.readBytes())
	}

	@Test
	fun `sealed records use fresh nonces and skip unchanged writes`() {
		val secret = aes()
		val store = MetaData.encrypted(root, secret)
		val file = store.save(slot, settings)
		val bytes = file.readBytes()
		assertFalse(bytes.toString(Charsets.ISO_8859_1).contains("Voyager"))
		assertEquals(settings, MetaData.encrypted(root, secret)[slot])
		assertTrue(store.trySave(slot, settings.copy()))
		assertContentEquals(bytes, file.readBytes())
		store.save(slot, settings.copy(maxFps = 60))
		store.save(slot, settings)
		assertFalse(bytes.contentEquals(file.readBytes()))
	}

	@Test
	fun `wrong keys and plain stores cannot replace encrypted files even on a write before read`() {
		val file = MetaData.encrypted(root, aes()).save(slot, settings)
		val bytes = file.readBytes()
		for (store in listOf(MetaData.encrypted(root, aes()), MetaData(root), MetaData.strict(root))) {
			assertFalse(store.trySave(slot, MetaAudioVideoData()))
			assertIs<StoredValue.Unreadable>(store.read(slot))
			assertEquals(MetaAudioVideoData(), store.getOrCreate(slot, MetaAudioVideoData::class))
			assertFalse(store.trySave(slot, settings))
			assertContentEquals(bytes, file.readBytes())
		}
	}

	@Test
	fun `slot and schema are authenticated and every read checks the disk even at the same timestamp`() {
		val store = MetaData.encrypted(root, aes())
		val file = store.save(slot, settings)
		val bytes = file.readBytes()
		val time = file.lastModified()
		root.child("copy").writeBytes(bytes, false)
		assertIs<StoredValue.Unreadable>(store.read(MetaDataKey<MetaAudioVideoData>("copy")))
		assertIs<StoredValue.Unreadable>(store.read(MetaDataKey<MetaWindowData>("slot")))
		assertEquals(settings, store[slot])

		val tampered = bytes.copyOf().apply { this[lastIndex] = (last().toInt() xor 1).toByte() }
		val unsupported = bytes.copyOf().apply { this[4] = 2 }
		for (damaged in listOf(tampered, unsupported, bytes.copyOf(12), "{}".toByteArray())) {
			file.writeBytes(damaged, false)
			assertTrue(file.file().setLastModified(time))
			assertIs<StoredValue.Unreadable>(store.read(slot))
			assertFalse(store.trySave(slot, settings))
			assertContentEquals(damaged, file.readBytes())
			file.writeBytes(bytes, false)
			assertEquals(settings, store[slot])
			assertTrue(store.trySave(slot, settings))
		}
	}
}
