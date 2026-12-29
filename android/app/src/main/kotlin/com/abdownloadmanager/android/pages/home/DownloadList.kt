package com.abdownloadmanager.android.pages.home

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import com.abdownloadmanager.resources.Res
import com.abdownloadmanager.shared.ui.widget.Text
import com.abdownloadmanager.shared.util.FileIconProvider
import com.abdownloadmanager.shared.util.div
import com.abdownloadmanager.shared.util.downloaderror.DownloadErrorReason
import com.abdownloadmanager.shared.util.ui.WithContentAlpha
import com.abdownloadmanager.shared.util.ui.myColors
import ir.amirab.downloader.monitor.IDownloadItemState
import ir.amirab.downloader.monitor.SyncedDownloadItemState
import com.abdownloadmanager.shared.pages.home.syncLabel
import com.abdownloadmanager.shared.pages.home.syncedStatusLabel
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.ui.unit.dp
import com.abdownloadmanager.shared.util.ui.widget.MyIcon
import ir.amirab.util.compose.resources.myStringResource
import ir.amirab.util.ifThen


@Composable
fun DownloadList(
    downloadList: List<IDownloadItemState>,
    selectionList: List<Long>,
    onItemSelectionChange: (Long, Boolean) -> Unit,
    onItemClicked: (IDownloadItemState) -> Unit,
    onSyncedItemClicked: (SyncedDownloadItemState) -> Unit,
    fileIconProvider: FileIconProvider,
    onNewSelection: (List<Long>) -> Unit,
    lazyListState: LazyListState,
    modifier: Modifier,
    contentPadding: PaddingValues,
    downloadErrorReasons: Map<Long, DownloadErrorReason>,
) {

    fun newSelection(ids: List<Long>, isSelected: Boolean) {
        onNewSelection(ids.filter { isSelected })
    }

    fun changeAllSelection(isSelected: Boolean) {
        newSelection(downloadList.filterNot { it is SyncedDownloadItemState }.map { it.id }, isSelected)
    }

    val isInSelectMode = selectionList.isNotEmpty()
    BackHandler(
        isInSelectMode
    ) {
        changeAllSelection(false)
    }
    val dividerColor = myColors.onBackground / 0.5f
    Box {
        LazyColumn(
            state = lazyListState,
            modifier = modifier,
            contentPadding = contentPadding
        ) {
            itemsIndexed(
                items = downloadList,
                key = { _, item -> item.id }
            ) { index, item ->
                val isFirstItem = index == 0
                Column(
                    modifier = Modifier.animateItem()
                ) {
                    if (item is SyncedDownloadItemState) {
                        SyncedListRow(item, fileIconProvider) { onSyncedItemClicked(item) }
                    } else RenderDownloadItem(
                        downloadItem = item,
                        errorReason = downloadErrorReasons[item.id],
                        checked = if (isInSelectMode) {
                            item.id in selectionList
                        } else {
                            null
                        },
                        onClick = {
                            if (isInSelectMode) {
                                val wasInSelections = item.id in selectionList
                                onItemSelectionChange(item.id, !wasInSelections)
                            } else {
                                onItemClicked(item)
                            }
                        },
                        onLongClick = {
                            val wasInSelections = item.id in selectionList
                            onItemSelectionChange(item.id, !wasInSelections)
                        },
                        fileIconProvider = fileIconProvider,
                        modifier = Modifier.ifThen(!isFirstItem) {
                            drawBehind {
                                drawLine(
                                    brush = Brush.horizontalGradient(
                                        listOf(
                                            Color.Transparent,
                                            dividerColor,
                                            Color.Transparent,
                                        )
                                    ),
                                    start = Offset.Zero,
                                    end = Offset(size.width, 0f)
                                )
                            }
                        },
                    )
                }
            }
        }
        if (downloadList.isEmpty()) {
            Box(
                Modifier
                    .padding()
                    .fillMaxSize()
            ) {
                WithContentAlpha(0.75f) {
                    Text(
                        myStringResource(Res.string.list_is_empty),
                        Modifier.align(Alignment.Center),
                        maxLines = 1,
                    )
                }
            }
        }
    }

}


@Composable
private fun SyncedListRow(item: SyncedDownloadItemState, icons: FileIconProvider, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        MyIcon(icons.rememberIcon(item.name), contentDescription = null, modifier = Modifier.size(24.dp))
        Spacer(Modifier.width(8.dp))
        Column(Modifier.weight(1f)) {
            Text(item.name, maxLines = 1)
            WithContentAlpha(0.75f) {
                Text("${item.record.deviceName} · ${syncedStatusLabel(item.record.status)}", maxLines = 2)
                Text(syncLabel(if (item.entry.task != null) "Download here available" else "History only · Not on this device"), maxLines = 2)
            }
        }
        RenderLeftSubText(item, Modifier.padding(start = 4.dp))
    }
}
