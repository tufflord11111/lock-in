package com.lockin.android.cloud

/**
 * When to retry a cloud write that failed. A write the server REFUSED (the rules said no: permission denied, a
 * failed validation) will be refused again on the next nudge, so it is tried at most once per process start and
 * otherwise left alone: the record stays on the phone, unmarked, for the next start. A network failure (offline,
 * disconnected, cancelled) is retried as before, on every change and reconnect.
 */
object UploadBackoff {

    enum class Failure { REFUSED, NETWORK }

    private val NETWORK = Regex(
        "disconnect|network|offline|unavailable|timed? ?out|timeout|cancel|write was canceled|max ?retries|overridden",
        RegexOption.IGNORE_CASE,
    )
    private val DENIED = Regex("permission[_ ]denied", RegexOption.IGNORE_CASE)

    /** What a failure's message says. Permission denied is a refusal; anything network-shaped is network; the rest refused. */
    fun classify(message: String?): Failure = when {
        message == null -> Failure.NETWORK
        DENIED.containsMatchIn(message) -> Failure.REFUSED
        NETWORK.containsMatchIn(message) -> Failure.NETWORK
        else -> Failure.REFUSED
    }

    /**
     * Whether to try [key] now. [refusedIn]: for each refused key, the process start it was refused in. A key refused
     * in this process ([processStartId]) waits for the next start; one refused in an earlier start gets one more try.
     */
    fun shouldTry(key: String, refusedIn: Map<String, Long>, processStartId: Long): Boolean = refusedIn[key] != processStartId

    /** The refusal map after [key] failed with [failure] in [processStartId]. Network failures leave it as it was. */
    fun after(key: String, failure: Failure, refusedIn: Map<String, Long>, processStartId: Long): Map<String, Long> =
        if (failure == Failure.REFUSED) refusedIn + (key to processStartId) else refusedIn
}
