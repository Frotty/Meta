package de.fatox.meta.api.extensions

import com.badlogic.gdx.files.FileHandle
import java.io.IOException
import java.nio.file.Path
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

class FileHandleTest {
	@Test
	fun `atomic writes preserve a neighboring file that ends with tmp`(@TempDir directory: Path) {
		val root = FileHandle(directory.toFile())
		val sibling = root.child("settings.json.tmp").apply { writeString("keep", false) }
		val target = root.child("settings.json").apply { writeString("old", false) }
		target.writeBytesAtomic("new".encodeToByteArray())

		assertEquals("new", target.readString())
		assertEquals("keep", sibling.readString())
		assertEquals(2, root.list().size)
	}

	@Test
	fun `a failed atomic rename removes only the scratch file`(@TempDir directory: Path) {
		val root = FileHandle(directory.toFile())
		val target = root.child("settings.json")
		val existing = target.child("keep.txt").apply { writeString("keep", false) }

		assertFailsWith<IOException> { target.writeBytesAtomic("new".encodeToByteArray()) }
		assertEquals("keep", existing.readString())
		assertEquals(listOf("settings.json"), root.list().map { it.name() })
	}
}
