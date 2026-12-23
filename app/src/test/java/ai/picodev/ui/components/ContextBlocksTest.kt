package ai.picodev.ui.components

import org.junit.Assert.assertEquals
import org.junit.Test

/** The user-message marker counts the context blocks Pico Dev added to a sent prompt (a plain search, no regex). */
class ContextBlocksTest {

    @Test
    fun countsWholeExpansionTagsOnly() {
        assertEquals(0, countContextBlocks("just a prompt"))
        assertEquals(1, countContextBlocks("<picodev-expansion command=\"\">ctx</picodev-expansion>\nhi"))
        assertEquals(2, countContextBlocks("<picodev-expansion>a</picodev-expansion><picodev-expansion>b</picodev-expansion>"))
        // a longer tag name is another tag (as the old `\b` pattern had it); the closing tag is not counted
        assertEquals(0, countContextBlocks("<picodev-expansions>x</picodev-expansions>"))
        // at the very end, and before a non-word character
        assertEquals(1, countContextBlocks("text <picodev-expansion"))
        assertEquals(1, countContextBlocks("<picodev-expansion-v2>"))
    }
}
