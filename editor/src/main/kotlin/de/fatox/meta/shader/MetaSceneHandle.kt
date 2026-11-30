package de.fatox.meta.shader

import com.badlogic.gdx.files.FileHandle
import de.fatox.meta.api.entity.EntityManager
import de.fatox.meta.api.model.MetaSceneData
import de.fatox.meta.entity.Meta3DEntity
import de.fatox.meta.entity.MetaEntityManager
import de.fatox.meta.reactive.ReactiveValue
import de.fatox.meta.reactive.signal

class MetaSceneHandle(var data: MetaSceneData, shaderComposition: ShaderComposition?, val sceneFile: FileHandle) {
	var entityManager: EntityManager<Meta3DEntity> = MetaEntityManager()

	private val composition = signal(shaderComposition)
	internal val shaderCompositionValue: ReactiveValue<ShaderComposition?> get() = composition
	var shaderComposition: ShaderComposition?
		get() = composition.peek()
		set(value) { composition.value = value }
}
