package de.fatox.meta.api.encoding

import java.io.ByteArrayOutputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.zip.Deflater
import java.util.zip.DeflaterOutputStream
import kotlin.random.Random
import kotlin.test.assertContentEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
import org.junit.jupiter.api.Test

class CompressionTest {
	@Test
	fun `round trips independent inputs on concurrent workers`() {
		val start = CountDownLatch(1)
		val workers = Executors.newFixedThreadPool(4)
		try {
			val results = (0 until 4).map { seed ->
				workers.submit {
					start.await()
					val random = Random(seed)
					repeat(24) {
						val original = random.nextBytes(12_000)
						assertContentEquals(original, original.compress().decompress())
					}
				}
			}
			start.countDown()
			for (result in results) result.get(10, TimeUnit.SECONDS)
		} finally {
			workers.shutdownNow()
		}
	}

	@Test
	fun `empty streams round trip and truncated streams report an error`() {
		assertContentEquals(byteArrayOf(), byteArrayOf().compress().decompress())
		val compressed = "save data".encodeToByteArray().compress().byteArray
		assertFailsWith<IllegalStateException> {
			CompressedByteArray(compressed.copyOf(compressed.size - 2)).decompress()
		}
	}

	@Test
	fun `a stream requiring a preset dictionary is rejected`() {
		val dictionary = "settings language scale volume".encodeToByteArray()
		val output = ByteArrayOutputStream()
		Deflater().use { deflater ->
			deflater.setDictionary(dictionary)
			DeflaterOutputStream(output, deflater).use { it.write("settings volume".encodeToByteArray()) }
		}
		val error = assertFailsWith<IllegalStateException> { CompressedByteArray(output.toByteArray()).decompress() }
		assertTrue(error.message.orEmpty().contains("dictionary"))
	}
}
