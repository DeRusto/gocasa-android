package io.github.derusto.gocasa.display.setup

import io.github.derusto.gocasa.display.R
import org.junit.Test
import org.junit.Assert.assertEquals

class WakeSensitivityWordsTest {
    @Test
    fun theDefaultSensitivityReadsAsSensitive() {
        assertEquals(R.string.settings_sensitivity_high, sensitivityWords(12))
    }

    @Test
    fun lowerScoresWakeOnLessMotionSoTheWordsGoFromVerySensitiveToVeryLow() {
        val words = (0..255).map(::sensitivityWords).distinct()
        assertEquals(
            listOf(
                R.string.settings_sensitivity_very_high, R.string.settings_sensitivity_high,
                R.string.settings_sensitivity_medium, R.string.settings_sensitivity_low,
                R.string.settings_sensitivity_very_low,
            ),
            words,
        )
    }

    @Test
    fun noScoreYetSaysNothingAboutMovement() {
        assertEquals(null, motionNow(score = null, threshold = 12))
    }

    @Test
    fun aScoreBelowOneIsNoMovement() {
        assertEquals(R.string.settings_motion_none, motionNow(score = 0, threshold = 12))
    }

    @Test
    fun aScoreBelowTheThresholdIsNotEnoughToWake() {
        assertEquals(R.string.settings_motion_below, motionNow(score = 11, threshold = 12))
    }

    @Test
    fun aScoreAtTheThresholdIsEnoughToWake() {
        assertEquals(R.string.settings_motion_enough, motionNow(score = 12, threshold = 12))
    }
}
