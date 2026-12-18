package de.fatox.meta.assets

import java.io.IOException
import java.security.GeneralSecurityException
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Binary header, version, fresh 96-bit nonce, AES-GCM ciphertext and 128-bit tag. */
internal class MetaDataEncryption(private val secret: SecretKey) {
	private val random = SecureRandom()

	init {
		require(secret.algorithm.equals("AES", ignoreCase = true)) { "MetaData requires an AES key" }
	}

	fun seal(key: String, type: String, bytes: ByteArray): ByteArray {
		val nonce = ByteArray(NONCE_BYTES).also(random::nextBytes)
		return crypt {
			val cipher = cipher(Cipher.ENCRYPT_MODE, nonce, key, type)
			val result = ByteArray(HEADER_SIZE + cipher.getOutputSize(bytes.size))
			MAGIC.copyInto(result)
			result[MAGIC.size] = VERSION
			nonce.copyInto(result, MAGIC.size + 1)
			cipher.doFinal(bytes, 0, bytes.size, result, HEADER_SIZE)
			result
		}
	}

	fun open(key: String, type: String, bytes: ByteArray): ByteArray {
		if (bytes.size < HEADER_SIZE + TAG_BITS / 8 || !hasMagic(bytes) || bytes[MAGIC.size] != VERSION) {
			throw IOException("Invalid or unsupported encrypted metadata header")
		}
		val nonce = bytes.copyOfRange(MAGIC.size + 1, HEADER_SIZE)
		return crypt {
			cipher(Cipher.DECRYPT_MODE, nonce, key, type).doFinal(bytes, HEADER_SIZE, bytes.size - HEADER_SIZE)
		}
	}

	private fun cipher(mode: Int, nonce: ByteArray, key: String, type: String): Cipher =
		Cipher.getInstance("AES/GCM/NoPadding").apply {
			init(mode, secret, GCMParameterSpec(TAG_BITS, nonce))
			updateAAD(MAGIC)
			updateAAD(byteArrayOf(VERSION))
			// Bind to the logical slot and schema, independent of drive letter and platform separator.
			updateAAD(key.replace('\\', '/').toByteArray())
			updateAAD(byteArrayOf(0))
			updateAAD(type.toByteArray())
		}

	private inline fun crypt(operation: () -> ByteArray): ByteArray = try {
		operation()
	} catch (failure: GeneralSecurityException) {
		throw IOException("Encrypted metadata operation failed", failure)
	}

	companion object {
		private val MAGIC = byteArrayOf(0x89.toByte(), 0x4d, 0x44, 0x53)
		private const val VERSION: Byte = 1
		private const val NONCE_BYTES = 12
		private const val TAG_BITS = 128
		private val HEADER_SIZE = MAGIC.size + 1 + NONCE_BYTES

		// The leading marker cannot start a UTF-8 document. Also refuse truncated envelopes.
		fun requirePlaintext(bytes: ByteArray) {
			if (bytes.isNotEmpty() && bytes[0] == MAGIC[0]) throw IOException("Encrypted metadata needs its key")
		}

		private fun hasMagic(bytes: ByteArray): Boolean {
			if (bytes.size < MAGIC.size) return false
			for (i in MAGIC.indices) if (bytes[i] != MAGIC[i]) return false
			return true
		}
	}
}
