package de.fatox.meta.desktop

import com.badlogic.gdx.backends.lwjgl3.Lwjgl3ApplicationConfiguration

object MetaDesktopAudio {
	/** Sounds and music tracks that can play at once. libGDX's default of 16 silently drops sounds in busy scenes. */
	const val CHANNELS = 48

	private const val BUFFER_SIZE = 512
	private const val BUFFER_COUNT = 9

	/** Call before starting `Lwjgl3Application`. Music buffering keeps libGDX's defaults. */
	fun configure(config: Lwjgl3ApplicationConfiguration, channels: Int = CHANNELS) {
		config.setAudioConfig(channels, BUFFER_SIZE, BUFFER_COUNT)
	}
}
