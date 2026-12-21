package dev.canvasmirror

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONObject

/** A computer that was connected before. [secret] is its password, sealed by [Vault], if kept. */
data class Computer(val address: String, val name: String, val secret: String?)

class Settings(context: Context) {
    private val store = context.getSharedPreferences("settings", Context.MODE_PRIVATE)

    var lossless: Boolean
        // Off unless someone asked for it.
        get() = store.getBoolean("lossless_when_idle", false)
        set(value) = store.edit { putBoolean("lossless_when_idle", value) }

    /** Most recently used first. */
    var computers: List<Computer>
        get() {
            val saved = store.getString("computers", null) ?: return beforeLists()
            return runCatching {
                val list = JSONArray(saved)
                List(list.length()) { i ->
                    val item = list.getJSONObject(i)
                    Computer(
                        item.getString("address"), item.getString("name"),
                        if (item.has("secret")) item.getString("secret") else null,
                    )
                }
            }.getOrDefault(emptyList())
        }
        private set(value) {
            val list = JSONArray()
            value.forEach {
                list.put(JSONObject().put("address", it.address).put("name", it.name).putOpt("secret", it.secret))
            }
            store.edit {
                putString("computers", list.toString())
                remove("address")
                remove("password")
            }
        }

    /** Puts [computer] first. It replaces the same address, and the same name at an older address. */
    fun remember(computer: Computer) {
        val others = computers.filterNot {
            it.address == computer.address || (computer.name.isNotEmpty() && it.name == computer.name)
        }
        computers = listOf(computer) + others
    }

    fun forget(address: String) {
        computers = computers.filterNot { it.address == address }
    }

    /** Also reads a single address, perhaps with its password, sealed the same way. */
    private fun beforeLists(): List<Computer> {
        val address = Address.parse(store.getString("address", "").orEmpty()) ?: return emptyList()
        return listOf(Computer(address.toString(), "", store.getString("password", null)))
    }
}

private inline fun SharedPreferences.edit(change: SharedPreferences.Editor.() -> Unit) =
    edit().apply(change).apply()
