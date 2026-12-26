package com.vessel.app.data

import android.content.Context
import com.vessel.app.model.SavedValue
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class SavedValuesStore(context: Context) {

    private val vesselDir = File(context.filesDir, ".vessel")
    private val file = File(vesselDir, "saved_values.conf")

    private val dateFormat = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US)

    private val _items = MutableStateFlow<List<SavedValue>>(emptyList())
    val items: StateFlow<List<SavedValue>> = _items.asStateFlow()

    init {
        reload()
    }

    @Synchronized
    fun reload() {
        if (!file.exists()) {
            _items.value = emptyList()
            return
        }
        val parsed = file.readLines()
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .mapNotNull { line ->
                val parts = line.split("|")
                if (parts.size >= 3) {
                    SavedValue(
                        name = parts[0],
                        value = parts[1],
                        timestamp = parts[2]
                    )
                } else {
                    null
                }
            }
        _items.value = parsed
    }

    @Synchronized
    fun save(rawName: String, rawValue: String): Boolean {
        val name = rawName.trim().replace("|", " ").take(40)
        val value = rawValue.trim().replace("|", "")
        if (name.isEmpty() || value.isEmpty()) return false

        ensureDir()
        val current = _items.value
        if (current.any { it.value == value }) {
            return false
        }

        val timestamp = dateFormat.format(Date())
        val line = "$name|$value|$timestamp\n"
        file.appendText(line)
        reload()
        return true
    }

    @Synchronized
    fun delete(target: SavedValue): Boolean {
        if (!file.exists()) return false
        val current = _items.value
        val updated = current.filterNot {
            it.name == target.name && it.value == target.value && it.timestamp == target.timestamp
        }
        if (updated.size == current.size) return false

        ensureDir()
        val content = if (updated.isEmpty()) {
            ""
        } else {
            updated.joinToString("\n", postfix = "\n") { "${it.name}|${it.value}|${it.timestamp}" }
        }
        file.writeText(content)
        reload()
        return true
    }

    private fun ensureDir() {
        if (!vesselDir.exists()) {
            vesselDir.mkdirs()
        }
    }
}
