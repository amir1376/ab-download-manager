package com.abdownloadmanager.desktop.plugin

import androidx.datastore.core.DataStore
import com.abdownloadmanager.shared.util.ConfigBaseSettingsByJson
import ir.amirab.util.flow.mapTwoWayStateFlow
import kotlinx.coroutines.flow.MutableStateFlow

class PluginSettingsStorage(
    dataStore: DataStore<Map<String, PluginState>>,
) : ConfigBaseSettingsByJson<Map<String, PluginState>>(dataStore) {
    fun value(pluginId: String, key: String): MutableStateFlow<String> {
        return data.mapTwoWayStateFlow(
            map = { it[pluginId]?.values?.get(key).orEmpty() },
            unMap = { value ->
                val state = this[pluginId] ?: PluginState()
                this + (pluginId to state.copy(values = state.values + (key to value)))
            },
        )
    }
}
