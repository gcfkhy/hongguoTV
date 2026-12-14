// SPDX-License-Identifier: GPL-3.0-only
package com.kadaliao.kaixinguo.model

import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

class PlaybackSpeedTest {
    @Test fun presetsAndDecimalInputShareBounds() {
        assertEquals(listOf(3f, 2.5f, 2f, 1.75f, 1.6f, 1.5f, 1.4f, 1.3f, 1.25f, 1.2f, 1.1f, 1f, 0.75f, 0.5f), Player.speeds)
        for (preset in Player.speeds) assertEquals(preset, Player.customSpeed(preset.toString()))
        assertEquals(0.25f, Player.customSpeed(".25"))
        assertEquals(1.37f, Player.customSpeed(" 1,37 "))
        assertEquals(1.55f, Player.customSpeed("1。55"))
        assertEquals(4f, Player.customSpeed("4.00"))
        for (input in listOf("0", "0.24", "4.01", "1.234", "", "1.", "1..5", "2e0", "NaN", "-1", "Infinity")) {
            assertNull(input, Player.customSpeed(input))
        }
    }

    @Test fun customRateIsRestoredIndependentlyOfDanmaku() = runTest {
        val dir = tempDir()
        val m = testModel(backgroundScope, dir = dir)
        m.player.chooseSpeed(1.37f)
        m.player.danmakuSpeed = 0.75f
        m.saveSession(m.session())
        m.flush()
        val video = FakeVideo()
        val player = testModel(backgroundScope, video = video, dir = dir).player
        assertEquals(1.37f, player.speed)
        assertEquals(1.37f, video.speed)
        assertEquals(0.75f, player.danmakuSpeed)
        for (v in listOf(0f, Float.NaN, Float.POSITIVE_INFINITY, 4.1f)) player.chooseSpeed(v)
        assertEquals(1.37f, video.speed)
    }

    @Test fun longPressAndLockedBoostReturnToCustomSpeed() = runTest {
        val video = FakeVideo()
        val p = testModel(backgroundScope, video = video).player
        for (rate in listOf(0.25f, 1.37f, 1.9f, 2.5f, 3.77f)) {
            p.chooseSpeed(rate)
            val faster = if (rate > 2f) 4f else 2f
            p.beginHold()
            assertEquals(faster, video.speed)
            p.endHold(false)
            assertEquals(rate, video.speed)
            p.beginHold()
            p.endHold(true)
            assertEquals(faster, p.speed)
            assertEquals(DoubleSpeed.LOCKED, p.doubleSpeed)
            p.beginHold()
            p.endHold(true)
            assertEquals(DoubleSpeed.OFF, p.doubleSpeed)
            assertEquals(rate, p.speed)
            assertEquals(rate, video.speed)
        }
    }
}
