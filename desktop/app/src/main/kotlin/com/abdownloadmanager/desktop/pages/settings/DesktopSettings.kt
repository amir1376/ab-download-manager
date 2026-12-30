package com.abdownloadmanager.desktop.pages.settings

import com.abdownloadmanager.desktop.deeplink.DeepLinkRegistration
import com.abdownloadmanager.desktop.storage.AppSettingsStorage
import com.abdownloadmanager.desktop.ui.configurable.platform.item.FontConfigurable
import com.abdownloadmanager.desktop.utils.renderapi.CustomRenderApi
import com.abdownloadmanager.desktop.utils.renderapi.RenderApi
import com.abdownloadmanager.resources.Res
import com.abdownloadmanager.shared.repository.BaseAppRepository
import com.abdownloadmanager.shared.storage.appsettings.TrayIconStyle
import com.abdownloadmanager.shared.storage.appsettings.asStringSource
import com.abdownloadmanager.shared.ui.configurable.Configurable
import com.abdownloadmanager.shared.ui.configurable.item.BooleanConfigurable
import com.abdownloadmanager.shared.ui.configurable.item.ClickableConfigurable
import com.abdownloadmanager.shared.ui.configurable.item.EnumConfigurable
import com.abdownloadmanager.shared.util.extractors.linkextractor.AppDeepLink
import com.abdownloadmanager.shared.util.asToggledStringSource
import ir.amirab.util.compose.asStringSource
import ir.amirab.util.compose.asStringSourceWithARgs
import ir.amirab.util.flow.createMutableStateFlowFromStateFlow
import ir.amirab.util.platform.Platform
import ir.amirab.util.platform.isMac
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

object DesktopSettings {
    fun mergeTopBarWithTitleBarConfig(appSettings: AppSettingsStorage): BooleanConfigurable {
        return BooleanConfigurable(
            title = Res.string.settings_compact_top_bar.asStringSource(),
            description = Res.string.settings_compact_top_bar_description.asStringSource(),
            backedBy = appSettings.mergeTopBarWithTitleBar,
            describe = {
                it.asToggledStringSource()
            },
        )
    }

    fun useNativeMenuBarConfig(appSettings: AppSettingsStorage): BooleanConfigurable? {
        if (Platform.isMac().not()) return null
        return BooleanConfigurable(
            title = Res.string.settings_use_native_menu_bar.asStringSource(),
            description = Res.string.settings_use_native_menu_bar_description.asStringSource(),
            backedBy = appSettings.useNativeMenuBar,
            describe = {
                it.asToggledStringSource()
            },
        )
    }

    fun useSystemTray(appSettings: AppSettingsStorage): BooleanConfigurable {
        return BooleanConfigurable(
            title = Res.string.settings_use_system_tray.asStringSource(),
            description = Res.string.settings_use_system_tray_description.asStringSource(),
            backedBy = appSettings.useSystemTray,
            describe = {
                it.asToggledStringSource()
            },
        )
    }

    fun trayIconStyle(appSettings: AppSettingsStorage): EnumConfigurable<TrayIconStyle> {
        return EnumConfigurable(
            title = Res.string.settings_tray_icon_style.asStringSource(),
            description = Res.string.settings_tray_icon_style_description.asStringSource(),
            backedBy = appSettings.trayIconStyle,
            possibleValues = TrayIconStyle.entries,
            itemTitle = {
                it.asStringSource()
            },
        )
    }

    fun fontConfig(
        fontManager: FontManager,
        scope: CoroutineScope,
    ): FontConfigurable {
        return FontConfigurable(
            title = Res.string.settings_font.asStringSource(),
            description = Res.string.settings_font_description.asStringSource(),
            backedBy = createMutableStateFlowFromStateFlow(
                flow = fontManager.currentFontInfo,
                updater = { font ->
                    fontManager.setFont(font.id)
                },
                scope = scope,
            ),
            possibleValues = fontManager.selectableFonts.value,
            describe = {
                it.name
            }
        )
    }

    fun renderApi(
        customRenderApi: CustomRenderApi,
    ): EnumConfigurable<RenderApi?> {
        return EnumConfigurable(
            title = "Render API".asStringSource(),
            description = "Configures the Render API backend used by the application. A restart is required for the change to take effect.".asStringSource(),
            backedBy = customRenderApi.data,
            possibleValues = buildList {
                add(null)
                addAll(customRenderApi.getSupportedRenderApiForThisPlatform())
            },
            itemTitle = {
                it?.prettyName?.asStringSource()?: Res.string.default.asStringSource()
            }
        )
    }

    fun registerDeeplink(): ClickableConfigurable {
        return ClickableConfigurable(
            title = Res.string.register_deeplink.asStringSource(),
            description = Res.string.register_deeplink_description.asStringSourceWithARgs(
                Res.string.register_deeplink_description_createArgs(
                    scheme = "${AppDeepLink.scheme}://"
                )
            ),
            onClick = DeepLinkRegistration::register,
            enabled = MutableStateFlow(DeepLinkRegistration.canBeRegistered()),
        )
    }

    fun unregisterDeeplink(): ClickableConfigurable {
        return ClickableConfigurable(
            title = Res.string.unregister_deeplink.asStringSource(),
            description = Res.string.unregister_deeplink_description.asStringSourceWithARgs(
                Res.string.unregister_deeplink_description_createArgs(
                    scheme = "${AppDeepLink.scheme}://"
                )
            ),
            onClick = DeepLinkRegistration::unregister,
            enabled = MutableStateFlow(DeepLinkRegistration.canBeRegistered())
        )
    }
}
