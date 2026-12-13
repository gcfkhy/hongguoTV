package com.kadaliao.kaixinguo.ui

import org.junit.Assert.*
import org.junit.Test

class VideoSwipesTest {
    @Test fun portraitPhonesUseTheWholeVideo() {
        for (dp in listOf(0, 320, 360, 411, 480, 599)) {
            val gestures = VideoSwipes(dp)
            assertFalse(gestures.sideControls)
            for (x in 0..1080) assertEquals(SwipeAction.VIDEO, gestures.action(x.toFloat(), 1080))
        }
    }

    @Test fun rotatingAPhoneNeverActivatesTheTabletZones() {
        val gestures = VideoSwipes(411)
        for (width in listOf(720, 1520, 2400)) {
            for (x in 0..width) assertEquals(SwipeAction.VIDEO, gestures.action(x.toFloat(), width))
        }
    }

    @Test fun tabletControlsFollowTheVideoWidthIncludingFullScreen() {
        for (dp in listOf(600, 720, 900)) {
            val gestures = VideoSwipes(dp)
            assertTrue(gestures.sideControls)
            for (width in listOf(900, 1500)) {
                assertEquals(SwipeAction.BRIGHTNESS, gestures.action(1f, width))
                assertEquals(SwipeAction.VIDEO, gestures.action(width / 3f, width))
                assertEquals(SwipeAction.VIDEO, gestures.action(width / 2f, width))
                assertEquals(SwipeAction.VIDEO, gestures.action(width * 2 / 3f, width))
                assertEquals(SwipeAction.VOLUME, gestures.action(width - 1f, width))
            }
        }
    }
}
