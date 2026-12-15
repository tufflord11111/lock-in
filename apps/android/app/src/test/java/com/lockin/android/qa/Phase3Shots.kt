package com.lockin.android.qa

import androidx.compose.runtime.Composable
import com.lockin.android.cloud.Added
import com.lockin.android.cloud.PackView
import com.lockin.android.domain.Pack
import com.lockin.android.main.AddFriendScreen
import com.lockin.android.main.PackActions
import com.lockin.android.main.PackScreen
import com.lockin.android.main.Tab
import com.lockin.android.main.Tabs
import com.lockin.android.qa.OnboardingV2Shots.Shot

/** Phase 3's screens (the Pack) with made-up people, for the gallery (OnboardingV2GalleryTest, set "phase3"). */
object Phase3Shots {
    private const val NOW = 1_797_220_800_000L
    private val none = PackActions({}, {}, {})
    private val friends = listOf(
        Pack.Friend("ana", "ANA", since = NOW - 18 * 60_000, minutes = 190),
        Pack.Friend("bo", "FOCUS_4821", since = NOW - 64 * 60_000, minutes = 45),
        Pack.Friend("cy", "CYRUS_THE_STUDIOUS_1", minutes = 620),
        Pack.Friend("di", "DI", waiting = true),
    )

    @Composable private fun Pack(v: PackView?, online: Boolean = true) = Tabs(Tab.Pack, onTab = {}) { PackScreen(v, NOW, online, showParrot = true, none) }

    val all = listOf(
        Shot("step", "18b. Focus with friends", "Only after making an account or signing in.") { com.lockin.android.onboarding.PackStepScreen(true, 20, {}, {}, {}) },
        Shot("pack-signed-out", "Pack: signed out", "One button, to the sign-in screen.", back = false) { Pack(null) },
        Shot("pack-empty", "Pack: no friends yet", "Right after signing in.", back = false) { Pack(PackView(loaded = true)) },
        Shot("pack-not-sharing", "Pack: sharing off", "As it starts: no board until you turn it on.", back = false) { Pack(PackView(friends, myMinutes = 120, loaded = true)) },
        Shot("pack-sharing", "Pack: this week", "By locked-in time only, your own row yellow.", back = false) { Pack(PackView(friends, myMinutes = 120, sharing = true, loaded = true)) },
        Shot("pack-request", "Pack: friend requests", "Accept or decline.", back = false) {
            Pack(PackView(friends.take(1), listOf(Pack.Request("ed", "ED"), Pack.Request("flo", "FLO_READS")), myMinutes = 120, loaded = true))
        },
        Shot("pack-offline", "Pack: offline", "Nobody is called locked in.", back = false) { Pack(PackView(friends, myMinutes = 120, sharing = true, loaded = true), online = false) },
        Shot("pack-add", "Pack: add by username", "Add sits right under the field, above the keyboard.") { AddFriendScreen({ Added.Ok(it, false) }) {} },
    )
}
