package com.lockin.android

import com.lockin.android.ui.BackStack
import com.lockin.android.ui.Route
import org.junit.Assert.assertEquals
import org.junit.Test

/** Signing in from Welcome carries first run on; from anywhere else it goes back where it came from. */
class SignInRoutingTest {

    @Test fun `signed in from Welcome - on to the goal question, not Welcome again`() {
        val stack = BackStack(listOf(Route.Welcome, Route.SignIn))
        stack.afterSignIn()
        assertEquals(listOf(Route.Welcome, Route.Goals), stack.routes)
        // Back from the question still reaches Welcome.
        stack.pop()
        assertEquals(Route.Welcome, stack.current)
    }

    @Test fun `created an account from Welcome - after the check-email screen, on to the goal question`() {
        val stack = BackStack(listOf(Route.Welcome, Route.SignIn, Route.CreateAccount))
        // What CreateAccount's done does: back past sign-in, then the check-email screen.
        stack.pop()
        stack.pop()
        stack.push(Route.CheckEmail)
        stack.afterSignIn()
        assertEquals(listOf(Route.Welcome, Route.Goals), stack.routes)
    }

    @Test fun `signed in from Settings or the finish screen - back where it was opened`() {
        val fromMain = BackStack(listOf(Route.Main, Route.SignIn))
        fromMain.afterSignIn()
        assertEquals(listOf(Route.Main), fromMain.routes)
        val fromSettings = BackStack(listOf(Route.Main, Route.Settings, Route.SignIn))
        fromSettings.afterSignIn()
        assertEquals(listOf(Route.Main, Route.Settings), fromSettings.routes)
    }

    @Test fun `backing out of sign-in from Welcome stays on Welcome`() {
        val stack = BackStack(listOf(Route.Welcome, Route.SignIn))
        stack.pop()
        assertEquals(listOf(Route.Welcome), stack.routes)
    }
}
