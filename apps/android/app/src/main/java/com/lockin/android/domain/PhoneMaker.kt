package com.lockin.android.domain

/** Phones whose own battery manager stops apps that stock Android would leave alone. Others skip screen 7. */
enum class PhoneMaker(val title: String, val steps: List<String>) {
    // Copy exactly as in the brief.
    Xiaomi(
        "Keep your phone from stopping Lock-In",
        listOf(
            "Autostart on",
            "Battery saver \"No restrictions\"",
            "Lock Lock-In in Recents",
        ),
    ),
    Samsung(
        "Keep your phone from stopping Lock-In",
        listOf("Settings → Battery → Background usage limits → Never sleeping apps → add Lock-In"),
    ),
    // EMUI / MagicOS "App launch": automatic management closes background apps it judges idle.
    Huawei(
        "Keep your phone from stopping Lock-In",
        listOf("Tap App launch, find Lock-In, set it to 'Manage manually' and turn on all three switches, so Huawei doesn't close it mid-session."),
    ),
    // 0.6 (via detect06). Written from ColorOS / Funtouch OS settings as documented, not yet
    // checked on a device: the button opens Lock-In's own settings page on these phones.
    Oppo(
        "Keep your phone from stopping Lock-In",
        listOf("Settings → Battery → find Lock-In → turn on Allow background activity"),
    ),
    Vivo(
        "Keep your phone from stopping Lock-In",
        listOf("Settings → Battery → Background power consumption management → Lock-In → Allow"),
    ),
    ;

    companion object {
        /** The brands whose "keep Lock-In running" page opens by itself after the first session ([pageDue]). Samsung's doesn't. */
        val OWN_PAGE = setOf(Huawei, Xiaomi, Oppo, Vivo)

        /**
         * Open the page now? Once, after the first session's finish screen; again only when the last session ended
         * because the phone closed Lock-In, since the page was last shown ([shownAt], wall ms).
         */
        fun pageDue(maker: PhoneMaker?, log: List<SessionEntry>, shownAt: Long?): Boolean {
            if (maker !in OWN_PAGE) return false
            val last = log.maxByOrNull { it.endedAt } ?: return false
            return (shownAt == null && log.size == 1) || (last.phoneClosedIt && last.endedAt > (shownAt ?: 0))
        }

        /**
         * 0.6: the five families known to stop background apps. Realme and OnePlus phones run Oppo's ColorOS (or a
         * build of it); iQOO is Vivo's. Pixel and any other brand: null, and the screen is skipped.
         */
        fun detect06(manufacturer: String?, brand: String?): PhoneMaker? {
            detect(manufacturer, brand)?.let { return it }
            val names = listOfNotNull(manufacturer, brand).map { it.trim().lowercase() }
            return when {
                names.any { it == "oppo" || it == "realme" || it == "oneplus" } -> Oppo
                names.any { it == "vivo" || it == "iqoo" } -> Vivo
                else -> null
            }
        }

        /** The brand as people write it ("Oppo", not "OPPO"): Build.BRAND first (Honor, Redmi, POCO sell under their own). */
        private val BRAND_NAMES = mapOf(
            "huawei" to "Huawei", "honor" to "Honor", "xiaomi" to "Xiaomi", "redmi" to "Redmi", "poco" to "Poco",
            "oppo" to "Oppo", "realme" to "Realme", "oneplus" to "OnePlus", "vivo" to "Vivo", "iqoo" to "iQOO",
            "samsung" to "Samsung",
        )

        /** The phone's brand in proper case, if it's one of [detect06]'s; else the family's own name. */
        fun brandName(maker: PhoneMaker, manufacturer: String?, brand: String?): String =
            listOfNotNull(brand, manufacturer).firstNotNullOfOrNull { BRAND_NAMES[it.trim().lowercase()] }
                ?.takeIf { detect06(it, it) == maker }
                ?: BRAND_NAMES.getValue(maker.name.lowercase())

        /** 0.6's numbered steps for this family (PhoneMakerCopy06). */
        fun steps06(maker: PhoneMaker): List<String> = when (maker) {
            Huawei -> PhoneMakerCopy06.HUAWEI
            Xiaomi -> PhoneMakerCopy06.XIAOMI
            Oppo -> PhoneMakerCopy06.OPPO
            Vivo -> PhoneMakerCopy06.VIVO
            Samsung -> PhoneMakerCopy06.SAMSUNG
        }

        /** From Build.MANUFACTURER and Build.BRAND. Redmi and POCO are Xiaomi phones under their own brand. */
        fun detect(manufacturer: String?, brand: String?): PhoneMaker? {
            val names = listOfNotNull(manufacturer, brand).map { it.trim().lowercase() }
            return when {
                names.any { it == "xiaomi" || it == "redmi" || it == "poco" } -> Xiaomi
                names.any { it == "samsung" } -> Samsung
                names.any { it == "huawei" || it == "honor" } -> Huawei
                else -> null
            }
        }
    }
}
