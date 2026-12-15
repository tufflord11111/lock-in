package com.lockin.android.domain

/**
 * The reflection's answer: up to [MAX_PICKS] picks in the order they were tapped, and the words typed for "something
 * else". Kept on the phone only. The first pick is the one the app repeats back ("for: study").
 */
data class WhyAnswer(
    val picks: List<Why> = emptyList(),
    val custom: String? = null,
    /** Onboarding V2's goal. It replaced the picks, which only people from before it still have. */
    val goal: Goal? = null,
) {

    /** What each pick reads as. "something else" reads as its own words, and is left out when there are none. */
    val words: List<String>
        get() = picks.mapNotNull { if (it == Why.Other) custom?.trim()?.takeIf { s -> s.isNotEmpty() } else it.label }

    /** The first pick's words, or null: then nothing says "for: …". */
    val first: String? get() = goal?.phrase ?: words.firstOrNull()

    /**
     * 0.6: the first pick as the screens say it back: "training", or the typed words in quotes ("“my novel”").
     * Null with no pick (or "something else" with nothing typed).
     */
    val first06: String?
        get() = goal?.phrase ?: picks.firstNotNullOfOrNull {
            if (it == Why.Other) custom?.trim()?.takeIf { s -> s.isNotEmpty() }?.let { s -> "“$s”" } else it.phrase06
        }

    companion object {
        const val MAX_PICKS = 3
        const val MAX_CUSTOM = 24

        fun encode(picks: List<Why>): String = picks.joinToString(",") { it.name }

        /** Unknown names are dropped, repeats too, and never more than [MAX_PICKS]. */
        fun decodePicks(text: String?): List<Why> =
            text.orEmpty().split(',').mapNotNull { n -> Why.entries.firstOrNull { it.name == n.trim() } }.distinct().take(MAX_PICKS)

        /**
         * The stored answer. [picks] is the 0.6 list; an install from before 0.6 has only [legacy], its one pick.
         * Neither: no picks, so no "for:" line anywhere.
         */
        fun read(picks: String?, legacy: String?, custom: String?): WhyAnswer =
            WhyAnswer(decodePicks(picks ?: legacy), cleanCustom(custom).trim().takeIf { it.isNotEmpty() })

        /** Tapping a chip: off if it was on, on if there's room (3 at most), else nothing changes. */
        fun toggle(picks: List<Why>, why: Why): List<Why> = when {
            why in picks -> picks - why
            picks.size >= MAX_PICKS -> picks
            else -> picks + why
        }

        /** "something else" as typed: one line, at most [MAX_CUSTOM] characters. */
        fun cleanCustom(text: String?): String = text.orEmpty().replace(Regex("[\\r\\n\\t]+"), " ").take(MAX_CUSTOM)
    }
}

/** Where the app says the why back. */
object WhyCopy {
    const val CUSTOM_LABEL = "Something else, in a few words"


    /** The block screen's line, only the first time it comes up in a session ([showsSoFar] is 0). */
    fun blockLine(answer: WhyAnswer, showsSoFar: Int): String? =
        if (showsSoFar == 0) answer.goal?.blockLine ?: answer.first?.let { "${it.replaceFirstChar { c -> c.uppercaseChar() }}'s waiting." } else null

}
