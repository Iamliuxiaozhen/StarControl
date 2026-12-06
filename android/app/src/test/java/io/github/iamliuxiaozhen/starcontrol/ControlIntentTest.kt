package io.github.iamliuxiaozhen.starcontrol

import io.github.iamliuxiaozhen.starcontrol.protocol.ControlMode
import io.github.iamliuxiaozhen.starcontrol.protocol.ControlState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ControlIntentTest {

    private fun state(mode: ControlMode, wanted: Int = 3, locked: Int = 2, max: Int = 4) =
        ControlState(
            wantedLevel = wanted,
            mode = mode,
            lockedLevel = locked,
            maxLevel = max,
            gameRunning = true,
            playerAlive = true,
            timestampSeconds = 0,
        )

    @Test
    fun levelTapInNormalModeJustSetsTheLevel() {
        val intent = ControlIntent.forLevelTap(state(ControlMode.NORMAL), 4)
        assertEquals(listOf(ControlIntent.Step.SetLevel(4)), intent.steps)
    }

    @Test
    fun levelTapClampsOutOfRangeValues() {
        assertEquals(
            listOf(ControlIntent.Step.SetLevel(5)),
            ControlIntent.forLevelTap(state(ControlMode.NORMAL), 99).steps,
        )
        assertEquals(
            listOf(ControlIntent.Step.SetLevel(0)),
            ControlIntent.forLevelTap(state(ControlMode.NORMAL), -3).steps,
        )
    }

    @Test
    fun levelTapWhileNeverWantedTurnsTheModeOffFirst() {
        val intent = ControlIntent.forLevelTap(state(ControlMode.NEVER), 2)
        assertEquals(
            listOf(
                ControlIntent.Step.SetMode(ControlMode.NORMAL),
                ControlIntent.Step.SetLevel(2),
            ),
            intent.steps,
        )
    }

    @Test
    fun levelTapInLockedModeRetargetsTheLock() {
        val intent = ControlIntent.forLevelTap(state(ControlMode.LOCKED), 5)
        assertEquals(listOf(ControlIntent.Step.SetLevel(5)), intent.steps)
    }

    @Test
    fun levelTapInMaxModeChangesTheCap() {
        val intent = ControlIntent.forLevelTap(state(ControlMode.MAX), 1)
        assertEquals(listOf(ControlIntent.Step.SetMode(ControlMode.MAX, 1)), intent.steps)
    }

    @Test
    fun levelTapWithoutStateStillSendsASetLevel() {
        assertEquals(
            listOf(ControlIntent.Step.SetLevel(3)),
            ControlIntent.forLevelTap(null, 3).steps,
        )
    }

    @Test
    fun enablingLockedUsesTheLiveLevel() {
        val intent = ControlIntent.forModeSwitch(ControlMode.LOCKED, true, state(ControlMode.NORMAL, wanted = 4), 1)
        assertEquals(listOf(ControlIntent.Step.SetMode(ControlMode.LOCKED, 4)), intent.steps)
    }

    @Test
    fun enablingMaxUsesTheRememberedCap() {
        val intent = ControlIntent.forModeSwitch(ControlMode.MAX, true, state(ControlMode.NORMAL, max = 2), 1)
        assertEquals(listOf(ControlIntent.Step.SetMode(ControlMode.MAX, 2)), intent.steps)
    }

    @Test
    fun enablingNeverNeedsNoLevel() {
        val intent = ControlIntent.forModeSwitch(ControlMode.NEVER, true, state(ControlMode.NORMAL), 3)
        assertEquals(listOf(ControlIntent.Step.SetMode(ControlMode.NEVER, null)), intent.steps)
    }

    @Test
    fun disablingTheActiveModeReturnsToNormal() {
        val intent = ControlIntent.forModeSwitch(ControlMode.LOCKED, false, state(ControlMode.LOCKED), 0)
        assertEquals(listOf(ControlIntent.Step.SetMode(ControlMode.NORMAL)), intent.steps)
    }

    @Test
    fun disablingAnInactiveModeDoesNothing() {
        val intent = ControlIntent.forModeSwitch(ControlMode.LOCKED, false, state(ControlMode.MAX), 0)
        assertTrue(intent.steps.isEmpty())
    }

    @Test
    fun enablingWithoutStateFallsBackToTheDraftLevel() {
        val intent = ControlIntent.forModeSwitch(ControlMode.LOCKED, true, null, 2)
        assertEquals(listOf(ControlIntent.Step.SetMode(ControlMode.LOCKED, 2)), intent.steps)
    }
}
