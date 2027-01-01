package com.abdownloadmanager.desktop.plugin

import kotlinx.serialization.Serializable

const val PLUGIN_API = 1

@Serializable
class PluginApiLevel(val api: Int)

@Serializable
data class PluginManifest(
    val id: String,
    val name: String,
    val version: String,
    val author: String,
    val description: String,
    val permissions: List<String>,
    val hosts: List<String> = emptyList(),
    val settings: List<PluginSetting> = emptyList(),
)

@Serializable
data class PluginSetting(
    val key: String,
    val title: String,
    val description: String = "",
)

@Serializable
data class PluginState(
    val enabled: Boolean = false,
    val values: Map<String, String> = emptyMap(),
    val acceptedFingerprint: String = "",
    val acceptedPermissions: List<String> = emptyList(),
    val acceptedHosts: List<String> = emptyList(),
    val autoUpdate: Boolean = false,
    val undeclared: List<String> = emptyList(),
)
