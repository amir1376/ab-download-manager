package com.abdownloadmanager.desktop.plugin

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.abdownloadmanager.desktop.ui.configurable.ConfigTemplate
import com.abdownloadmanager.desktop.ui.configurable.TitleAndDescription
import com.abdownloadmanager.resources.Res
import com.abdownloadmanager.shared.ui.configurable.Configurable
import com.abdownloadmanager.shared.ui.configurable.ConfigurableRenderer
import com.abdownloadmanager.shared.ui.configurable.ConfigurableUiProps
import com.abdownloadmanager.shared.ui.configurable.isConfigEnabled
import com.abdownloadmanager.shared.ui.widget.ActionButton
import com.abdownloadmanager.shared.ui.widget.Switch
import com.abdownloadmanager.shared.ui.widget.Text
import com.abdownloadmanager.shared.util.EmptyStringSource
import com.abdownloadmanager.shared.util.div
import com.abdownloadmanager.shared.util.ui.MultiplatformVerticalScrollbar
import com.abdownloadmanager.shared.util.ui.WithContentAlpha
import com.abdownloadmanager.shared.util.ui.icon.MyIcons
import com.abdownloadmanager.shared.util.ui.myColors
import com.abdownloadmanager.shared.util.ui.needScroll
import com.abdownloadmanager.shared.util.ui.theme.myShapes
import com.abdownloadmanager.shared.util.ui.theme.mySpacings
import com.abdownloadmanager.shared.util.ui.theme.myTextSizes
import com.abdownloadmanager.shared.util.ui.widget.MyIcon
import io.github.oikvpqya.compose.fastscroller.rememberScrollbarAdapter
import ir.amirab.util.compose.IconSource
import ir.amirab.util.compose.asStringSource
import ir.amirab.util.compose.resources.myStringResource
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

class PluginCardConfigurable(
    val plugin: Plugin,
    val states: StateFlow<Map<String, PluginState>>,
    backedBy: MutableStateFlow<Boolean>,
) : Configurable<Boolean>(
    title = Res.string.enabled.asStringSource(),
    description = EmptyStringSource,
    backedBy = backedBy,
    describe = { EmptyStringSource },
    enabled = MutableStateFlow(plugin.undeclared.isEmpty()),
) {
    object Key : Configurable.Key

    override fun getKey() = Key
}

object PluginCardRenderer : ConfigurableRenderer<PluginCardConfigurable> {
    @Composable
    override fun RenderConfigurable(
        configurable: PluginCardConfigurable,
        configurableUiProps: ConfigurableUiProps,
    ) {
        val plugin = configurable.plugin
        val state = configurable.states.collectAsState().value[plugin.manifest.id]
        var asking by remember(plugin.fingerprint) { mutableStateOf(false) }
        ConfigTemplate(
            modifier = configurableUiProps.modifier.padding(configurableUiProps.itemPaddingValues),
            title = { TitleAndDescription(configurable) },
            value = {
                Switch(
                    checked = configurable.stateFlow.collectAsState().value,
                    enabled = isConfigEnabled(),
                    onCheckedChange = { on ->
                        if (on && state?.acceptedFingerprint != plugin.fingerprint) {
                            asking = true
                        } else {
                            configurable.set(on)
                        }
                    },
                )
            },
            nestedContent = {
                Column(Modifier.padding(8.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                    PluginNotices(plugin, state)
                    PluginDetails(plugin)
                    PluginPermissions(plugin, state)
                }
            },
        )
        if (asking) {
            PluginConsentDialog(
                plugin = plugin,
                state = state,
                onAllow = {
                    configurable.set(true)
                    asking = false
                },
                onDismiss = { asking = false },
            )
        }
    }
}

@Composable
private fun PluginConsentDialog(
    plugin: Plugin,
    state: PluginState?,
    onAllow: () -> Unit,
    onDismiss: () -> Unit,
) {
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        val shape = myShapes.defaultRounded
        val scroll = rememberScrollState()
        val scrollbar = rememberScrollbarAdapter(scroll)
        Column(
            Modifier
                .clip(shape)
                .border(2.dp, myColors.onBackground / 10, shape)
                .background(Brush.linearGradient(listOf(myColors.surface, myColors.background)))
                .padding(16.dp)
                .width(450.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Text(
                myStringResource(
                    Res.string.settings_plugin_consent_title,
                    Res.string.settings_plugin_consent_title_createArgs(name = plugin.manifest.name),
                ),
                fontSize = myTextSizes.lg,
                fontWeight = FontWeight.Bold,
            )
            Row(Modifier.weight(1f, false)) {
                Column(
                    Modifier.weight(1f).verticalScroll(scroll),
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    PluginNotices(plugin, state)
                    PluginPermissions(plugin, state)
                    WithContentAlpha(0.75f) {
                        Text(myStringResource(Res.string.settings_plugin_untrusted))
                    }
                    PluginDetails(plugin)
                }
                if (scrollbar.needScroll()) {
                    MultiplatformVerticalScrollbar(scrollbar, Modifier.padding(start = 8.dp))
                }
            }
            Row(Modifier.align(Alignment.End), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ActionButton(myStringResource(Res.string.settings_plugin_allow), onClick = onAllow)
                ActionButton(myStringResource(Res.string.cancel), onClick = onDismiss)
            }
        }
    }
}

@Composable
private fun PluginNotices(plugin: Plugin, state: PluginState?) {
    if (plugin.undeclared.isNotEmpty()) {
        Notice(
            myColors.error,
            myStringResource(
                Res.string.settings_plugin_blocked,
                Res.string.settings_plugin_blocked_createArgs(caps = plugin.undeclared.sorted().joinToString(", ")),
            ),
        )
    }
    if (plugin.changed(state)) {
        Notice(myColors.warning, myStringResource(Res.string.settings_plugin_changed))
    }
    plugin.notes.forEach { Notice(myColors.info, it.rememberString()) }
}

@Composable
private fun PluginDetails(plugin: Plugin) {
    val manifest = plugin.manifest
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Field(myStringResource(Res.string.settings_plugin_description), manifest.description)
        Field(myStringResource(Res.string.author), manifest.author)
        Field(myStringResource(Res.string.settings_plugin_version), manifest.version)
        Field(myStringResource(Res.string.settings_plugin_identity), manifest.id)
        Field(
            myStringResource(Res.string.settings_plugin_fingerprint),
            plugin.fingerprint.take(16).chunked(4).joinToString(" "),
        )
    }
}

@Composable
private fun PluginPermissions(plugin: Plugin, state: PluginState?) {
    val manifest = plugin.manifest
    val hosts = Res.string.settings_plugin_perm_network_description_createArgs(
        hosts = manifest.hosts.joinToString(", ").ifEmpty { "-" },
    )
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(myStringResource(Res.string.permissions), fontWeight = FontWeight.Bold)
        if (manifest.permissions.isEmpty()) {
            WithContentAlpha(0.75f) {
                Text(myStringResource(Res.string.settings_plugin_perm_none))
            }
        }
        plugin.access(state).forEach { access ->
            val (icon, title, detail) = when (access.permission) {
                PluginPermission.Resolve -> Triple(
                    MyIcons.link,
                    Res.string.settings_plugin_perm_resolve,
                    Res.string.settings_plugin_perm_resolve_description,
                )
                PluginPermission.Expand -> Triple(
                    MyIcons.queue,
                    Res.string.settings_plugin_perm_expand,
                    Res.string.settings_plugin_perm_expand_description,
                )
                PluginPermission.Credentials -> Triple(
                    MyIcons.lock,
                    Res.string.settings_plugin_perm_credentials,
                    Res.string.settings_plugin_perm_credentials_description,
                )
                PluginPermission.Completed -> Triple(
                    MyIcons.check,
                    Res.string.settings_plugin_perm_completed,
                    Res.string.settings_plugin_perm_completed_description,
                )
                PluginPermission.Checksum -> Triple(
                    MyIcons.info,
                    Res.string.settings_plugin_perm_checksum,
                    Res.string.settings_plugin_perm_checksum_description,
                )
                PluginPermission.Files -> Triple(
                    MyIcons.file,
                    Res.string.settings_plugin_perm_files,
                    Res.string.settings_plugin_perm_files_description,
                )
                PluginPermission.Downloads -> Triple(
                    MyIcons.download,
                    Res.string.settings_plugin_perm_downloads,
                    Res.string.settings_plugin_perm_downloads_description,
                )
                PluginPermission.Network -> Triple(
                    MyIcons.network,
                    Res.string.settings_plugin_perm_network,
                    Res.string.settings_plugin_perm_network_description,
                )
                PluginPermission.Storage -> Triple(
                    MyIcons.data,
                    Res.string.settings_plugin_perm_storage,
                    Res.string.settings_plugin_perm_storage_description,
                )
            }
            val added = when {
                access.isNew -> myStringResource(Res.string.settings_plugin_new)
                access.newHosts.isNotEmpty() -> myStringResource(
                    Res.string.settings_plugin_added,
                    Res.string.settings_plugin_added_createArgs(access = access.newHosts.joinToString(", ")),
                )
                else -> null
            }
            Permission(icon, myStringResource(title), myStringResource(detail, hosts), added)
        }
    }
}

@Composable
private fun Notice(color: Color, text: String) {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(myShapes.defaultRounded)
            .background(color / 0.15f)
            .padding(8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        MyIcon(MyIcons.info, null, Modifier.size(mySpacings.iconSize), tint = color)
        Text(text, Modifier.weight(1f))
    }
}

@Composable
private fun Field(label: String, value: String) {
    Row {
        WithContentAlpha(0.75f) {
            Text(label, Modifier.width(128.dp))
        }
        Text(value, Modifier.weight(1f))
    }
}

@Composable
private fun Permission(icon: IconSource, title: String, detail: String, added: String?) {
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        MyIcon(icon, null, Modifier.size(mySpacings.iconSize))
        Column(Modifier.weight(1f)) {
            Text(title, fontWeight = FontWeight.Bold)
            WithContentAlpha(0.75f) {
                Text(detail)
            }
        }
        if (added != null) {
            Text(
                added,
                Modifier
                    .clip(myShapes.defaultRounded)
                    .background(myColors.warning / 0.2f)
                    .padding(horizontal = 8.dp, vertical = 2.dp),
                fontSize = myTextSizes.sm,
            )
        }
    }
}
