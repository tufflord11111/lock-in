package com.lockin.android.parrot

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.random.Random

// The pure parrot: what the art's manifest (parrot@<scale>.json, written by the art repo's build.py) says, and where
// each piece goes. No Android here; the Compose and View hosts only decode pixels and draw what this returns.

@Serializable data class IntRect(val x: Int, val y: Int, val w: Int, val h: Int)
@Serializable data class SizeJson(val w: Int, val h: Int)
@Serializable data class FrameJson(val filename: String, val frame: IntRect, val duration: Int = 0)
@Serializable data class TagJson(val name: String, val from: Int, val to: Int, val fps: Double, val loop: Boolean)
@Serializable data class LoopJson(val from: Int, val to: Int)
@Serializable data class LayerJson(val image: String)
@Serializable data class LayersJson(val frontGrip: LayerJson? = null)
/** meta.head: the head's centre and radius in a frame's cell, px at the sheet's scale (null: no head found). */
@Serializable data class HeadJson(val x: Double, val y: Double, val r: Double)
@Serializable data class ShadowJson(val image: String, val x: Int, val y: Int, val w: Int, val h: Int)

@Serializable
data class BranchJson(
    val image: String,
    val perchX: Int,
    val perchY: Int,
    val rowDy: Map<String, Int> = emptyMap(),
    val shadow: ShadowJson,
    val drawOrder: List<String>,
    val w: Int,
    val h: Int,
    val edge: String = "right",
    val birdFeetX: Int,
)

@Serializable
data class MetaJson(
    val image: String,
    val size: SizeJson,
    val scale: Double,
    val cell: SizeJson,
    val baseline: Double,
    val frameTags: List<TagJson>,
    val layers: LayersJson = LayersJson(),
    val loops: Map<String, LoopJson> = emptyMap(),
    val branch: BranchJson,
    val head: Map<String, List<HeadJson?>> = emptyMap(),
)

@Serializable data class SheetJson(val frames: List<FrameJson>, val meta: MetaJson)

/** A row of the sheet: its frames' rects (same for the bird and the grip sheet), speed and whether it loops. */
data class Row(val name: String, val first: Int, val rects: List<IntRect>, val fps: Double, val loop: Boolean)

class ParrotSheet(val meta: MetaJson, val frames: List<FrameJson>) {

    private val rows: Map<String, Row> = meta.frameTags.associate { t ->
        t.name to Row(t.name, t.from, (t.from..t.to).map { frames[it].frame }, t.fps, t.loop)
    }

    val scale: Double get() = meta.scale

    fun row(name: String): Row = rows[name] ?: error("no row $name")

    fun has(name: String) = name in rows

    /** The sheet-wide frame index of [row]'s frame [i]. */
    fun index(row: String, i: Int): Int = row(row).first + i

    fun rect(index: Int): IntRect = frames[index].frame

    companion object {
        private val json = Json { ignoreUnknownKeys = true }

        fun parse(text: String): ParrotSheet {
            val s = json.decodeFromString(SheetJson.serializer(), text)
            return ParrotSheet(s.meta, s.frames)
        }
    }
}

object ParrotScale {
    /** The sheet scale closest to the screen's density (dp to px). Ties go to the larger, sharper set. */
    fun pick(density: Float, available: List<Double>): Double =
        available.sortedDescending().minByOrNull { abs(it - density) } ?: error("no scales")
}

enum class Piece { Branch, Shadow, Bird, Grip }

/**
 * One thing to draw, in the scene's px at the sheet's scale. [src] is the sheet rect for Bird and Grip. [keepH]: draw
 * only the cell's top [keepH] px (and [h] is that height), or null for the whole cell.
 */
data class DrawOp(val piece: Piece, val src: IntRect?, val x: Int, val y: Int, val w: Int, val h: Int, val mirrored: Boolean, val keepH: Int? = null)

/**
 * Rows drawn facing the viewer, the red tail hanging straight down in front of the feet. On the branch the tail
 * belongs behind it, so the bird is cut at the branch's top (meta.baseline): the tail and the art's own thin perch
 * line below it are left out and the branch shows instead. Off the branch the whole cell is drawn.
 */
val FRONT_FACING_ROWS = setOf("droopy_idle", "sad", "yawn")

/**
 * The perched scene: the branch (rounded at both ends) at the right, the bird on it. The scene box is fixed for every row so
 * the branch never moves when the bird changes rows.
 */
class Perch(private val sheet: ParrotSheet) {
    private val m = sheet.meta
    private val b = m.branch

    // Cell position relative to the branch's top-left (art rules from meta.branch.note).
    private val cellLeftRel = b.perchX - b.birdFeetX
    private fun cellTopRel(row: String) = (b.perchY - m.baseline).roundToInt() + (b.rowDy[row] ?: 0)

    private val allTops = (b.rowDy.keys + "").map { cellTopRel(it) }
    private val left = maxOf(0, -cellLeftRel)
    private val top = maxOf(0, -allTops.min())

    val width: Int = left + maxOf(b.w, cellLeftRel + m.cell.w)
    val height: Int = top + maxOf(b.h, allTops.max() + m.cell.h)
    val branchLeft: Int = left
    val branchTop: Int = top

    fun cellLeft(): Int = branchLeft + cellLeftRel
    fun cellTop(row: String): Int = branchTop + cellTopRel(row)

    /** What to draw for frame [i] of [row], in meta.branch.drawOrder. Nothing at all when the parrot is switched off. */
    fun ops(row: String, i: Int, visible: Boolean = true): List<DrawOp> {
        if (!visible) return emptyList()
        val index = sheet.index(row, i)
        val src = sheet.rect(index)
        return b.drawOrder.mapNotNull { name ->
            val mirrored = name.contains("mirrored")
            when {
                name.startsWith("branch") -> DrawOp(Piece.Branch, null, branchLeft, branchTop, b.w, b.h, false)
                name.startsWith("shadow") -> DrawOp(Piece.Shadow, null, branchLeft + b.shadow.x, branchTop + b.shadow.y, b.shadow.w, b.shadow.h, false)
                name.startsWith("bird") -> if (row in FRONT_FACING_ROWS) {
                    val cut = m.baseline.roundToInt()
                    DrawOp(Piece.Bird, src, cellLeft(), cellTop(row), m.cell.w, cut, mirrored, keepH = cut)
                } else {
                    DrawOp(Piece.Bird, src, cellLeft(), cellTop(row), m.cell.w, m.cell.h, mirrored)
                }
                name.startsWith("frontGrip") -> if (m.layers.frontGrip != null) {
                    DrawOp(Piece.Grip, src, cellLeft(), cellTop(row), m.cell.w, m.cell.h, mirrored)
                } else {
                    null
                }
                else -> null
            }
        }
    }
}

/** The scene for a frame, or nothing at all while the bird's frame isn't decoded yet: never an empty branch. */
fun drawable(ops: List<DrawOp>, birdReady: Boolean): List<DrawOp> = if (birdReady) ops else emptyList()

/** Which frame of which row to show. */
data class Pick(val row: String, val frame: Int)

/** One played stretch: frames of [row] (indices within the row) at [fps]. */
data class Clip(val row: String, val frames: List<Int>, val fps: Double, val loop: Boolean) {
    val durationMs: Long get() = (frames.size * 1000 / fps).toLong()
}

/**
 * The timeline for one placement. [base] plays on its own (looping rows loop; a one-shot row like happy plays,
 * holds its last frame for [restMs], then plays again). With [fidgets], a looping base breaks every
 * [fidgetEveryMs] into one of them once. [pet] plays the pet row with its loop stretch twice, then back to base; a tap
 * while it's petting changes nothing (one pet per tap). [intro] rows play once each, in order, before [base] (the finish
 * screen's wake, then the happy hop).
 */
class ParrotPlayer(
    private val sheet: ParrotSheet,
    private val base: String,
    private val fidgets: List<String> = emptyList(),
    private val random: Random = Random.Default,
    private val fidgetEveryMs: LongRange = 6_000L..12_000L,
    private val restMs: Long = 2_500,
    private val intro: List<String> = emptyList(),
    /** The row whose frame 0 stands in, with animations off. */
    private val stillRow: String = base,
) {
    private fun clipOf(name: String): Clip {
        val r = sheet.row(name)
        return Clip(name, r.rects.indices.toList(), r.fps, r.loop)
    }

    private val baseClip = clipOf(base)
    private var clip = baseClip
    private var start = 0L
    private var nextFidget = Long.MAX_VALUE
    // The intro row playing now, or past the end once base has taken over.
    private var introAt = 0
    // 0.6: a row held looping by a finger (drag), until released.
    private var held = false
    // 0.6: hold-and-rub petting: the pet row's loop stretch (frame indices) looping while held.
    private var petStretch: List<Int>? = null

    val row: String get() = clip.row

    fun start(now: Long) {
        introAt = 0
        if (intro.isNotEmpty()) {
            clip = clipOf(intro[0]).copy(loop = false)
            start = now
            nextFidget = Long.MAX_VALUE
        } else {
            toBase(now)
        }
    }

    private fun toBase(now: Long) {
        introAt = intro.size
        clip = baseClip
        start = now
        scheduleFidget(now)
    }

    private fun scheduleFidget(now: Long) {
        nextFidget = if (fidgets.isEmpty()) Long.MAX_VALUE else now + random.nextLong(fidgetEveryMs.first, fidgetEveryMs.last + 1)
    }

    fun pet(now: Long) {
        if (!sheet.has("pet") || clip.row == "pet" || held) return
        val r = sheet.row("pet")
        val loop = sheet.meta.loops["pet"]
        val frames = if (loop != null) {
            val stretch = (loop.from..loop.to).toList()
            (0 until loop.from).toList() + stretch + stretch + (loop.to + 1 until r.rects.size).toList()
        } else {
            r.rects.indices.toList()
        }
        clip = Clip("pet", frames, r.fps, loop = false)
        start = now
    }

    /**
     * 0.6: press, hold and rub: the pet row up to its loop stretch (eyes closing, leaning in), then the stretch looping
     * for as long as [petRelease] isn't called. Without a loop stretch in the manifest: the plain [pet].
     */
    fun petHold(now: Long) {
        val loop = sheet.meta.loops["pet"]
        if (!sheet.has("pet") || loop == null) return pet(now)
        val r = sheet.row("pet")
        introAt = intro.size
        held = true
        petStretch = (loop.from..loop.to).toList()
        clip = Clip("pet", (0 until loop.from).toList(), r.fps, loop = false)
        start = now
    }

    /** 0.6: the rubbing stopped: the rest of the pet row (eyes opening), then base. */
    fun petRelease(now: Long) {
        val stretch = petStretch ?: return
        held = false
        petStretch = null
        val r = sheet.row("pet")
        clip = Clip("pet", (stretch.last() + 1 until r.rects.size).toList(), r.fps, loop = false)
        start = now
    }

    /** 0.6: [name] once (a tap's happy hop), then back to base. Ignored while it already plays, or while held. */
    fun once(now: Long, name: String) {
        if (!sheet.has(name) || clip.row == name || held) return
        introAt = intro.size
        clip = clipOf(name).copy(loop = false)
        start = now
    }

    /** 0.6: [name] looping for as long as a finger holds the bird (the drag row). */
    fun hold(now: Long, name: String) {
        if (!sheet.has(name)) return
        petStretch = null
        introAt = intro.size
        held = true
        clip = clipOf(name).copy(loop = true)
        start = now
    }

    /** 0.6: the finger let go: [then] once (the land row), then base. */
    fun release(now: Long, then: String?) {
        if (!held) return
        held = false
        if (then != null && sheet.has(then)) {
            clip = clipOf(then).copy(loop = false)
            start = now
        } else {
            toBase(now)
        }
    }

    fun at(now: Long): Pick {
        val e = (now - start).coerceAtLeast(0)
        val i = (e * clip.fps / 1000).toInt()
        petStretch?.let { stretch ->
            return if (i < clip.frames.size) Pick("pet", clip.frames[i]) else Pick("pet", stretch[(i - clip.frames.size) % stretch.size])
        }
        if (held) return Pick(clip.row, clip.frames[i % clip.frames.size])
        if (clip === baseClip && clip.loop) {
            if (now >= nextFidget) {
                clip = clipOf(fidgets[random.nextInt(fidgets.size)]).copy(loop = false)
                start = now
                return at(now)
            }
            return Pick(clip.row, clip.frames[i % clip.frames.size])
        }
        if (i < clip.frames.size) return Pick(clip.row, clip.frames[i])
        if (clip === baseClip) {
            // One-shot base: hold the last frame, then play again.
            if (e < clip.durationMs + restMs) return Pick(clip.row, clip.frames.last())
            start = now
            return at(now)
        }
        // A fidget, the pet or an intro row has ended: the next intro row, else back to base.
        if (introAt < intro.size - 1 && clip.row == intro[introAt]) {
            introAt++
            clip = clipOf(intro[introAt]).copy(loop = false)
            start = now
            return at(now)
        }
        toBase(now)
        return at(now)
    }

    /** With animations off: frame 0 of the still row (the base row unless the act says otherwise). No sequence. */
    fun still(): Pick = Pick(stillRow, 0)

    companion object {
        fun of(sheet: ParrotSheet, act: Act, random: Random = Random.Default) = ParrotPlayer(
            sheet, act.base, act.fidgets, random, act.fidgetEveryMs, intro = act.intro, stillRow = act.still,
        )
    }
}
