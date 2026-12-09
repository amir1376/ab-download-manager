package com.abdownloadmanager.desktop.cli.gui.deeplink

import com.abdownloadmanager.desktop.AppArguments
import com.abdownloadmanager.desktop.utils.singleInstance.SingleInstanceManager
import com.abdownloadmanager.shared.util.extractors.linkextractor.AppDeepLink
import com.github.ajalt.clikt.command.SuspendingCliktCommand
import com.github.ajalt.clikt.parameters.arguments.argument

class DeepLink : SuspendingCliktCommand(
    AppArguments.Commands.DEEPLINK
) {
    val deepLinkUri by argument(help = "Deeplink to be handled by the application. ${AppDeepLink.scheme}://....")
    override suspend fun run() {
        SingleInstanceManager.get().awokenAppSingleInstanceService().getService().useService {
            it.handleDeepLink(deepLinkUri)
        }
    }
}
