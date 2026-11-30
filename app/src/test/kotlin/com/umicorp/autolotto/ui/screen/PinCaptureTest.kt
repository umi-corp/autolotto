package com.umicorp.autolotto.ui.screen

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PinCaptureTest {

    private fun PinCapture.type(digits: String): CharArray? = digits.map { press(it) }.last()

    @Test
    fun `two matching entries return the pin and reset the pad`() {
        val capture = PinCapture()

        assertNull(capture.type("135790"))
        assertTrue(capture.view.confirming)
        assertEquals(0, capture.view.count)

        val pin = capture.type("135790")

        assertArrayEquals("135790".toCharArray(), pin)
        assertEquals(PinView(), capture.view)
    }

    @Test
    fun `mismatch returns nothing, flags the error and goes back to the first entry`() {
        val capture = PinCapture()
        capture.type("135790")

        val pin = capture.type("135791")

        assertNull(pin)
        assertTrue(capture.view.mismatch)
        assertFalse(capture.view.confirming)
        assertEquals(0, capture.view.count)
        assertEquals(1, capture.view.mismatches)

        capture.press('1')
        assertFalse(capture.view.mismatch)
    }

    @Test
    fun `delete removes the last digit of the current entry`() {
        val capture = PinCapture()
        capture.type("12345")
        capture.delete()
        capture.type("90")
        val pin = capture.type("123490")

        assertArrayEquals("123490".toCharArray(), pin)
    }
}
