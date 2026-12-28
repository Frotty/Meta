package de.fatox.meta.desktop

import com.badlogic.gdx.Gdx
import com.badlogic.gdx.backends.lwjgl3.audio.OpenALLwjgl3Audio
import com.badlogic.gdx.files.FileHandle
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.lwjgl.openal.ALC10.alcCreateContext
import org.lwjgl.openal.ALC10.alcDestroyContext
import org.lwjgl.openal.ALC10.alcGetContextsDevice
import org.lwjgl.openal.ALC10.alcGetCurrentContext
import org.lwjgl.openal.ALC10.alcMakeContextCurrent
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

internal class OpenALContextFailureTest {
	// Count calls at the unsafe boundary while leaving libGDX's maps, playback and native context intact.
	private class Audio : OpenALLwjgl3Audio() {
		var lookups = 0
		var playbackReads = 0
		override fun getSoundId(sourceId: Int): Long {
			playbackReads++
			return super.getSoundId(sourceId)
		}

		override fun getSourceId(soundId: Long): Int {
			lookups++
			return super.getSourceId(soundId)
		}
	}

	@Test
	fun `muffling survives context loss teardown and a fresh backend with the same playback id`(@TempDir dir: Path) {
		val previous = Gdx.audio
		val handler = DesktopSoundHandler()
		val wav = silentWav(dir)
		try {
			repeat(2) {
				val audio = Audio()
				Gdx.audio = audio
				val context = alcGetCurrentContext()
				assertNotEquals(0L, context)
				val sound = audio.newSound(wav)
				try {
					val id = sound.loop()
					assertEquals(0L, id)
					handler.muffle(sound, id, 1f)
					assertEquals(1, audio.lookups)
					val beforeLoss = audio.playbackReads
					val other = alcCreateContext(alcGetContextsDevice(context), intArrayOf(0))
					assertNotEquals(0L, other)
					try {
						for (unusable in longArrayOf(0L, other)) {
							assertTrue(alcMakeContextCurrent(unusable))
							handler.update()
							assertEquals(beforeLoss, audio.playbackReads)
							handler.muffle(sound, id, 0f)
							assertEquals(1, audio.lookups)
						}
					} finally {
						check(alcMakeContextCurrent(context))
						alcDestroyContext(other)
					}
					handler.update()
					assertTrue(audio.playbackReads > beforeLoss)
					handler.muffle(sound, id, 0f)
					assertEquals(2, audio.lookups)
					sound.stop()
					handler.update()
				} finally {
					sound.dispose()
					audio.dispose()
				}
				// A posted callback can still see the previous Gdx.audio during shutdown.
				handler.muffle(sound, 0L, 1f)
				handler.update()
				assertEquals(2, audio.lookups)
			}
		} finally {
			Gdx.audio = previous
		}
	}

	private fun silentWav(dir: Path): FileHandle {
		val pcm = 16000
		val wav = ByteBuffer.allocate(44 + pcm).order(ByteOrder.LITTLE_ENDIAN)
			.put("RIFF".toByteArray()).putInt(36 + pcm).put("WAVEfmt ".toByteArray()).putInt(16)
			.putShort(1).putShort(1).putInt(8000).putInt(16000).putShort(2).putShort(16)
			.put("data".toByteArray()).putInt(pcm)
		return FileHandle(Files.write(dir.resolve("silence.wav"), wav.array()).toFile())
	}
}
