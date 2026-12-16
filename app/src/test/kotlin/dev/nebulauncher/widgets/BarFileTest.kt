package dev.nebulauncher.widgets

import dev.nebulauncher.ui.home.barValue
import dev.nebulauncher.widgets.lang.Compiler
import dev.nebulauncher.widgets.lang.Null
import dev.nebulauncher.widgets.lang.Num
import dev.nebulauncher.widgets.lang.Obj
import dev.nebulauncher.widgets.lang.OwlKind
import dev.nebulauncher.widgets.lang.Program
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test
import java.io.File

class BarFileTest {
    private val bar = Compiler.compile("bar \"mine\" {\n meta { owl: 33 }\n Input { text: query; onChange: bar(\"set\", value) } }")
    private val linuxBar = Compiler.compile("bar \"guest\" {\n meta { owl: 33 }\n source d = cmd(\"date\")\n Text { text: d } }")
    private val strip = Compiler.compile("strip \"recent\" {\n meta { owl: 24 }\n Text { text: 1 } }")

    private fun spec(
        file: String,
        program: Program?,
        kind: OwlKind,
        error: String? = null,
    ) = WidgetSpec(File(file), file.removeSuffix(".owl"), 1, 0, program, error, kind = kind)

    private val specs =
        listOf(
            spec("bar.owl", bar, OwlKind.Bar),
            spec("guest.owl", linuxBar, OwlKind.Bar),
            spec("broken.owl", null, OwlKind.Bar, "1:1: oops"),
            spec("strip.owl", strip, OwlKind.Strip),
        )

    @Test fun unsetIsTheBuiltInBar() = assertEquals(BarFile.BuiltIn to null, specs.barFile(null, linux = true))

    @Test fun aWorkingBarFileShows() {
        val (state, spec) = specs.barFile("bar.owl", linux = false)
        assertEquals(BarFile.Shown, state)
        assertSame(specs[0], spec)
    }

    @Test fun anythingElseFallsBackToTheBuiltInBar() {
        assertEquals(BarFile.Missing to null, specs.barFile("gone.owl", linux = true))
        assertEquals(BarFile.NotABar, specs.barFile("strip.owl", linux = true).first)
        assertEquals(BarFile.Broken, specs.barFile("broken.owl", linux = true).first)
        assertEquals(BarFile.NeedsLinux, specs.barFile("guest.owl", linux = false).first)
        assertEquals(BarFile.Shown, specs.barFile("guest.owl", linux = true).first)
    }

    @Test fun levelIsClampedToTwentiethsSoListeningDoesNotRedrawEveryFrame() {
        fun level(raw: Double) = ((barValue(false, false, false, 48.0, 15.0, "", "", true, Null, false, true, false, true, "", raw) as Obj).fields["level"] as Num).v
        assertEquals(0.35, level(0.3412), 1e-9)
        assertEquals(1.0, level(1.7), 0.0)
        assertEquals(0.0, level(-0.2), 0.0)
    }
}
