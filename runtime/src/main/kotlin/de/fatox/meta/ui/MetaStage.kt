package de.fatox.meta.ui

import com.badlogic.gdx.Gdx
import com.badlogic.gdx.graphics.g2d.Batch
import com.badlogic.gdx.graphics.g2d.BitmapFont
import com.badlogic.gdx.math.Vector2
import com.badlogic.gdx.scenes.scene2d.Stage
import com.badlogic.gdx.scenes.scene2d.ui.Skin
import com.badlogic.gdx.scenes.scene2d.ui.Table
import com.badlogic.gdx.utils.Disposable
import com.badlogic.gdx.utils.viewport.ScreenViewport
import de.fatox.meta.api.MetaInputProcessor
import de.fatox.meta.ui.components.updateMetaScrollFocus

/**
 * Standalone UI host for games that own their render loop, including single-threaded TeaVM clients.
 * Owns the active Meta skin and stage. The caller owns the batch, input and injected FontProvider.
 * Supply a separate skin-owned default font on platforms without libGDX classpath resources.
 */
class MetaStage(
	batch: Batch,
	private val input: MetaInputProcessor,
	defaultFont: BitmapFont,
) : Disposable {
	private val viewport = ScreenViewport()
	val stage = Stage(viewport, batch)
	private val pointer = Vector2()
	var ready = false
		private set

	init {
		MetaSkin.beginIncrementalInitialize(Skin().apply { add("default-font", defaultFont) })
		input.addGlobalInputProcessor(stage)
	}

	/** Call once per frame before building widgets. */
	fun prepare(millis: Int): Boolean {
		if (!ready) ready = MetaSkin.updateIncrementalInitialize(millis)
		return ready
	}

	fun resize(width: Int, height: Int, unitsPerPixel: Float = 1f) {
		if (width <= 0 || height <= 0) return
		viewport.unitsPerPixel = unitsPerPixel
		viewport.update(width, height, true)
	}

	fun addTable(table: Table) {
		check(ready)
		table.setFillParent(true)
		stage.addActor(table)
	}

	fun draw(delta: Float) {
		viewport.apply()
		stage.act(delta)
		stage.screenToStageCoordinates(pointer.set(Gdx.input.x.toFloat(), Gdx.input.y.toFloat()))
		updateMetaScrollFocus(stage, stage.hit(pointer.x, pointer.y, true))
		stage.draw()
	}

	override fun dispose() {
		input.removeGlobalInputProcessor(stage)
		stage.dispose()
		MetaSkin.dispose()
	}
}
