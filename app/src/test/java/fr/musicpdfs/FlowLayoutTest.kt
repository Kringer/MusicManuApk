package fr.musicpdfs

import org.junit.Assert.assertEquals
import org.junit.Test

/** Passage à la ligne des pastilles (barre des lumières dans le lecteur). */
class FlowLayoutTest {
    @Test fun tabletWidthGivesSeveralFullLines() {
        // tablette 1280 px de large (mdpi), marges 10 + padding 10 de chaque côté, pastilles de 76 px, écart 6
        val lines = FlowLayout.breakLines(List(15) { 76 }, 1280 - 40, 6)
        assertEquals(listOf(15), lines.map { it.size })              // 15 × 76 + 14 × 6 = 1224 ≤ 1240 : une seule ligne
        val many = FlowLayout.breakLines(List(20) { 76 }, 1240, 6)
        assertEquals(listOf(15, 5), many.map { it.size })
    }

    @Test fun phoneWrapsOnSeveralLines() {
        // téléphone 360 dp, pastilles de 62 dp
        val lines = FlowLayout.breakLines(List(15) { 62 }, 360 - 40, 6)
        assertEquals(listOf(4, 4, 4, 3), lines.map { it.size })
    }

    @Test fun oversizedItemGetsItsOwnLine() {
        assertEquals(listOf(listOf(0), listOf(1, 2)), FlowLayout.breakLines(listOf(500, 30, 30), 100, 6))
    }
}
