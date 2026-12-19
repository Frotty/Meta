package de.fatox.meta

import com.badlogic.gdx.files.FileHandle
import de.fatox.meta.api.model.MetaAudioVideoData
import de.fatox.meta.api.model.MetaDisplayMode
import de.fatox.meta.api.model.MetaWindowData
import de.fatox.meta.api.ui.MetaDockLayoutData
import de.fatox.meta.assets.MetaData
import de.fatox.meta.assets.MetaDataKey
import de.fatox.meta.assets.get
import de.fatox.meta.input.MetaUiInputProfile
import java.nio.file.Files
import java.nio.file.Path
import javax.crypto.KeyGenerator

/** Run inside the renamed native executable. A fresh reader must recover each value from disk. */
fun main() {
	val root = FileHandle(Files.createTempDirectory(Path.of("."), "probe-").toFile())
	root.file().deleteOnExit()
	val store = MetaData.strict(root)
	val video = MetaDataKey<MetaAudioVideoData>("video")
	val value = MetaAudioVideoData(maxFps = 172, metaDisplayMode = MetaDisplayMode(2560, 1440, 144, 32))
	val file = store.save(video, value)
	check("\"maxFps\":172" in file.readString())
	check(MetaData.strict(root)[video] == value)
	file.writeString("{profile:001,maxFps:240}", false)
	check(MetaData.strict(root)[video] == MetaAudioVideoData(profile = "001", maxFps = 240))

	root.child("window").writeString("{x:25}", false)
	check(store[MetaDataKey<MetaWindowData>("window")].x == 25f)
	val dock = MetaDataKey<MetaDockLayoutData>("dock")
	store.save(dock, MetaDockLayoutData(55f))
	check(MetaData.strict(root)[dock].leftWidth == 55f)
	val input = MetaDataKey<MetaUiInputProfile>("input")
	store.save(input, MetaUiInputProfile.defaults())
	val profile = MetaData.strict(root)[input]
	check(profile.controllerBindings.any { it.action == "CONFIRM" } && profile.keyboardBindings.isNotEmpty())

	val secret = KeyGenerator.getInstance("AES").apply { init(128) }.generateKey()
	val slot = MetaDataKey<MetaAudioVideoData>("encrypted")
	MetaData.encrypted(root, secret).save(slot, value)
	check(MetaData.encrypted(root, secret)[slot] == value)
	val files = root.list()
	for (index in files.indices) files[index].file().deleteOnExit()
	println("Verified generated serializers, legacy JSON and AES-GCM in the obfuscated native image.")
}
