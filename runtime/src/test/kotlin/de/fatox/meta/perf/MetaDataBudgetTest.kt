package de.fatox.meta.perf

import com.badlogic.gdx.files.FileHandle
import de.fatox.meta.assets.MetaData
import de.fatox.meta.assets.MetaDataKey
import de.fatox.meta.assets.TestSettings
import de.fatox.meta.injection.MetaInject
import de.fatox.meta.test.AllocationProbe
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class MetaDataBudgetTest {
	@Test fun `comparing an unchanged snapshot avoids full file copies`(@TempDir root: File) {
		assumeTrue(AllocationProbe.isSupported)
		MetaInject.global(clear = true) { singleton("gameName") { "metadata-budget" } }
		try {
			val store = MetaData(FileHandle(root))
			val key = MetaDataKey<TestSettings>("snapshot.json")
			val size = 65536
			val settings = TestSettings().apply { difficulty = "A".repeat(size) + "x" }
			val file = store.save(key, settings).file()
			assertTrue(file.length() > size)
			assertTrue(file.setLastModified(1000000000L))
			val stamp = file.lastModified()
			// Java 25 with compact strings measured 197408 bytes, down from 463872.
			val bytes = AllocationProbe.measure(25, 20) { store.save(key, settings) }
			assertEquals(stamp, file.lastModified())
			assertTrue(bytes in 0L..(4L * size), "Unchanged snapshot allocated $bytes bytes")
		} finally {
			MetaInject.global(clear = true) {}
		}
	}
}
