package fr.musicpdfs

import android.content.Context
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** Paroles pour la télé : page par page, durée, import d'un fichier. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ProjectionTest {
    private val ctx: Context get() = RuntimeEnvironment.getApplication()

    @Test fun nothingIsNotTheSameAsNotFilled() {
        val c = Projection.Config().apply { pageText[0] = ""; pageText[2] = "Refrain"; pageSecs[2] = 120; pageSecs[3] = 45 }
        Projection.save(ctx, "x", c)
        val r = Projection.config(ctx, "x")
        assertEquals("", r.pageText[0]); assertNull(r.pageText[1]); assertEquals("Refrain", r.pageText[2])
        assertEquals(mapOf(2 to 120, 3 to 45), r.pageSecs.toMap())
        Projection.save(ctx, "x", Projection.Config()); assertTrue(Projection.config(ctx, "x").isEmpty())
    }

    @Test fun wholeTextRoundTrip() {
        val pages = listOf("Un\n\nDeux", "", "Trois --- quatre")
        assertEquals(pages, Projection.splitPages(Projection.joinPages(pages), 3))
        // marque effacée : tout reste, sur la page d'avant ; page inconnue : sur la dernière
        assertEquals(listOf("A\nB", ""), Projection.splitPages("A\nB", 2))
        assertEquals(listOf("A", "B\n\nC"), Projection.splitPages("--- page 1 ---\nA\n-- Page 2 --\nB\n\n--- page 9 ---\nC", 2))
    }

    @Test fun importedFiles() {
        assertEquals(listOf("A", "B", "", "C"), Projection.textParts("A\r\n---\r\nB\n---\n---\nC\n"))
        assertEquals(listOf("A", "B"), Projection.textParts("A\u000CB\u000C"))
        assertEquals(listOf("A", "B"), Projection.textParts(Projection.joinPages(listOf("A", "B"))))
        assertEquals(emptyList<String>(), Projection.textParts(" \n "))
        assertEquals("été", Projection.decodeText("été".toByteArray(charset("windows-1252"))))
        assertEquals("été", Projection.decodeText("\uFEFFété".toByteArray()))
        assertEquals("été", Projection.decodeText("été".toByteArray(Charsets.UTF_16)))
        assertNull(Projection.decodeText(byteArrayOf(80, 75, 0, 1)))
        assertEquals(listOf("A", "B\n\nC"), Projection.spreadParts(listOf("A", "B", "C"), 2))
        assertEquals(listOf("A", "", ""), Projection.spreadParts(listOf("A"), 3))
    }
}
