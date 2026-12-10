package com.abdownloadmanager.android.pages.home

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.abdownloadmanager.resources.Res
import com.abdownloadmanager.shared.ui.widget.Text
import com.abdownloadmanager.shared.util.ui.icon.MyIcons
import com.abdownloadmanager.shared.util.ui.theme.myTextSizes
import com.abdownloadmanager.shared.util.ui.widget.MyIcon
import ir.amirab.util.compose.IconSource
import ir.amirab.util.compose.modifiers.autoMirror
import ir.amirab.util.compose.resources.myStringResource


@Composable
fun FilterStatusIndicator(
    component: HomeComponent,
    modifier: Modifier,
    filterMode: HomeComponent.FilterMode.Status,
    isSelected: Boolean,
    onClick: () -> Unit,
) {
    val filter = component.filterState
    val categoriesLabel = myStringResource(Res.string.categories)
    val categoryName = filter.typeCategoryFilter?.name
    val statusName = filterMode.downloadStatus.name.rememberString()
    Box(
        modifier = modifier
            .clickable(role = Role.Button, onClick = onClick)
            .clearAndSetSemantics {
                selected = isSelected
                contentDescription = listOfNotNull(categoriesLabel, statusName, categoryName).joinToString(", ")
            }
    ) {
        StatusFilterSideButton(
            icon = MyIcons.back,
            modifier = Modifier
                .padding(start = 3.dp)
                .align(Alignment.CenterStart)
                .autoMirror()
        )
        SimplePager(
            modifier = Modifier
                .align(Alignment.Center)
                .fillMaxHeight()
                .fillMaxWidth(),
            pageCount = component.allStatuseFilters.size,
            currentPage = component.currentStatusIndexInList,
            onPageChanged = {
                component.switchToNewStatus(it)
            }
        ) {
            val status = component.allStatuseFilters[it]
            val statusName = status.name.rememberString()
            Column(
                Modifier.fillMaxSize(),
                verticalArrangement = Arrangement.Center,
            ) {
                Text(
                    statusName,
                    fontSize = myTextSizes.sm,
                    modifier = Modifier
                        .fillMaxWidth(),
                    textAlign = TextAlign.Center,
                    maxLines = 1,
                )
                categoryName?.let { categoryName ->
                    Spacer(Modifier.height(4.dp))
                    Text(
                        categoryName,
                        fontSize = myTextSizes.xs,
                        modifier = Modifier.fillMaxWidth(),
                        textAlign = TextAlign.Center,
                    )
                }
            }
        }
        StatusFilterSideButton(
            icon = MyIcons.next,
            modifier = Modifier
                .align(Alignment.CenterEnd)
                .padding(end = 3.dp)
                .autoMirror()
        )
        BottomNavigationSelectedIndicator(isSelected)
    }
}

@Composable
fun QueueIndicator(
    modifier: Modifier,
    filterMode: HomeComponent.FilterMode.Queue,
    isSelected: Boolean,
    onClick: () -> Unit,
) {
    val queuesLabel = myStringResource(Res.string.queues)
    val queueName = filterMode.queue.name
    Box(
        modifier = modifier
            .clickable(role = Role.Button, onClick = onClick)
            .clearAndSetSemantics {
                selected = isSelected
                contentDescription = listOf(queuesLabel, queueName).joinToString(", ")
            }
            .fillMaxSize()
    ) {
        Text(
            filterMode.queue.name,
            fontSize = myTextSizes.sm,
            modifier = Modifier
                .align(Alignment.Center)
                .fillMaxWidth(),
            textAlign = TextAlign.Center,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        BottomNavigationSelectedIndicator(isSelected)
    }
}

@Composable
private fun StatusFilterSideButton(
    icon: IconSource,
    modifier: Modifier,
) {
    MyIcon(
        icon = icon,
        contentDescription = null,
        modifier = modifier
            .size(12.dp)
            .alpha(0.55f),
    )
}
