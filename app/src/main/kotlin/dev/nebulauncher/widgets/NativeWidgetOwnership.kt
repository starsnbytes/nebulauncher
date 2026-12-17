package dev.nebulauncher.widgets

data class NativeWidgetReconciliation(
    val kept: List<NativeWidgetBinding>,
    val removed: List<NativeWidgetBinding>,
)

internal fun reconcileNativeWidgetBindings(
    bindings: List<NativeWidgetBinding>,
    owner: String,
    desiredProviders: Map<String, String>,
    aliveHosts: Set<Int>,
    providerOf: (Int) -> String?,
): NativeWidgetReconciliation {
    val kept = ArrayList<NativeWidgetBinding>()
    val removed = ArrayList<NativeWidgetBinding>()
    for (binding in bindings) {
        if (binding.owner != owner) {
            kept += binding
            continue
        }
        val desired = desiredProviders[binding.slot]
        val alive = binding.hostId in aliveHosts
        val hostProvider = if (alive) providerOf(binding.hostId) else null
        if (desired == binding.provider && alive && (hostProvider == null || hostProvider == binding.provider)) {
            kept += binding
        } else {
            removed += binding
        }
    }
    return NativeWidgetReconciliation(kept, removed)
}
