package de.fatox.meta.ui.components

import de.fatox.meta.test.MetaHeadlessUi
import de.fatox.meta.test.toastStage
import de.fatox.meta.ui.MetaMotion
import de.fatox.meta.ui.MetaSkin
import de.fatox.meta.ui.layout.MetaLayout
import de.fatox.meta.ui.metaFlexRow
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class MetaSegmentedMeterTest {
	private val previousMotion = MetaMotion.enabled

	@BeforeEach fun setUp() {
		MetaHeadlessUi.install()
		MetaMotion.enabled = true
	}

	@AfterEach fun tearDown() {
		MetaMotion.enabled = previousMotion
		MetaHeadlessUi.dispose()
	}

	@Test fun `loss lingers then settles even during a continuous drain`() {
		val meter = MetaSegmentedMeter()
		meter.snapTo(1f)
		meter.fraction = 0.6f
		meter.act(MetaMotion.QUICK)
		assertEquals(1f, meter.trail)
		meter.fraction = 0.4f
		meter.act(MetaMotion.POP / 2f)
		assertTrue(meter.trail in 0.41f..0.99f)
		meter.act(1f)
		assertEquals(0.4f, meter.trail)
		meter.fraction = 1.5f
		assertEquals(1f, meter.trail)
		meter.fraction = Float.NaN
		assertEquals(1f, meter.fraction)
		meter.fraction = -1f
		MetaMotion.enabled = false
		meter.act(0f)
		assertEquals(0f, meter.trail)
		meter.snapTo(0.8f)
		meter.fraction = 0.1f
		assertEquals(0.1f, meter.trail)
		assertFailsWith<IllegalArgumentException> { MetaSegmentedMeter(0) }
	}

	@Test fun `meter fits narrow rows and survives atlas replacement`() {
		val stage = toastStage()
		val meter = MetaSegmentedMeter()
		val row = metaFlexRow { addItem(meter, grow = 1f, minWidth = 0f) }
		stage.addActor(row)
		meter.fraction = 0.35f
		for (width in listOf(12f, 320f, 1280f, 1920f, 2560f, 3840f)) {
			row.setSize(width, 24f)
			row.validate()
			// The 12-unit case deliberately uses the continuous bar below preferred width.
			MetaLayout.assertValid(row, checkClipping = width >= meter.prefWidth)
			assertEquals(width, meter.width)
			stage.draw()
		}
		MetaSkin.rebuildAtlas()
		stage.draw()
	}
}
