package com.lockin.android.parrot

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapRegionDecoder
import android.graphics.Rect
import android.os.Build
import android.util.LruCache
import java.io.InputStream
import java.util.Locale

/**
 * The parrot's pixels, shared by the Compose host and the block screen's View host. Sheets are never decoded whole:
 * each frame is cut out with BitmapRegionDecoder when first needed, and kept in a small LRU cache.
 */
class ParrotAssets private constructor(context: Context, density: Float) {

    private val assets = context.applicationContext.assets
    // Only the 2x set ships (APK size); it's drawn scaled to whatever the screen is.
    val scale: Double = ParrotScale.pick(density, SCALES)
    private val tag = scaleTag(scale)
    val sheet: ParrotSheet = ParrotSheet.parse(assets.open("parrot/parrot@$tag.json").bufferedReader().use { it.readText() })
    val perch = Perch(sheet)

    private val bird = decoder("parrot/parrot@$tag.png")
    private val grip = decoder("parrot/parrot-grip@$tag.png")
    val branch: Bitmap = assets.open("parrot/branch@$tag.png").use { BitmapFactory.decodeStream(it) }
    val shadow: Bitmap = assets.open("parrot/branch-shadow@$tag.png").use { BitmapFactory.decodeStream(it) }

    private val cache = object : LruCache<String, Bitmap>(CACHE_BYTES) {
        override fun sizeOf(key: String, value: Bitmap) = value.allocationByteCount
    }

    private fun decoder(path: String): BitmapRegionDecoder = assets.open(path).use { newDecoder(it) }

    // The first idle frame (bird and grip), decoded at app start and never evicted: Home always has a bird to draw.
    private val pinned = java.util.concurrent.ConcurrentHashMap<String, Bitmap>()

    /** Decode and keep the first idle frame. Blocking: call off the main thread (MainActivity does, at start). */
    fun pinIdle() {
        val index = sheet.index("idle", 0)
        load(index)
        cache.get(key(Piece.Bird, index))?.let { pinned[key(Piece.Bird, index)] = it }
        cache.get(key(Piece.Grip, index))?.let { pinned[key(Piece.Grip, index)] = it }
    }

    /** A cached frame cut, or null if it hasn't been decoded yet. */
    fun cached(piece: Piece, index: Int): Bitmap? = pinned[key(piece, index)] ?: cache.get(key(piece, index))

    /** Cuts frame [index] out of the bird or grip sheet. Blocking: call off the main thread. */
    fun decode(piece: Piece, index: Int): Bitmap {
        cached(piece, index)?.let { return it }
        val r = sheet.rect(index)
        val d = if (piece == Piece.Grip) grip else bird
        val bmp = d.decodeRegion(Rect(r.x, r.y, r.x + r.w, r.y + r.h), BitmapFactory.Options().apply { inPreferredConfig = Bitmap.Config.ARGB_8888 })
        cache.put(key(piece, index), bmp)
        return bmp
    }

    /** Both layers of a frame, decoded and cached. */
    fun load(index: Int) {
        decode(Piece.Bird, index)
        if (sheet.meta.layers.frontGrip != null) decode(Piece.Grip, index)
    }

    fun ready(index: Int): Boolean =
        cached(Piece.Bird, index) != null && (sheet.meta.layers.frontGrip == null || cached(Piece.Grip, index) != null)

    private fun key(piece: Piece, index: Int) = "${piece.name}$index"

    companion object {
        val SCALES = listOf(2.0)
        // ~8 MB of decoded frames: a 2x frame is 336×304×4 ≈ 400 KB, so about ten bird+grip pairs.
        private const val CACHE_BYTES = 8 * 1024 * 1024

        @Volatile private var instance: ParrotAssets? = null

        fun get(context: Context): ParrotAssets = instance ?: synchronized(this) {
            instance ?: ParrotAssets(context, context.resources.displayMetrics.density).also { instance = it }
        }

        @Volatile private var sheetOnly: Pair<ParrotSheet, Double>? = null

        /** The manifest alone and its scale, no bitmaps: for layout (where his feet are), cheap and graphics-free. */
        fun sheet(context: Context): Pair<ParrotSheet, Double> = instance?.let { it.sheet to it.scale } ?: sheetOnly ?: synchronized(this) {
            sheetOnly ?: run {
                val scale = ParrotScale.pick(context.resources.displayMetrics.density, SCALES)
                val text = context.applicationContext.assets.open("parrot/parrot@${scaleTag(scale)}.json").bufferedReader().use { it.readText() }
                (ParrotSheet.parse(text) to scale).also { sheetOnly = it }
            }
        }

        fun scaleTag(scale: Double): String =
            if (scale == Math.floor(scale)) "${scale.toInt()}x" else String.format(Locale.ROOT, "%.1fx", scale)

        @Suppress("DEPRECATION")
        private fun newDecoder(input: InputStream): BitmapRegionDecoder =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) BitmapRegionDecoder.newInstance(input)!!
            else BitmapRegionDecoder.newInstance(input, false)!!

        /** Settings → Accessibility → Remove animations sets this to 0: then show a still frame. */
        fun animationsOff(context: Context): Boolean =
            android.provider.Settings.Global.getFloat(context.contentResolver, android.provider.Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f
    }
}
