package com.lockin.android.domain

/** schedules/{id} (SYNC_SPEC 4): the phone's schedules as the account's other devices read them. */
object ScheduleSync {
    /** "{last 8 of the device id}-{id}": two phones' built-in schedules have the same id here. */
    fun key(deviceId: String, id: String): String = "${deviceId.takeLast(8)}-$id".filter { it !in ".#$[]/" }.take(64)

    /** [s] without updatedAt, which is the server's to say. */
    fun row(deviceId: String, s: Schedule): Map<String, Any> = mapOf(
        "days" to s.days.filter { it in 1..7 }.sorted().joinToString(""),
        "startMin" to s.startMin.toLong(), "endMin" to s.endMin.toLong(), "enabled" to s.enabled, "deviceId" to deviceId,
    )

    /**
     * What to write so the server holds exactly this phone's [schedules]: changed rows with [stamp], gone ones null.
     * Another phone's rows are left alone. Empty: nothing to do.
     */
    fun changes(deviceId: String, schedules: List<Schedule>, server: Any?, stamp: Any): Map<String, Any?> {
        val want = schedules.filter { s -> s.days.any { it in 1..7 } }.associate { key(deviceId, it.id) to row(deviceId, it) }
        val have = (server as? Map<*, *>).orEmpty().entries.mapNotNull { (k, v) ->
            val m = v as? Map<*, *> ?: return@mapNotNull null
            if (k is String && m["deviceId"] == deviceId) k to m.filterKeys { it != "updatedAt" } else null
        }.toMap()
        return want.filter { (k, v) -> have[k] != v }.mapValues { (_, v) -> v + ("updatedAt" to stamp) } + (have.keys - want.keys).associateWith { null }
    }
}

/** The settings the account shares (SYNC_SPEC 7): the weekly goal, a lower one waiting for Monday, and whether L.White shows. */
data class SharedSettings(val goal: Int?, val parrot: Boolean, val next: GoalChange.Next? = null) {
    /** What to do: [write] these config paths, then keep [settled] as the phone's values and the last agreed ones. */
    data class Step(val write: Map<String, Any?>, val settled: SharedSettings)

    fun encode(uid: String) = "$uid|${goal ?: ""}|$parrot|${GoalChange.encode(next) ?: ""}"

    companion object {
        const val GOAL = "weeklyGoal"
        const val NEXT = "weeklyGoalNext"
        const val PARROT = "companion/enabled"
        const val PARROT_V = "companion/v"

        /** The last values both sides agreed on, if they were [uid]'s. */
        fun decode(text: String?, uid: String): SharedSettings? =
            text?.split('|', limit = 4)?.takeIf { it.size >= 3 && it[0] == uid }
                ?.let { SharedSettings(it[1].toIntOrNull(), it[2] != "false", GoalChange.decode(it.getOrNull(3))) }

        /**
         * Changed here since [base]: written. Changed there: taken. Both: this phone's. With no [base] (a first time on
         * this account) the account's value wins, and where it has none this phone's is written. [config] is the node. The goal and the change waiting for it go as one, each side as it
         * counts on [today] (GoalChange.due); a goal set by an app that knows nothing of the change (desktop 1.3.x)
         * replaces the change too.
         */
        fun step(base: SharedSettings?, here: SharedSettings, config: Map<*, *>, today: java.time.LocalDate = java.time.LocalDate.now()): Step {
            val goal = (config[GOAL] as? Number)?.toInt()?.takeIf { WeeklyGoal.forSessions(it) != null }
            val nextThere = GoalChange.fromConfig(config[NEXT])
            val shown = (config["companion"] as? Map<*, *>)?.get("enabled") as? Boolean
            val there = GoalChange.due(GoalChange.Goal(goal, nextThere), today)
            val mine = GoalChange.due(GoalChange.Goal(here.goal, here.next), today)
            val was = base?.let { GoalChange.due(GoalChange.Goal(it.goal, it.next), today) }
            val agreed = when {
                was == null -> if (goal != null || nextThere != null) there else mine
                mine != was -> mine
                there.sessions != was.sessions && there.next == was.next -> GoalChange.Goal(there.sessions, null)
                else -> there
            }
            val settled = SharedSettings(
                goal = agreed.sessions,
                // Missing means on.
                parrot = if (base == null) shown ?: here.parrot else if (here.parrot != base.parrot) here.parrot else shown ?: true,
                next = agreed.next,
            )
            val write = buildMap<String, Any?> {
                if (settled.goal != goal) put(GOAL, settled.goal)
                if (settled.next != nextThere) put(NEXT, GoalChange.toConfig(settled.next))
                if (settled.parrot != (shown ?: true)) {
                    put(PARROT, settled.parrot)
                    put(PARROT_V, 1L)
                }
            }
            return Step(write, settled)
        }
    }
}
