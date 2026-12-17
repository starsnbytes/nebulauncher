package dev.nebulauncher.widgets

import org.junit.Assert.assertEquals
import org.junit.Test

class NativeWidgetOwnershipTest {
    @Test fun onlyTheOwnersStaleBindingsAreDropped() {
        val bindings =
            listOf(
                NativeWidgetBinding("frieren", "kept", "pkg/.Kept", 1),
                NativeWidgetBinding("frieren", "wrong-provider", "pkg/.Wrong", 2),
                NativeWidgetBinding("frieren", "unknown-provider", "pkg/.Unknown", 3),
                NativeWidgetBinding("frieren", "dead-host", "pkg/.Dead", 4),
                NativeWidgetBinding("frieren", "provider-changed", "pkg/.Old", 6),
                NativeWidgetBinding("stardust", "kept", "pkg/.Kept", 5),
            )
        val desired =
            mapOf(
                "kept" to "pkg/.Kept",
                "wrong-provider" to "pkg/.Wanted",
                "unknown-provider" to "pkg/.Unknown",
                "dead-host" to "pkg/.Dead",
                "provider-changed" to "pkg/.New",
            )
        val alive = setOf(1, 2, 3, 6)
        val providers: Map<Int, String?> =
            mapOf(
                1 to "pkg/.Kept",
                2 to "pkg/.Other",
                3 to null,
                6 to "pkg/.Old",
            )
        val result =
            reconcileNativeWidgetBindings(bindings, "frieren", desired, alive) { id ->
                providers[id]
            }
        assertEquals(
            listOf(
                NativeWidgetBinding("frieren", "kept", "pkg/.Kept", 1),
                NativeWidgetBinding("frieren", "unknown-provider", "pkg/.Unknown", 3),
                NativeWidgetBinding("stardust", "kept", "pkg/.Kept", 5),
            ),
            result.kept,
        )
        assertEquals(
            listOf(
                NativeWidgetBinding("frieren", "wrong-provider", "pkg/.Wrong", 2),
                NativeWidgetBinding("frieren", "dead-host", "pkg/.Dead", 4),
                NativeWidgetBinding("frieren", "provider-changed", "pkg/.Old", 6),
            ),
            result.removed,
        )
    }
}
