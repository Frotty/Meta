package de.fatox.meta.api.extensions

import com.badlogic.gdx.Files.FileType
import com.badlogic.gdx.files.FileHandle
import com.badlogic.gdx.utils.GdxRuntimeException
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.nio.file.StandardOpenOption

/**
 * Writes and flushes [bytes] to a private sibling file before publishing them with an atomic rename.
 * The destination remains available with its previous contents until the replacement is ready.
 */
fun FileHandle.writeBytesAtomic(bytes: ByteArray) {
	val fileType = type()
	if (fileType == FileType.Internal || fileType == FileType.Classpath) {
		throw GdxRuntimeException("Cannot write to a $fileType file: $this")
	}
	val destination = file().toPath().toAbsolutePath()
	val directory = Files.createDirectories(destination.parent)
	val temporary = Files.createTempFile(directory, ".meta-write-", ".tmp")
	try {
		FileChannel.open(temporary, StandardOpenOption.WRITE).use { channel ->
			val buffer = ByteBuffer.wrap(bytes)
			while (buffer.hasRemaining()) channel.write(buffer)
			channel.force(true)
		}
		Files.move(temporary, destination, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
	} catch (failure: Throwable) {
		try {
			Files.deleteIfExists(temporary)
		} catch (cleanupFailure: Throwable) {
			if (cleanupFailure !== failure) failure.addSuppressed(cleanupFailure)
		}
		throw failure
	}
}
