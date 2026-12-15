package com.lockin.android.domain

/**
 * Focus A's start card: 15 quick, 25, 50 flow, custom. One stored number (AppKeys.LAST_LENGTH_MIN): a preset's
 * minutes select its chip, anything else is the custom chip with that number. DEV (2 min) exists in debug builds only.
 */
object FocusLengths {
    const val DEFAULT_MIN = 25
    const val CUSTOM_MIN = 5
    const val CUSTOM_MAX = 180
    const val CUSTOM_STEP = 5

    /** The preset chips, in order; DEV only when [debug]. */
    fun presets(debug: Boolean): List<SessionLength> = SessionLength.choices(debug)

    /** The minutes to start with: the stored choice if it's still offered, else 25. */
    fun minutes(stored: Int?, debug: Boolean): Int = when {
        stored == null -> DEFAULT_MIN
        presets(debug).any { it.minutes == stored } -> stored
        stored in CUSTOM_MIN..CUSTOM_MAX -> stored
        else -> DEFAULT_MIN
    }

    /** True when [minutes] isn't one of the preset chips: the custom chip shows it. */
    fun isCustom(minutes: Int, debug: Boolean): Boolean = presets(debug).none { it.minutes == minutes }

    /** The custom stepper: 5-minute steps, 5 to 180. */
    fun step(current: Int, delta: Int): Int {
        val snapped = (current / CUSTOM_STEP) * CUSTOM_STEP
        return (snapped + delta * CUSTOM_STEP).coerceIn(CUSTOM_MIN, CUSTOM_MAX)
    }

    /** Where the custom stepper opens: the current custom number, else 40. */
    fun customStart(current: Int, debug: Boolean): Int =
        if (isCustom(current, debug)) current.coerceIn(CUSTOM_MIN, CUSTOM_MAX) else 40
}

