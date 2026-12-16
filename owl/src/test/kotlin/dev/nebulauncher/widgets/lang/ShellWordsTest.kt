package dev.nebulauncher.widgets.lang

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class ShellWordsTest {
    @Test fun aDollarQuoteClosesOnlyOnItsQuote() {
        assertFalse(ShellWords.quotable("echo ${'$'}'${'$'}'' ${Compiler.VALUE}'"))
        assertFalse(ShellWords.quotable("echo ${'$'}'\\' ${Compiler.VALUE}'"))
        val p = Compiler.compile("widget {\n meta { owl: 6 }\n state v = \"x\"\n onTap: run(\"echo ${'$'}'${'$'}'' ${'$'}{sh(v)}'\")\n Text { text: v } }")
        assertEquals(listOf("run(…) built from widget values"), p.commands)
    }
}
