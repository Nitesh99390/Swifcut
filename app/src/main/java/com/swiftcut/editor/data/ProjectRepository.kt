package com.swiftcut.editor.data

import android.content.Context
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import com.swiftcut.editor.model.SavedTemplate
import java.io.File

class ProjectRepository(context: Context) {
    private val gson = Gson()
    private val storeFile = File(context.filesDir, "swiftcut_templates_v1.json")

    fun loadTemplates(): List<SavedTemplate> {
        return runCatching {
            if (!storeFile.exists()) return emptyList()
            val json = storeFile.readText()
            val type = object : TypeToken<List<SavedTemplate>>() {}.type
            gson.fromJson<List<SavedTemplate>>(json, type) ?: emptyList()
        }.getOrDefault(emptyList())
    }

    fun saveTemplate(template: SavedTemplate): List<SavedTemplate> {
        val current = loadTemplates().filterNot { it.id == template.id }
        val updated = listOf(template) + current
        writeAll(updated)
        return updated
    }

    fun deleteTemplate(id: String): List<SavedTemplate> {
        val updated = loadTemplates().filterNot { it.id == id }
        writeAll(updated)
        return updated
    }

    private fun writeAll(list: List<SavedTemplate>) {
        runCatching {
            storeFile.writeText(gson.toJson(list))
        }
    }
}
