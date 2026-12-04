package com.swiftcut.editor.data

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.swiftcut.editor.model.ExportResolution
import com.swiftcut.editor.model.OutputContainer
import kotlinx.coroutines.flow.first

private val Context.swiftCutDataStore by preferencesDataStore(name = "swiftcut_studio_prefs")

class SettingsRepository(private val context: Context) {

    companion object {
        private val KEY_RESOLUTION = stringPreferencesKey("default_resolution")
        private val KEY_CONTAINER = stringPreferencesKey("default_container")
    }

    suspend fun loadDefaults(): Pair<ExportResolution, OutputContainer> {
        return runCatching {
            val prefs = context.swiftCutDataStore.data.first()
            val res = runCatching {
                ExportResolution.valueOf(prefs[KEY_RESOLUTION] ?: ExportResolution.FHD_1080.name)
            }.getOrDefault(ExportResolution.FHD_1080)
            val cont = runCatching {
                OutputContainer.valueOf(prefs[KEY_CONTAINER] ?: OutputContainer.MP4.name)
            }.getOrDefault(OutputContainer.MP4)
            Pair(res, cont)
        }.getOrDefault(Pair(ExportResolution.FHD_1080, OutputContainer.MP4))
    }

    suspend fun saveResolution(resolution: ExportResolution) {
        runCatching {
            context.swiftCutDataStore.edit { it[KEY_RESOLUTION] = resolution.name }
        }
    }

    suspend fun saveContainer(container: OutputContainer) {
        runCatching {
            context.swiftCutDataStore.edit { it[KEY_CONTAINER] = container.name }
        }
    }
}
