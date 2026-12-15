package com.lockin.android.parrot

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.random.Random

/** Runs against the real manifests copied from the art repo (unit tests run from the app module's folder). */
class ParrotCoreTest {

    private fun sheet(tag: String) = ParrotSheet.parse(File("src/main/assets/parrot/parrot@$tag.json").readText())
    // Only the 2x set ships.
    private val s2 = sheet("2x")

    @Test fun `manifest parses frames, rows, cell, scale, layers, loops`() {
        assertEquals(102, s2.frames.size)
        assertEquals(18, s2.meta.frameTags.size)
        assertEquals(336 to 304, s2.meta.cell.w to s2.meta.cell.h)
        assertEquals(2.0, s2.scale, 0.0)
        assertEquals("parrot-grip@2x.png", s2.meta.layers.frontGrip?.image)
        assertEquals(2, s2.meta.loops["pet"]?.from)
        assertEquals(2.0, s2.row("sleep").fps, 0.0)
        assertTrue(s2.row("talk").loop)
        assertEquals(false, s2.row("happy").loop)
    }

    @Test fun `each row's frames are one sheet row, left to right`() {
        s2.meta.frameTags.forEachIndexed { rowIndex, tag ->
            val row = s2.row(tag.name)
            assertEquals(tag.to - tag.from + 1, row.rects.size)
            row.rects.forEachIndexed { i, r -> assertEquals(IntRect(i * 336, rowIndex * 304, 336, 304), r) }
        }
        assertEquals(IntRect(0, 9 * 304, 336, 304), s2.row("talk").rects[0])
        assertEquals(47, s2.index("talk", 0))
    }

    @Test fun `scale closest to the density, ties to the sharper set`() {
        val all = listOf(1.0, 1.5, 2.0)
        assertEquals(2.0, ParrotScale.pick(2.625f, all), 0.0) // a 420 dpi phone
        assertEquals(2.0, ParrotScale.pick(3.5f, all), 0.0)
        assertEquals(1.0, ParrotScale.pick(1.0f, all), 0.0)
        assertEquals(1.5, ParrotScale.pick(1.3f, all), 0.0)
        assertEquals(1.5, ParrotScale.pick(1.25f, all), 0.0)
        // With only the 2x set shipped, every screen gets it.
        assertEquals(2.0, ParrotScale.pick(1.0f, listOf(2.0)), 0.0)
    }

    @Test fun `branch placement at 2x follows the art's rule, with rowDy`() {
        val p = Perch(s2)
        // perchY 49 − baseline 243.2 rounds to −194; idle_preen's rowDy −3 is the highest the cell goes.
        assertEquals(197, p.branchTop)
        assertEquals(3, p.cellTop("idle"))
        assertEquals(0, p.cellTop("idle_preen"))
        assertEquals(8, p.cellTop("sleep"))
        assertEquals(1, p.cellTop("talk"))
        assertEquals(336, p.width) // the cell (3 + 336 − 3): the rounded branch ends at 3 + 324, inside it
        assertEquals(361, p.height)
    }

    @Test fun `at 2x the cell starts left of the branch, and the scene holds both`() {
        val p = Perch(s2)
        assertEquals(3, p.branchLeft) // perchX 151 − birdFeetX 154 = −3
        assertEquals(0, p.cellLeft())
        // The branch ends in a rounded tip now (324 px), short of the cell's right side: the scene is the wider.
        assertEquals(maxOf(p.branchLeft + s2.meta.branch.w, p.cellLeft() + s2.meta.cell.w), p.width)
        // talk's rowDy is −2: two px higher than idle.
        assertEquals(p.cellTop("idle") - 2, p.cellTop("talk"))
    }

    @Test fun `draw order from the manifest is branch, shadow, bird mirrored, grip mirrored`() {
        val p = Perch(s2)
        val ops = p.ops("idle", 0)
        assertEquals(listOf(Piece.Branch, Piece.Shadow, Piece.Bird, Piece.Grip), ops.map { it.piece })
        assertEquals(listOf(false, false, true, true), ops.map { it.mirrored })
        assertEquals(DrawOp(Piece.Shadow, null, 3 + 85, 197 + 30, 121, 17, false), ops[1])
        // The grip is drawn exactly like the bird cell, from the same frame rect.
        assertEquals(ops[2].copy(piece = Piece.Grip), ops[3])
        assertEquals(s2.rect(s2.index("idle", 0)), ops[2].src)
    }

    @Test fun `switched off, nothing is drawn`() {
        assertEquals(emptyList<DrawOp>(), Perch(s2).ops("talk", 2, visible = false))
    }

    @Test fun `still frame is the base row's first`() {
        assertEquals(Pick("sleep", 0), ParrotPlayer(s2, "sleep").still())
    }

    @Test fun `looping rows loop at their fps`() {
        val p = ParrotPlayer(s2, "sleep")
        p.start(0)
        // sleep: 4 frames at 2 fps.
        assertEquals(listOf(0, 0, 1, 2, 3, 0), listOf(0L, 499, 500, 1000, 1500, 2000).map { p.at(it).frame })
    }

    @Test fun `petting plays the pet row with its loop stretch twice, then idle again`() {
        val p = ParrotPlayer(s2, "idle")
        p.start(0)
        p.pet(1000)
        // pet: 6 fps, frames 0 1 [2 3] [2 3] 4 5.
        val seen = (0 until 8).map { p.at(1000 + it * 167L + 10) }
        assertEquals(listOf(0, 1, 2, 3, 2, 3, 4, 5), seen.map { it.frame })
        assertTrue(seen.all { it.row == "pet" })
        assertEquals("idle", p.at(1000 + 8 * 167L + 10).row)
    }

    @Test fun `home fidgets play once then go back to idle`() {
        val p = ParrotPlayer(s2, "idle", fidgets = listOf("idle_blink"), random = Random(1), fidgetEveryMs = 1000L..1000L)
        p.start(0)
        assertEquals("idle", p.at(999).row)
        assertEquals("idle_blink", p.at(1000).row)
        // idle_blink: 3 frames at 12 fps = 250 ms.
        assertEquals("idle", p.at(1300).row)
    }

    @Test fun `a one-shot base like happy plays, rests on its last frame, then plays again`() {
        val p = ParrotPlayer(s2, "happy", restMs = 1000)
        p.start(0)
        // happy: 8 frames at 10 fps = 800 ms.
        assertEquals(7, p.at(790).frame)
        assertEquals(7, p.at(1500).frame)
        assertEquals(0, p.at(1800).frame)
    }

    @Test fun `never the branch without the bird - nothing at all until the frame is ready`() {
        val ops = Perch(s2).ops("idle", 0)
        assertEquals(emptyList<DrawOp>(), drawable(ops, birdReady = false))
        assertEquals(ops, drawable(ops, birdReady = true))
        assertTrue(drawable(ops, birdReady = true).any { it.piece == Piece.Bird })
    }

    @Test fun `front-facing rows on the branch stop at its top, so the tail hangs behind it`() {
        val cut = kotlin.math.round(s2.meta.baseline).toInt()
        for (row in FRONT_FACING_ROWS) {
            val bird = Perch(s2).ops(row, 0).single { it.piece == Piece.Bird }
            assertEquals(cut, bird.keepH)
            assertEquals(cut, bird.h)
            // Its bottom edge is the branch's top, give or take the rounding (none of these rows has a rowDy).
            val gap = bird.y + bird.h - (Perch(s2).branchTop + s2.meta.branch.perchY)
            assertTrue("$row: $gap", gap in -1..1)
        }
        // Side-on rows keep the whole cell: their tail is drawn behind the feet already.
        val idle = Perch(s2).ops("idle", 0).single { it.piece == Piece.Bird }
        assertEquals(null, idle.keepH)
        assertEquals(s2.meta.cell.h, idle.h)
    }

    @Test fun `at rest the feet sit on the branch's top at 2, 2_625 and 3 density, within a device pixel`() {
        val p = Perch(s2)
        for (density in listOf(2.0, 2.625, 3.0)) for (k in listOf(1.0, 1.1, 0.9)) {
            // The scene canvas: scene px (2x sheet) to device px, as LWhite sizes it (dp = px / 2, times scale).
            val f = density * k / 2.0
            for (row in listOf("idle", "perch", "sleep", "talk", "happy", "pet")) {
                val bird = p.ops(row, 0).single { it.piece == Piece.Bird }
                val feet = (bird.y + s2.meta.baseline - (s2.meta.branch.rowDy[row] ?: 0)) * f
                val branchTop = (p.branchTop + s2.meta.branch.perchY) * f
                assertTrue("$row at $density x$k: ${feet - branchTop}", kotlin.math.abs(feet - branchTop) <= 1.0)
            }
        }
    }

    @Test fun `off the branch his feet are where LWhiteStand says, for a surface to meet them`() {
        val st = LWhiteStand.of(s2, 2.0, 1f, "idle")
        assertEquals(168f, st.width.value, 0.01f)
        assertEquals((8 + s2.meta.baseline).toFloat() / 2f, st.feetY.value, 0.01f)
        // Sleep sits lower on the branch (rowDy 5): off it, its feet are that much higher in the box.
        assertEquals(st.feetY.value - 2.5f, LWhiteStand.of(s2, 2.0, 1f, "sleep").feetY.value, 0.01f)
        assertEquals(st.feetY.value * 0.5f, LWhiteStand.of(s2, 2.0, 0.5f, "idle").feetY.value, 0.01f)
    }
}
