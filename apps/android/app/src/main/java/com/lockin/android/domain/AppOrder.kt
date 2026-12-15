package com.lockin.android.domain

/** An app the picker can show: what the launcher calls it and its package. */
data class PickableApp(val packageName: String, val label: String)

object AppOrder {
    /**
     * Common picks, in this order, shown first when installed. Each entry is a package or, ending in '.', a
     * package prefix (Shopee ships one package per country).
     */
    val COMMON = listOf(
        "com.zhiliaoapp.musically", // TikTok
        "com.ss.android.ugc.trill", // TikTok (some regions)
        "com.google.android.youtube",
        "com.instagram.android",
        "com.facebook.katana",
        "com.android.chrome",
        "com.zing.zalo",
        "com.shopee.",
    )

    private fun commonRank(packageName: String): Int {
        val i = COMMON.indexOfFirst { if (it.endsWith('.')) packageName.startsWith(it) else packageName == it }
        return if (i < 0) Int.MAX_VALUE else i
    }

    /** Common picks first in [COMMON] order, then the rest by name, ignoring case. */
    fun sort(apps: List<PickableApp>): List<PickableApp> =
        apps.sortedWith(compareBy<PickableApp>({ commonRank(it.packageName) }, { it.label.lowercase() }))

    /** Matches the name anywhere, ignoring case. A blank query keeps everything. */
    fun filter(apps: List<PickableApp>, query: String): List<PickableApp> {
        val q = query.trim().lowercase()
        if (q.isEmpty()) return apps
        return apps.filter { q in it.label.lowercase() }
    }

    fun isCommon(packageName: String): Boolean = commonRank(packageName) != Int.MAX_VALUE
}
