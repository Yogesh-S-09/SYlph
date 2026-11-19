package com.msy.sylph.feature.reader

import org.junit.Assert.assertEquals
import org.junit.Test

class TapZonesTest {

    @Test
    fun lShapedMatchesMihon() {
        val z = TapZones.L_SHAPED
        assertEquals(TapAction.PREVIOUS, z.actionAt(0.5f, 0.1f, TapInvert.NONE)) // top band
        assertEquals(TapAction.PREVIOUS, z.actionAt(0.1f, 0.5f, TapInvert.NONE)) // left middle
        assertEquals(TapAction.MENU, z.actionAt(0.5f, 0.5f, TapInvert.NONE)) // centre
        assertEquals(TapAction.NEXT, z.actionAt(0.9f, 0.5f, TapInvert.NONE)) // right middle
        assertEquals(TapAction.NEXT, z.actionAt(0.5f, 0.9f, TapInvert.NONE)) // bottom band
    }

    @Test
    fun invertMirrorsRegions() {
        val z = TapZones.RIGHT_AND_LEFT
        assertEquals(TapAction.PREVIOUS, z.actionAt(0.1f, 0.5f, TapInvert.NONE))
        assertEquals(TapAction.NEXT, z.actionAt(0.1f, 0.5f, TapInvert.HORIZONTAL))
        assertEquals(TapAction.PREVIOUS, z.actionAt(0.9f, 0.5f, TapInvert.BOTH))
        assertEquals(TapAction.PREVIOUS, TapZones.L_SHAPED.actionAt(0.5f, 0.9f, TapInvert.VERTICAL))
    }

    @Test
    fun disabledAlwaysOpensMenu() {
        assertEquals(TapAction.MENU, TapZones.DISABLED.actionAt(0.05f, 0.05f, TapInvert.NONE))
    }
}
