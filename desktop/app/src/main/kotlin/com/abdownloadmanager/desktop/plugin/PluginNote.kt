package com.abdownloadmanager.desktop.plugin

import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import com.abdownloadmanager.desktop.ui.configurable.ConfigTemplate
import com.abdownloadmanager.desktop.ui.configurable.TitleAndDescription
import com.abdownloadmanager.shared.ui.configurable.Configurable
import com.abdownloadmanager.shared.ui.configurable.ConfigurableRenderer
import com.abdownloadmanager.shared.ui.configurable.ConfigurableUiProps
import com.abdownloadmanager.shared.ui.configurable.ContainsConfigurableRenderers
import com.abdownloadmanager.shared.util.EmptyStringSource
import ir.amirab.util.compose.StringSource
import kotlinx.coroutines.flow.MutableStateFlow

class PluginNoteConfigurable<T>(
    title: StringSource,
    backedBy: MutableStateFlow<T>,
    describe: (T) -> StringSource,
) : Configurable<T>(
    title = title,
    description = EmptyStringSource,
    backedBy = backedBy,
    describe = describe,
) {
    object Key : Configurable.Key

    override fun getKey() = Key
}

object PluginNoteConfigurableRenderer : ConfigurableRenderer<PluginNoteConfigurable<*>> {
    @Composable
    override fun RenderConfigurable(
        configurable: PluginNoteConfigurable<*>,
        configurableUiProps: ConfigurableUiProps,
    ) {
        ConfigTemplate(
            modifier = configurableUiProps.modifier.padding(configurableUiProps.itemPaddingValues),
            title = { TitleAndDescription(configurable) },
            value = {},
        )
    }
}

object PluginConfigurableRenderers : ContainsConfigurableRenderers {
    override fun getAllRenderers(): Map<Configurable.Key, ConfigurableRenderer<*>> {
        return mapOf(
            PluginNoteConfigurable.Key to PluginNoteConfigurableRenderer,
            PluginCardConfigurable.Key to PluginCardRenderer,
        )
    }
}
