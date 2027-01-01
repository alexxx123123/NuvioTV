package com.nuvio.tv.ui.screens.library

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LibraryFocusTest {
    @Test
    fun `lazy grid restoration counts the actual section headings`() {
        assertEquals(2, libraryPosterHeaderCount(isHistory = true, hasActions = false))
        assertEquals(2, libraryPosterHeaderCount(isHistory = true, hasActions = true))
        assertEquals(3, libraryPosterHeaderCount(isHistory = false, hasActions = false))
        assertEquals(4, libraryPosterHeaderCount(isHistory = false, hasActions = true))
    }

    @Test
    fun `a rejected request retries until the card takes focus`() = runTest {
        var calls = 0
        assertTrue(requestLibraryFocus(attempts = 6) { ++calls == 2 })
        assertEquals(2, calls)
    }

    @Test
    fun `unattached and rejected requests allow fallback after the last attempt`() = runTest {
        var calls = 0
        val focused = requestLibraryFocus {
            if (++calls == 1) error("Requester not attached")
            false
        }
        assertFalse(focused)
        assertEquals(2, calls)
    }
}
