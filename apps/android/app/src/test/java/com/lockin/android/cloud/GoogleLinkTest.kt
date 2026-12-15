package com.lockin.android.cloud

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

/** The linking decision with a fake Firebase: one person, one uid. */
class GoogleLinkTest {
    /** Accounts by email: uid and providers. The signed-in uid. */
    private class FakeAuth : GoogleAuth {
        val accounts = mutableMapOf<String, Pair<String, MutableSet<String>>>()
        val passwords = mutableMapOf<String, String>()
        var current: String? = null
        var linkFails = false
        var tokenEmail = "ana@example.com"
        var created = 0

        override suspend fun withGoogle(idToken: String): GoogleUser {
            val a = accounts[tokenEmail]
            if (a != null && "google.com" !in a.second) throw AccountExists(tokenEmail)
            if (a != null) { current = a.first; return GoogleUser(a.first, tokenEmail, false) }
            val uid = "g${++created}"
            accounts[tokenEmail] = uid to mutableSetOf("google.com")
            current = uid
            return GoogleUser(uid, tokenEmail, true)
        }

        override suspend fun withPassword(email: String, password: String): GoogleUser {
            val a = accounts[email] ?: error("no account")
            if (passwords[email] != password) throw IllegalArgumentException("wrong password")
            current = a.first
            return GoogleUser(a.first, email, false)
        }

        override suspend fun linkGoogle(idToken: String) {
            if (linkFails) error("link failed")
            val a = accounts.values.first { it.first == current }
            a.second += "google.com"
        }
    }

    private val profiles = mutableListOf<String>()
    private fun linker(f: FakeAuth) = GoogleLinker(f, { profiles += it.uid }) { it.message ?: "x" }

    @Test fun `a new Google user - signed in, profile written`() = runBlocking {
        val f = FakeAuth()
        assertEquals(GoogleStep.Done(), linker(f).start("tok"))
        assertEquals(listOf("g1"), profiles)
        assertEquals("g1", f.current)
    }

    @Test fun `a returning Google user - signed in, no second profile`() = runBlocking {
        val f = FakeAuth().apply { accounts["ana@example.com"] = "u1" to mutableSetOf("google.com") }
        assertEquals(GoogleStep.Done(), linker(f).start("tok"))
        assertTrue(profiles.isEmpty())
        assertEquals("u1", f.current)
    }

    @Test fun `the email has a password account - ask for its password, then link Google to that uid`() = runBlocking {
        val f = FakeAuth().apply {
            accounts["ana@example.com"] = "u1" to mutableSetOf("password")
            passwords["ana@example.com"] = "secret"
        }
        val l = linker(f)
        val step = l.start("tok")
        assertEquals(GoogleStep.NeedsPassword("ana@example.com", "tok"), step)
        assertNull("nothing signed in yet", f.current)
        assertEquals(GoogleStep.Done(), l.withPassword(step as GoogleStep.NeedsPassword, "secret"))
        assertEquals("u1", f.current)
        assertEquals(setOf("password", "google.com"), f.accounts["ana@example.com"]!!.second)
        assertEquals("one person, one uid", 1, f.accounts.size)
        assertTrue("no new profile", profiles.isEmpty())
        // Next time Google signs straight in to the same uid.
        f.current = null
        assertEquals(GoogleStep.Done(), l.start("tok"))
        assertEquals("u1", f.current)
    }

    @Test fun `a wrong password - nothing linked, the prompt can try again`() = runBlocking {
        val f = FakeAuth().apply {
            accounts["ana@example.com"] = "u1" to mutableSetOf("password")
            passwords["ana@example.com"] = "secret"
        }
        val l = linker(f)
        val step = l.start("tok") as GoogleStep.NeedsPassword
        assertTrue(l.withPassword(step, "nope") is GoogleStep.Problem)
        assertEquals(setOf("password"), f.accounts["ana@example.com"]!!.second)
        assertEquals(GoogleStep.Done(), l.withPassword(step, "secret"))
    }

    @Test fun `the link fails after a good password - still signed in to the one account, told so`() = runBlocking {
        val f = FakeAuth().apply {
            accounts["ana@example.com"] = "u1" to mutableSetOf("password")
            passwords["ana@example.com"] = "secret"
            linkFails = true
        }
        val l = linker(f)
        val r = l.withPassword(l.start("tok") as GoogleStep.NeedsPassword, "secret")
        assertEquals(GoogleStep.Done(GoogleCopy.NOT_LINKED), r)
        assertEquals("u1", f.current)
        assertEquals(1, f.accounts.size)
    }

    @Test fun `a collision without an email - no guess, sign in with email instead`() = runBlocking {
        val auth = object : GoogleAuth {
            override suspend fun withGoogle(idToken: String): GoogleUser = throw AccountExists(null)
            override suspend fun withPassword(email: String, password: String) = error("unused")
            override suspend fun linkGoogle(idToken: String) = error("unused")
        }
        assertEquals(GoogleStep.Problem(GoogleCopy.NO_EMAIL), GoogleLinker(auth, {}, { "x" }).start("tok"))
    }

    @Test fun `a profile that can't be written undoes the sign-in as a problem`() = runBlocking {
        val f = FakeAuth()
        val r = GoogleLinker(f, { error("profile") }, { "couldn't finish" }).start("tok")
        assertEquals(GoogleStep.Problem("couldn't finish"), r)
    }

    @Test fun `usernames for new Google accounts are neutral, never from the email`() {
        repeat(200) {
            val c = GoogleUsername.candidate(Random(it))
            assertTrue(c, Regex("^focus_[1-9][0-9]{3}$").matches(c))
            assertTrue(com.lockin.android.cloud.Registration.problem(c) == null)
        }
    }

    @Test fun `a username change is one update - claim the new key, free the old, rename config and public`() {
        val u = com.lockin.android.cloud.Registration.rename("uid1", "focus_4821", "Ana_B")
        assertEquals(
            mapOf(
                "usernames/ana_b" to "uid1",
                "usernames/focus_4821" to null,
                "users/uid1/config/username" to "ana_b",
                "users/uid1/config/userName" to "ANA_B",
                "users/uid1/public/userName" to "ANA_B",
            ),
            u,
        )
        assertTrue(com.lockin.android.cloud.Registration.rename("uid1", "focus_4821", "FOCUS_4821").isEmpty())
        assertTrue(runCatching { com.lockin.android.cloud.Registration.rename("uid1", "focus_4821", "ana-b") }.isFailure)
    }
}
