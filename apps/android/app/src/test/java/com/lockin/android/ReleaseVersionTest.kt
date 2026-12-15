package com.lockin.android

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** Release builds say a plain version ("Version 0.6.0"); only debug adds "-dev". */
class ReleaseVersionTest {
    private val gradle = File("build.gradle.kts").readText()

    @Test fun `the version name is plain - no -dev, alpha or beta`() {
        val name = Regex("""versionName = "([^"]+)"""").find(gradle)!!.groupValues[1]
        assertTrue("versionName \"$name\" isn't plain x.y.z", Regex("""\d+\.\d+\.\d+""").matches(name))
    }

    @Test fun `only debug adds a suffix`() {
        val release = gradle.substringAfter("release {").substringBefore("\n        }")
        assertFalse("release adds a suffix", "versionNameSuffix" in release)
        assertEquals(Regex("""versionName = "([^"]+)"""").find(gradle)!!.groupValues[1] + "-dev", BuildConfig.VERSION_NAME)
    }
}
