@file:JvmName("CompressionUtils")
@file:Suppress("NOTHING_TO_INLINE")

package de.fatox.meta.api.encoding

import java.io.ByteArrayOutputStream
import java.util.zip.Deflater
import java.util.zip.Inflater

private const val BUFFER_LENGTH: Int = 1024

@JvmInline
value class CompressedByteArray(val byteArray: ByteArray)
@JvmInline
value class Base64EncodedByteArray(val byteArray: ByteArray)

inline fun ByteArrayOutputStream.toCompressedByteArray(): CompressedByteArray = CompressedByteArray(toByteArray())

fun CompressedByteArray.decompress(): ByteArray {
	val inflater = Inflater()
	try {
		inflater.setInput(byteArray)
		val output = ByteArrayOutputStream(byteArray.size)
		val buffer = ByteArray(BUFFER_LENGTH)
		while (!inflater.finished()) {
			val n = inflater.inflate(buffer)
			if (n == 0 && !inflater.finished()) {
				if (inflater.needsDictionary()) error("Compressed data requires a preset dictionary")
				if (inflater.needsInput()) error("Truncated or invalid compressed data")
			}
			output.write(buffer, 0, n)
		}
		return output.toByteArray()
	} finally {
		inflater.end()
	}
}

fun ByteArray.compress(): CompressedByteArray {
	val deflater = Deflater()
	try {
		deflater.setInput(this)
		deflater.finish()
		val output = ByteArrayOutputStream(size)
		val buffer = ByteArray(BUFFER_LENGTH)
		while (!deflater.finished()) output.write(buffer, 0, deflater.deflate(buffer))
		return output.toCompressedByteArray()
	} finally {
		deflater.end()
	}
}
