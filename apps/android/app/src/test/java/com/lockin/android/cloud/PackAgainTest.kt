package com.lockin.android.cloud

import com.lockin.android.cloud.PackSync.Got
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** A friend's nodes are refused until they add you back: taken up at their request back, or within 2 seconds without one. */
@OptIn(ExperimentalCoroutinesApi::class)
class PackAgainTest {
    private var added = false
    private var asked = 0
    /** As the rules guard it: refused ends the listener, allowed goes on. */
    private fun node() = flow {
        asked++
        if (added) { emit(Got("presence")); awaitCancellation() } else emit(Got(null, refused = true))
    }

    @Test fun `their request back shows them at once`() = runTest {
        val nudge = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
        val seen = mutableListOf<Got>()
        backgroundScope.launch { PackSync.again(nudge) { node() }.collect { seen += it } }
        advanceTimeBy(500)
        added = true
        nudge.tryEmit(Unit)
        runCurrent()
        assertEquals(listOf(Got(null, refused = true), Got("presence")), seen)
        // Then it is listened to, not asked for again.
        nudge.tryEmit(Unit)
        advanceTimeBy(60_000)
        assertEquals(2, asked)
    }

    @Test fun `an app that sends no request back shows within 2 seconds`() = runTest {
        val seen = mutableListOf<Got>()
        backgroundScope.launch { PackSync.again { node() }.collect { seen += it } }
        advanceTimeBy(10_100)
        assertEquals("refused again and again is one answer", 1, seen.size)
        added = true
        advanceTimeBy(PackSync.WAITING_MS)
        assertEquals(Got("presence"), seen.last())
        assertEquals(2_000L, PackSync.WAITING_MS)
    }

    @Test fun `accepting sends the request back, after the accept the rules check it against`() {
        val f = listOf(File("src/main"), File("app/src/main")).first { it.isDirectory }.resolve("java/com/lockin/android/cloud/PackSync.kt").readText()
        val body = f.substringAfter("suspend fun accept(").substringBefore("suspend fun decline(")
        assertTrue(body.indexOf("Pack.accept(") in 0 until body.indexOf("tell(me, uid)"))
    }
}
