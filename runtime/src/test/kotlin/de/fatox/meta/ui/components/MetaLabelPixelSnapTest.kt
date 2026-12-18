package de.fatox.meta.ui.components

import com.badlogic.gdx.Gdx
import com.badlogic.gdx.Graphics
import com.badlogic.gdx.graphics.Texture
import com.badlogic.gdx.graphics.g2d.GlyphLayout
import com.badlogic.gdx.graphics.g2d.SpriteBatch
import com.badlogic.gdx.utils.Align
import de.fatox.meta.api.graphics.FontProvider
import de.fatox.meta.api.graphics.FontType
import de.fatox.meta.api.graphics.physicalPixelsPerStageUnit
import de.fatox.meta.api.graphics.physicalPixelsPerUnit
import de.fatox.meta.injection.MetaInject
import de.fatox.meta.test.MetaHeadlessUi
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import kotlin.math.round
import kotlin.test.assertEquals
import kotlin.test.assertTrue

internal class MetaLabelPixelSnapTest {
	@BeforeEach fun setUp() = MetaHeadlessUi.install()
	@AfterEach fun tearDown() = MetaHeadlessUi.dispose()

	@Test
	fun `a zoomed out stage uses the same sub-unit density as its font atlas`() {
		val graphics = Gdx.graphics
		try {
			Gdx.graphics = object : Graphics by graphics {
				override fun getBackBufferWidth() = 1280
			}
			assertEquals(0.8f, physicalPixelsPerStageUnit(1600f))
		} finally {
			Gdx.graphics = graphics
		}
	}

	@ParameterizedTest
	@ValueSource(ints = [16, 20, 21, 24])
	fun `label height uses logical font metrics across text sizes`(size: Int) {
		val font = MetaInject.inject<FontProvider>().getFont(size, FontType.REGULAR)
		val label = MetaLabel("Play", size)
		assertEquals(font.capHeight - font.descent, label.prefHeight, 0.001f)
		label.fitTextToWidth(label.prefWidth * 0.8f)
		assertEquals((font.capHeight - font.descent) * 0.8f, label.prefHeight, 0.001f)
	}

	@Test
	fun `wrapped labels remeasure with the active face at fractional scales`() {
		val provider = MetaInject.inject<FontProvider>()
		val text = "Settings and quick match options for the next round"
		val label = MetaLabel(text, 16, type = FontType.BOLD)
		label.setWrap(true)
		label.setSize(155f, 160f)
		for (scale in floatArrayOf(1f, 1.25f, 1.5f, 1f)) {
			MetaHeadlessUi.uiScale.value = scale
			val font = provider.getFont(16, FontType.BOLD)
			val expected = GlyphLayout(font, text, label.color, label.width, Align.left, true)
			assertEquals(expected.height - font.descent, label.prefHeight, 0.001f)
			label.validate()
			assertTrue(label.glyphLayout.runs.size > 1)
			assertEquals(expected.runs.size, label.glyphLayout.runs.size)
			for (line in 0 until expected.runs.size) {
				val run = label.glyphLayout.runs[line]
				assertEquals(expected.runs[line].width, run.width, 0.001f)
				assertTrue(run.x + run.width <= label.width)
			}
		}
	}

	@Test
	fun `large text also aligns its line origin to the physical pixel grid`() {
		val font = MetaInject.inject<FontProvider>().getFont(24, FontType.REGULAR)
		val label = MetaLabel("Continue", 24)
		label.setSize(299.25f, 42f)
		label.validate()
		val expected = GlyphLayout(font, "Continue", label.color, label.width, Align.center, false).runs[0].x
		assertTrue(expected != round(expected))
		assertEquals(round(expected), label.glyphLayout.runs[0].x)
	}

	@ParameterizedTest
	@ValueSource(floats = [0.8f, 1f, 1.25f, 1.5f])
	fun `centered and right aligned lines land on physical pixels without rounding each advance`(scale: Float) {
		MetaHeadlessUi.uiScale.value = scale
		val font = MetaInject.inject<FontProvider>().getFont(12, FontType.BOLD)
		val density = font.physicalPixelsPerUnit()
		assertEquals(scale, density, 0.0001f)
		val label = MetaLabel("Settings\nOK", 12, type = FontType.BOLD)
		label.setBounds(11.25f, 3.6f, 299.25f, 73f)

		// Read the actual quads submitted to SpriteBatch. The first glyph's left edge is the
		// line origin. Its bitmap bearing gives us the baseline below the cap top.
		val batch = object : SpriteBatch() {
			var lines = 0
			override fun draw(texture: Texture, spriteVertices: FloatArray, offset: Int, count: Int) {
				var vertex = offset
				for (i in 0 until label.glyphLayout.runs.size) {
					val run = label.glyphLayout.runs[i]
					val first = run.glyphs[0]
					val x = spriteVertices[vertex]
					val baseline = spriteVertices[vertex + 1] - first.yoffset * font.scaleY - font.ascent - font.capHeight
					assertEquals(round(x * density), x * density, 0.001f, "line $i x")
					assertEquals(round(baseline * density), baseline * density, 0.001f, "line $i baseline")
					val second = run.glyphs[1]
					val advance = (first.xadvance + first.getKerning(second.id.toChar()) + second.xoffset - first.xoffset) * font.scaleX
					assertEquals(advance, spriteVertices[vertex + 20] - x, 0.001f)
					vertex += run.glyphs.size * 20
					lines++
				}
			}
		}
		try {
			label.setAlignment(Align.center)
			label.draw(batch, 1f)
			label.setAlignment(Align.right)
			label.draw(batch, 1f)
			assertEquals(4, batch.lines)
		} finally {
			batch.dispose()
		}
	}
}
