package org.openpole.polefaster.core.align

import org.openpole.polefaster.core.image.Detection

/** Why a frame could not be solved, in terms a person can act on. */
enum class Problem(val message: String) {
    DARK("No light. Is the lens cap on?"),
    TOO_BRIGHT("The sky is too bright to see stars."),
    FEW_STARS("Too few stars. Clouds?"),
    SOFT_STARS("Stars look blurred. Check for dew or focus."),
    NOT_RECOGNIZED("Point the mount closer to the pole."),
    MOVING("Hold still."),
}

object Diagnosis {
    fun of(det: Detection, solveTried: Boolean): Problem? = when {
        det.background < 8 && det.stars.size < 3 -> Problem.DARK
        det.background > 170 || det.saturatedFraction > 0.2 -> Problem.TOO_BRIGHT
        det.stars.size < 8 -> Problem.FEW_STARS
        !det.typicalRadius.isNaN() && det.typicalRadius > 4.5 -> Problem.SOFT_STARS
        solveTried -> Problem.NOT_RECOGNIZED
        else -> null
    }
}
