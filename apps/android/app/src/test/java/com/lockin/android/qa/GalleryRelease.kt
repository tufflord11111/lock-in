package com.lockin.android.qa

import java.io.File

/**
 * The release gallery (docs/screens/build_gallery.py --release): a file `build/gallery-release` next to
 * `build/gallery-screens` asks the gallery tests for only what a release build can show. That means release's flags:
 * 0.6 on, billing off, device status off (no laptop rows), no developer rows.
 */
object GalleryRelease {
    val on: Boolean get() = File("build/gallery-release").isFile

    /** GalleryScreensTest shots a release build still reaches (the rest are pre-0.6 or billing-only). */
    val GALLERY = setOf(
        "break-fuse", "break-fuse-shared", "block", "block-fuse", "block-limit", "block-pause", "goal",
        "progress", "progress-empty", "plan", "plan-empty", "blocklist", "limit-edit", "limit-edit-group", "group-members",
        "add-limit-app", "schedule-new", "schedule-edit", "recap", "recap-empty",
        "sign-in", "create-account", "create-account-error", "check-email", "forgot-password", "change-username",
        "delete-account", "delete-password", "delete-google", "delete-google-error",
        "settings", "settings-signed-in", "licences",
    )

    /** Built06ScreensTest shots release leaves out: the paywall (billing off) and what needs device status. */
    val NOT_BUILT = setOf("b6-progress-honest", "b6-connect-online", "b6-finish-devices")

    /** Release's flags for one capture. */
    fun apply() {
        if (!on) return
        com.lockin.android.billing.Billing.resetForTest(enabled = false)
    }
}
