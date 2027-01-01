package com.abdownloadmanager.desktop.plugin

import com.abdownloadmanager.desktop.AppComponent
import com.abdownloadmanager.desktop.pages.settings.SettingSection
import com.abdownloadmanager.resources.Res
import com.abdownloadmanager.shared.pages.adddownload.AddDownloadCredentialsInUiProps
import com.abdownloadmanager.shared.pages.adddownload.ImportOptions
import com.abdownloadmanager.shared.pages.adddownload.multiple.BaseAddMultiDownloadComponent
import com.abdownloadmanager.shared.ui.configurable.Configurable
import com.abdownloadmanager.shared.ui.configurable.ConfigurableGroup
import com.abdownloadmanager.shared.ui.configurable.item.BooleanConfigurable
import com.abdownloadmanager.shared.ui.configurable.item.ClickableConfigurable
import com.abdownloadmanager.shared.ui.configurable.item.StringConfigurable
import com.abdownloadmanager.shared.util.EmptyStringSource
import ir.amirab.downloader.DownloadManagerEvents
import ir.amirab.downloader.downloaditem.IDownloadCredentials
import ir.amirab.util.compose.StringSource
import ir.amirab.util.compose.asStringSource
import ir.amirab.util.compose.asStringSourceWithARgs
import ir.amirab.util.compose.combineStringSources
import ir.amirab.util.flow.mapTwoWayStateFlow
import ir.amirab.util.osfileutil.FileUtils
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject
import java.io.File
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private const val DIALOG_WAIT_MS = 5_000L

object PluginSettings : KoinComponent {
    private val pluginManager by inject<PluginManager>()
    private val activityTimeFormatter = DateTimeFormatter.ofPattern("HH:mm:ss")

    fun attach(app: AppComponent) {
        pluginManager.review.filter { it }.onEach {
            pluginManager.review.value = false
            app.openSettings()
            app.showSettingSlot.mapNotNull { it.child?.instance }.first().setCurrentPage(SettingSection.Plugins)
        }.launchIn(app.scope)
        app.downloadSystem.downloadEvents.filterIsInstance<DownloadManagerEvents.OnJobCompleted>().onEach { event ->
            app.scope.launch {
                pluginManager.completed(event.downloadItem, app.downloadSystem.getDownloadFile(event.downloadItem))
            }
        }.launchIn(app.scope)
        pluginManager.batches.onEach { batch ->
            place(app, batch)
            app.openAddDownloadDialog(entries(batch, null), ImportOptions())
        }.launchIn(app.scope)
    }

    suspend fun expand(
        app: AppComponent,
        links: List<AddDownloadCredentialsInUiProps>,
        options: ImportOptions,
    ): List<AddDownloadCredentialsInUiProps> {
        if (options.silentImport != null) return links
        val batches = links.map { it to pluginManager.expand(it.credentials.link) }
        batches.singleOrNull()?.second?.let { place(app, it) }
        return batches.flatMap { (props, batch) -> batch?.let { entries(it, props.credentials) } ?: listOf(props) }
    }

    private fun entries(batch: PluginBatch, original: IDownloadCredentials?): List<AddDownloadCredentialsInUiProps> {
        return batch.links.zip(batch.credentials(original)) { link, credentials ->
            AddDownloadCredentialsInUiProps(credentials, AddDownloadCredentialsInUiProps.Configs(link.name?.fileName()))
        }
    }

    private fun place(app: AppComponent, batch: PluginBatch) {
        val name = batch.folder?.takeIf { batch.links.size > 1 } ?: return
        val open = app.openedAddDownloadDialogs.value.toSet()
        app.scope.launch {
            withTimeoutOrNull(DIALOG_WAIT_MS) {
                app.openedAddDownloadDialogs.mapNotNull { dialogs ->
                    (dialogs - open).filterIsInstance<BaseAddMultiDownloadComponent>().firstOrNull()
                }.first()
            }?.run {
                setAllItemsInSameLocation(true)
                setFolder(File(folder.value, name).path)
            }
        }
    }

    fun groups(): List<ConfigurableGroup> {
        pluginManager.refresh()
        val states = pluginManager.storage.data.value
        val plugins = pluginManager.plugins.value.sortedByDescending { it.changed(states[it.manifest.id]) || it.undeclared.isNotEmpty() }
        return plugins.map { pluginGroup(it) } + ConfigurableGroup(
            nestedConfigurable = pluginManager.rejected.value.map { (folder, reason) -> rejected(folder, reason) } +
                pluginsFolder(),
        )
    }

    private fun pluginGroup(plugin: Plugin): ConfigurableGroup {
        val manifest = plugin.manifest
        val id = manifest.id
        val storage = pluginManager.storage
        val enabled = storage.data.mapTwoWayStateFlow(
            map = { plugin.runs(it[id]) },
            unMap = { on ->
                val state = this[id] ?: PluginState()
                when {
                    !on -> this + (id to state.copy(enabled = false))
                    plugin.undeclared.isEmpty() -> this + (id to plugin.accept(state))
                    else -> this
                }
            },
        )
        val autoUpdate = storage.data.mapTwoWayStateFlow(
            map = { it[id]?.autoUpdate ?: false },
            unMap = { v -> this + (id to (this[id] ?: PluginState()).copy(autoUpdate = v)) },
        )
        return ConfigurableGroup(
            groupTitle = MutableStateFlow(manifest.name.asStringSource()),
            mainConfigurable = PluginCardConfigurable(plugin, storage.data, enabled),
            nestedConfigurable = buildList<Configurable<*>> {
                manifest.settings.forEach { setting ->
                    add(
                        StringConfigurable(
                            title = setting.title.asStringSource(),
                            description = setting.description.asStringSource(),
                            backedBy = storage.value(id, setting.key),
                        )
                    )
                }
                add(
                    BooleanConfigurable(
                        title = Res.string.settings_plugin_autoupdate.asStringSource(),
                        description = Res.string.settings_plugin_autoupdate_description.asStringSource(),
                        backedBy = autoUpdate,
                        describe = { EmptyStringSource },
                    )
                )
                add(
                    PluginNoteConfigurable(
                        title = Res.string.settings_plugin_activity.asStringSource(),
                        backedBy = pluginManager.activities.mapTwoWayStateFlow(
                            map = { it[id].orEmpty() },
                            unMap = { this },
                        ),
                        describe = ::describeActivity,
                    )
                )
            },
        )
    }

    private fun describeActivity(lines: List<PluginActivity>): StringSource {
        if (lines.isEmpty()) {
            return Res.string.settings_plugin_activity_none.asStringSource()
        }
        return lines.map { line ->
            val time = LocalTime.ofInstant(Instant.ofEpochMilli(line.time), ZoneId.systemDefault())
                .format(activityTimeFormatter)
            listOf("$time: ".asStringSource(), line.message).combineStringSources()
        }.combineStringSources("\n")
    }

    private fun rejected(folder: String, reason: StringSource): PluginNoteConfigurable<StringSource> {
        return PluginNoteConfigurable(
            title = folder.asStringSource(),
            backedBy = MutableStateFlow(reason),
            describe = {
                Res.string.settings_plugin_rejected.asStringSourceWithARgs(
                    Res.string.settings_plugin_rejected_createArgs(reason = it.getString())
                )
            },
        )
    }

    private fun pluginsFolder(): ClickableConfigurable {
        return ClickableConfigurable(
            title = Res.string.settings_plugins_folder.asStringSource(),
            description = Res.string.settings_plugins_folder_description.asStringSource(),
            onClick = {
                pluginManager.pluginsDir.mkdirs()
                FileUtils.openFolder(pluginManager.pluginsDir)
            },
        )
    }
}
