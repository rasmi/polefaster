package org.openpole.polefaster.core.align

import org.openpole.polefaster.core.image.Detection

/** Why a frame could not be solved, in terms a person can act on. */
enum class Problem(val title: String, val advice: String) {
    DARK("The image is completely dark", "Take the lens cap off, or check that the camera is pointing at the sky."),
    TOO_BRIGHT("The sky is too bright", "Twilight, moonlight or a nearby light is washing out the stars. Shade the camera or wait for darker sky."),
    FEW_STARS("Only a few stars are visible", "Clouds or haze may be in the way. PoleFaster keeps trying as the sky clears."),
    SOFT_STARS("Stars look blurred", "Check the lens for dew, and that the PoleMaster is focused."),
    NOT_RECOGNIZED("Can't recognise this part of the sky", "Point the mount roughly at the pole (within about 10°) and hold still."),
    MOVING("The view is moving", "Hold the mount still for a moment."),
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
