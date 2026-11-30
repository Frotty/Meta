package de.fatox.meta.ide

import com.badlogic.gdx.files.FileHandle
import de.fatox.meta.shader.MetaSceneHandle
import de.fatox.meta.shader.ShaderComposition

interface SceneManager {
	fun createNew(name: String): MetaSceneHandle
	fun loadScene(projectFile: FileHandle)
	fun saveScene(sceneHandle: MetaSceneHandle)
}

internal fun SceneManager.selectComposition(
	scene: MetaSceneHandle,
	composition: ShaderComposition?,
	projectManager: ProjectManager,
) {
	if (scene.shaderComposition === composition) return
	val previousPath = scene.data.compositionPath
	scene.data.compositionPath = composition?.let { projectManager.relativize(it.compositionHandle) }.orEmpty()
	try {
		saveScene(scene)
	} catch (failure: Throwable) {
		scene.data.compositionPath = previousPath
		throw failure
	}
	scene.shaderComposition = composition
}
