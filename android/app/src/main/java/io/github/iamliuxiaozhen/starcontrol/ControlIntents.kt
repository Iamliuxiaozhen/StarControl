package io.github.iamliuxiaozhen.starcontrol

import io.github.iamliuxiaozhen.starcontrol.protocol.ControlMode
import io.github.iamliuxiaozhen.starcontrol.protocol.ControlState

/**
 * A user action translated into the sequence of requests the PC should receive.
 *
 * Keeping this pure (no Android, no coroutines) means the mode/level interaction rules are
 * unit-testable: the activity only has to run [steps] in order.
 */
data class ControlIntent(val steps: List<Step>) {

    sealed interface Step {
        data class SetLevel(val level: Int) : Step
        data class SetMode(val mode: ControlMode, val level: Int? = null) : Step
    }

    companion object {
        /**
         * Tapping a star button means different things per mode:
         *  * normal/never — move the wanted level itself (never has to be switched off first),
         *  * locked       — retarget the level the mode pins to,
         *  * max          — change the cap, which is the only level that mode cares about.
         */
        fun forLevelTap(state: ControlState?, level: Int): ControlIntent {
            val clamped = level.coerceIn(0, ControlState.MAX_WANTED_LEVEL)
            return when (state?.mode) {
                ControlMode.NEVER -> ControlIntent(
                    listOf(Step.SetMode(ControlMode.NORMAL), Step.SetLevel(clamped)),
                )
                ControlMode.MAX -> ControlIntent(listOf(Step.SetMode(ControlMode.MAX, clamped)))
                else -> ControlIntent(listOf(Step.SetLevel(clamped)))
            }
        }

        /** Turning a mode switch on, or off (which returns to normal mode). */
        fun forModeSwitch(mode: ControlMode, enabled: Boolean, state: ControlState?, fallbackLevel: Int): ControlIntent {
            if (!enabled) {
                // Only step back to normal when this very mode is the active one; otherwise the
                // switch was merely re-rendered and nothing should change.
                return if (state?.mode == mode) {
                    ControlIntent(listOf(Step.SetMode(ControlMode.NORMAL)))
                } else {
                    ControlIntent(emptyList())
                }
            }

            val level = when (mode) {
                ControlMode.LOCKED -> state?.wantedLevel ?: fallbackLevel
                ControlMode.MAX -> state?.maxLevel ?: fallbackLevel
                else -> null
            }
            return ControlIntent(listOf(Step.SetMode(mode, level)))
        }
    }
}
