package io.github.derusto.gocasa.display.setup

import io.github.derusto.gocasa.display.R

/** Wake sensitivity in plain words. A lower score wakes on less movement, so the words run from sensitive to low. */
internal fun sensitivityWords(score: Int): Int = when {
    score < 6 -> R.string.settings_sensitivity_very_high
    score < 20 -> R.string.settings_sensitivity_high
    score < 60 -> R.string.settings_sensitivity_medium
    score < 130 -> R.string.settings_sensitivity_low
    else -> R.string.settings_sensitivity_very_low
}

/** What the camera sees now against the wake level, or null before there is a score. Same test as the detector's. */
internal fun motionNow(score: Double?, threshold: Double): Int? = when {
    score == null -> null
    score >= threshold -> R.string.settings_motion_enough
    score < 1 -> R.string.settings_motion_none
    else -> R.string.settings_motion_below
}
