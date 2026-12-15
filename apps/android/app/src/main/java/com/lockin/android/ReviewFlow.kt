package com.lockin.android

import com.google.android.play.core.review.ReviewInfo
import com.google.android.play.core.review.ReviewManager
import com.google.android.play.core.ktx.requestReview
import kotlinx.coroutines.CancellationException

/**
 * Google Play's in-app review card. No question before it, no button for it, nothing visible if it fails: Play
 * alone decides whether the card shows (its quota can hide it). Called only when [com.lockin.android.domain.ReviewRules]
 * says so.
 */
object ReviewFlow {

    /**
     * Asks Play for a review flow and hands it to [launch]. False, quietly, on any failure. [onAsk] runs first,
     * every time, so the 7-day rule holds whether Play answers or not.
     */
    suspend fun run(manager: ReviewManager, onAsk: suspend () -> Unit = {}, launch: suspend (ReviewInfo) -> Unit): Boolean = try {
        onAsk()
        val info = manager.requestReview()
        launch(info)
        true
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        false
    }
}
