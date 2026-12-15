package com.lockin.android

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** The app for Robolectric runs: no reporting by default, whatever the build type. */
class TestLockInApp : LockInApp() {
    override fun onCreate() {
        freshStore()
        // Nothing reports to the cloud from a Robolectric run unless a test turns it on (DeviceReportTest).
        com.lockin.android.cloud.DeviceReport.override = false
        super.onCreate()
    }

    /**
     * Each test its own DataStore, in memory. The real one writes a file and renames it over the old one: atomic on
     * Android, but on Windows a read at that moment fails ("used by another process") or finds no file and gives back
     * nothing, so a UI test failed now and then.
     */
    private fun freshStore() {
        val delegate = Class.forName("com.lockin.android.SessionKt").getDeclaredField("store\$delegate").apply { isAccessible = true }.get(null)!!
        val held = delegate.javaClass.declaredFields.single { DataStore::class.java.isAssignableFrom(it.type) }
        held.isAccessible = true
        held.set(delegate, MemoryStore())
    }
}

/** DataStore's contract without the file: one update at a time, all or nothing, and everyone reading sees it. */
private class MemoryStore : DataStore<Preferences> {
    private val lock = Mutex()
    override val data = MutableStateFlow(emptyPreferences())
    override suspend fun updateData(transform: suspend (t: Preferences) -> Preferences): Preferences =
        lock.withLock { transform(data.value).toPreferences().also { data.value = it } }
}
