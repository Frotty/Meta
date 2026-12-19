package de.fatox.meta.api.graphics

import com.badlogic.gdx.files.FileHandle
import com.badlogic.gdx.utils.Array
import de.fatox.meta.api.model.GLShaderData
import de.fatox.meta.api.model.RenderTargetData

class GLShaderHandle(
	val shaderHandle: FileHandle,
	vertexHandle: FileHandle,
	fragmentHandle: FileHandle,
	var data: GLShaderData,
) {
	var fragmentHandle: FileHandle = fragmentHandle
		set(value) {
			val next = readTargets(value)
			targets.clear()
			targets.addAll(next)
			field = value.also { data.fragmentFilePath = it.path() }
		}
	var vertexHandle: FileHandle = vertexHandle
		set(value) {
			field = value.also { data.vertexFilePath = it.path() }
		}

	val targets: Array<RenderTargetData> = readTargets(fragmentHandle)

	override fun toString(): String = data.name
}

private val comments = Regex("""//[^\r\n]*|/\*(?s:.*?)\*/""")
private val output = Regex(
	"""\blayout\s*\(([^()]*)\)\s*out\s+(?:(?:lowp|mediump|highp)\s+)?(vec[2-4])\s+(\w+)\s*;""",
)
private val locationQualifier = Regex("""(?:^|,)\s*location\s*=\s*(\d+)\s*(?:,|$)""")

/** RenderBufferHandle binds consecutive color attachments starting at zero, in location order. */
private fun readTargets(fragment: FileHandle): Array<RenderTargetData> {
	val source = comments.replace(fragment.reader().use { it.readText() }, " ")
	val byLocation = mutableMapOf<Int, RenderTargetData>()
	var match = output.find(source)
	while (match != null) {
		val (layout, type, name) = match.destructured
		val location = requireNotNull(locationQualifier.find(layout)?.groupValues?.get(1)?.toIntOrNull()) {
			"Expected a numeric fragment output location for $name in $fragment"
		}
		require(byLocation.put(location, RenderTargetData(type, name)) == null) {
			"Duplicate fragment output location $location in $fragment"
		}
		match = match.next()
	}
	val targets = Array<RenderTargetData>(maxOf(1, byLocation.size))
	for (location in 0 until byLocation.size) {
		targets.add(requireNotNull(byLocation[location]) { "Missing fragment output location $location in $fragment" })
	}
	if (targets.isEmpty) targets.add(RenderTargetData("vec4", "gl_FragColor"))
	return targets
}
