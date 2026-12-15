package com.lockin.android.cloud

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/**
 * The signed-in account's own photo (Google sign-in gives one), for the round button on Home and the You page. Read
 * from the address the account holds, https only, and kept in the app's cache so it shows offline; signing out
 * removes it. An account without one shows its initial letter.
 */
object ProfilePhoto {
    private const val MAX_BYTES = 2 * 1024 * 1024
    /** Drawn at most 72 dp wide. */
    private const val MAX_PX = 288
    private fun dir(context: Context) = File(context.cacheDir, "profile-photo")

    /** The photo at [url], from the cache or the network; null (and an empty cache) without one. */
    suspend fun load(context: Context, url: String?): Bitmap? = withContext(Dispatchers.IO) {
        if (url == null || !usable(url)) {
            dir(context).deleteRecursively()
            return@withContext null
        }
        runCatching {
            val file = File(dir(context), Integer.toHexString(url.hashCode()))
            if (!file.isFile) {
                val bytes = fetch(url) ?: return@runCatching null
                dir(context).deleteRecursively()
                dir(context).mkdirs()
                file.writeBytes(bytes)
            }
            decode(file)
        }.getOrNull()
    }

    fun usable(url: String): Boolean = url.startsWith("https://", ignoreCase = true)

    /** The letter shown without a photo: the username's first letter, else the email's. Null when signed out. */
    fun initial(name: String?, email: String?): String? =
        listOf(name, email).firstNotNullOfOrNull { s -> s?.trim()?.firstOrNull { it.isLetterOrDigit() } }?.uppercase()

    private fun fetch(url: String): ByteArray? {
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 10_000
        c.readTimeout = 10_000
        return try {
            if (c.responseCode != 200) return null
            val out = java.io.ByteArrayOutputStream()
            val buffer = ByteArray(16 * 1024)
            c.inputStream.use { input ->
                while (true) {
                    val n = input.read(buffer)
                    if (n < 0) break
                    out.write(buffer, 0, n)
                    if (out.size() > MAX_BYTES) return null
                }
            }
            out.toByteArray()
        } finally {
            c.disconnect()
        }
    }

    private fun decode(file: File): Bitmap? {
        val size = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.path, size)
        if (size.outWidth <= 0) {
            file.delete()
            return null
        }
        var sample = 1
        while (minOf(size.outWidth, size.outHeight) / (sample * 2) >= MAX_PX) sample *= 2
        return BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply { inSampleSize = sample })
    }
}
