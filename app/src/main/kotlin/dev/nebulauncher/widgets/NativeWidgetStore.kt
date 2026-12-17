package dev.nebulauncher.widgets

import dev.nebulauncher.upgrade.Versioned
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

data class NativeWidgetBinding(
    val owner: String,
    val slot: String,
    val provider: String,
    val hostId: Int,
)

class NativeWidgetStore(
    private val file: File,
) {
    fun read(): List<NativeWidgetBinding> {
        val data = runCatching { Versioned.readFile(file, VERSION) }.getOrNull() ?: return emptyList()
        val array = data.optJSONArray(BINDINGS) ?: return emptyList()
        return (0 until array.length()).mapNotNull { i ->
            val item = array.optJSONObject(i) ?: return@mapNotNull null
            val owner = item.optString("owner").takeIf { it.isNotEmpty() } ?: return@mapNotNull null
            val slot = item.optString("slot").takeIf { it.isNotEmpty() } ?: return@mapNotNull null
            val provider = item.optString("provider").takeIf { it.isNotEmpty() } ?: return@mapNotNull null
            if (!item.has("host") || item.isNull("host")) return@mapNotNull null
            val host = runCatching { item.getInt("host") }.getOrNull() ?: return@mapNotNull null
            NativeWidgetBinding(owner, slot, provider, host)
        }
    }

    fun write(bindings: List<NativeWidgetBinding>) {
        val array = JSONArray()
        for (binding in bindings) {
            array.put(
                JSONObject()
                    .put("owner", binding.owner)
                    .put("slot", binding.slot)
                    .put("provider", binding.provider)
                    .put("host", binding.hostId),
            )
        }
        file.parentFile?.mkdirs()
        Versioned.writeFile(file, VERSION, JSONObject().put(BINDINGS, array))
    }

    private companion object {
        const val VERSION = 1
        const val BINDINGS = "bindings"
    }
}
