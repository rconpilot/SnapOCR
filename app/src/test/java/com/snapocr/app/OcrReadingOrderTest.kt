package com.snapocr.app
import org.junit.Assert.*
import org.junit.Test
class OcrReadingOrderTest {
    @Test fun detectsRtl() {
        assertTrue(OcrEngine.containsRtlScript("سلام"))
        assertFalse(OcrEngine.containsRtlScript("Hello"))
    }
    @Test fun sortsLtr() {
        val a = TextRegion(1, "World", Box(120, 10, 220, 40), Granularity.LINE)
        val b = TextRegion(2, "Hello", Box(10, 12, 100, 42), Granularity.LINE)
        assertEquals(listOf("Hello", "World"), OcrEngine.sortForReadingOrder(listOf(a, b)).map { it.text })
    }
}
