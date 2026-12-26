package de.fatox.meta.ui.components

import com.badlogic.gdx.scenes.scene2d.Actor
import com.badlogic.gdx.scenes.scene2d.utils.Layout

internal fun preferredWidth(actor: Actor): Float = (actor as? Layout)?.prefWidth ?: actor.width
internal fun preferredHeight(actor: Actor): Float = (actor as? Layout)?.prefHeight ?: actor.height
internal fun minimumWidth(actor: Actor): Float = (actor as? Layout)?.minWidth ?: actor.width
internal fun minimumHeight(actor: Actor): Float = (actor as? Layout)?.minHeight ?: actor.height

internal fun preferredHeightAtWidth(actor: Actor, assignedWidth: Float): Float {
	val layout = actor as? Layout ?: return actor.height
	if (actor.width != assignedWidth) {
		actor.width = assignedWidth
		layout.invalidate()
	}
	return layout.prefHeight
}

internal fun preferredWidthAtHeight(actor: Actor, assignedHeight: Float): Float {
	val layout = actor as? Layout ?: return actor.width
	if (actor.height != assignedHeight) {
		actor.height = assignedHeight
		layout.invalidate()
	}
	return layout.prefWidth
}

internal fun alignmentOffset(align: MetaFlexAlign, free: Float, invert: Boolean = false): Float {
	val offset = when (align) {
		MetaFlexAlign.START, MetaFlexAlign.STRETCH -> 0f
		MetaFlexAlign.CENTER -> free * 0.5f
		MetaFlexAlign.END -> free
	}
	return if (invert) free - offset else offset
}

internal fun checkedNonNegative(value: Float, label: String): Float {
	require(value.isFinite() && value >= 0f) { "$label must be finite and not negative" }
	return value
}
