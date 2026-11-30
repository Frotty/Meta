package de.fatox.meta.ui.components

import com.badlogic.gdx.graphics.g2d.Batch
import com.badlogic.gdx.scenes.scene2d.Stage
import com.badlogic.gdx.scenes.scene2d.ui.Widget
import de.fatox.meta.api.graphics.Renderer
import de.fatox.meta.injection.MetaInject.Companion.inject
import de.fatox.meta.reactive.Disposable
import de.fatox.meta.reactive.ReactiveValue
import de.fatox.meta.reactive.effect
import de.fatox.meta.shader.EditorSceneRenderer
import de.fatox.meta.shader.MetaSceneHandle
import de.fatox.meta.shader.MetaShaderComposer

class SceneWidget internal constructor(
	val sceneHandle: MetaSceneHandle,
	private val renderer: Renderer,
	private val changes: ReactiveValue<Int>,
) : Widget() {
	constructor(sceneHandle: MetaSceneHandle) : this(sceneHandle, inject(), inject<MetaShaderComposer>().changes)

	private var changesSubscription: Disposable? = null

	override fun setStage(stage: Stage?) {
		val previousStage = this.stage
		super.setStage(stage)
		if (previousStage === stage) return
		if (stage == null) dispose() else onShown()
	}

	private fun onShown() {
		if (changesSubscription == null) {
			(renderer as? EditorSceneRenderer)?.sceneHandle = sceneHandle
			changesSubscription = effect("editor scene layout") {
				changes.value
				sceneHandle.shaderCompositionValue.value
				invalidate()
			}
		}
	}

	override fun layout() {
		if (changesSubscription != null && width >= 1f && height >= 1f) {
			renderer.rebuild(width.toInt(), height.toInt())
		}
	}

	override fun draw(batch: Batch, parentAlpha: Float) {
		if (changesSubscription == null) return
		validate()
		if (width < 1f || height < 1f) return
		batch.end()
		try {
			renderer.render(x, y)
		} finally {
			batch.begin()
		}
	}

	fun dispose() {
		changesSubscription?.dispose()
		changesSubscription = null
		if (renderer is EditorSceneRenderer && renderer.sceneHandle === sceneHandle) {
			renderer.sceneHandle = null
		}
	}
}
