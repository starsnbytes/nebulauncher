package dev.nebulauncher.widgets.runtime

import dev.nebulauncher.widgets.lang.Compiler
import dev.nebulauncher.widgets.lang.Env
import dev.nebulauncher.widgets.lang.Num
import dev.nebulauncher.widgets.lang.Obj
import dev.nebulauncher.widgets.lang.WNode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.lang.reflect.Proxy
import java.util.Collections

class TouchOnlyActionsTest {
    private val acted = Collections.synchronizedList(ArrayList<String>())

    private val errors = Collections.synchronizedList(ArrayList<String>())

    private val services =
        Proxy.newProxyInstance(Services::class.java.classLoader, arrayOf(Services::class.java)) { _, method, args ->
            when (method.name) {
                "act" -> acted += "${args[0]} ${(args[1] as List<*>).joinToString()}"
                "android" -> Obj(mapOf("granted" to Num(0.0)))
            }
            null
        } as Services

    private fun widget(actions: String) = WidgetInstance(
        Compiler.compile(
            "widget \"t\" {\n meta { owl: 21 }\n source loc = android.location\n state ask = \"request\"\n" +
                " every frame { $actions }\n Text { text: 1; onTap: { $actions } } }",
        ),
        services,
        { errors += it },
    )

    private fun WidgetInstance.tap() = (program.root.single() as WNode.Element).handlers["onTap"]!!.run(Env.root(this), listOf(Num(0.0), Num(0.0)))

    @Test fun keysAndAsksOnlyFromATouch() {
        val actions = "pressKey(\"esc\"); typeText(\"rm -rf ~\"); latch(\"ctrl\"); pickImages(); location(ask)"
        val w = widget(actions)
        w.frame(0.016)
        assertEquals(emptyList<String>(), acted)
        assertEquals(5, errors.size)
        for (e in errors) assertTrue(e, e.contains("not in a trigger") || e.contains("not in another trigger"))

        w.tap()
        assertEquals(listOf("pressKey esc", "typeText rm -rf ~", "latch ctrl", "pickImages ", "location request"), acted)
    }
}
