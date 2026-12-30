package com.abdownloadmanager.shared.storage.appsettings

import com.abdownloadmanager.resources.Res
import ir.amirab.util.compose.StringSource
import ir.amirab.util.compose.asStringSource
import kotlinx.serialization.Serializable

@Serializable
enum class TrayIconStyle {
    Default,
    MonochromeDark,
    MonochromeDarkSoft,
    MonochromeLight,
    MonochromeLightSoft,
}

fun TrayIconStyle.asStringSource(): StringSource = when (this) {
    TrayIconStyle.Default -> Res.string.default
    TrayIconStyle.MonochromeDark -> Res.string.settings_tray_icon_style_monochrome_dark
    TrayIconStyle.MonochromeDarkSoft -> Res.string.settings_tray_icon_style_monochrome_dark_soft
    TrayIconStyle.MonochromeLight -> Res.string.settings_tray_icon_style_monochrome_light
    TrayIconStyle.MonochromeLightSoft -> Res.string.settings_tray_icon_style_monochrome_light_soft
}.asStringSource()
