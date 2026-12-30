package com.abdownloadmanager.desktop.pages.settings

import com.abdownloadmanager.shared.util.ui.WithContentAlpha
import com.abdownloadmanager.desktop.window.custom.WindowIcon
import ir.amirab.util.compose.IconSource
import com.abdownloadmanager.shared.util.ui.widget.MyIcon
import com.abdownloadmanager.shared.util.ui.icon.MyIcons
import com.abdownloadmanager.shared.util.ui.myColors
import com.abdownloadmanager.shared.ui.widget.Handle
import com.abdownloadmanager.shared.ui.widget.Text
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.abdownloadmanager.shared.ui.configurable.RenderConfigurableGroup
import com.abdownloadmanager.shared.util.div
import com.abdownloadmanager.shared.util.ui.LocalMultiplatformScrollbarStyle
import com.abdownloadmanager.shared.util.ui.MultiplatformVerticalScrollbar
import com.abdownloadmanager.shared.util.ui.needScroll
import com.abdownloadmanager.shared.util.ui.theme.myShapes
import com.abdownloadmanager.shared.util.ui.theme.myTextSizes
import io.github.oikvpqya.compose.fastscroller.rememberScrollbarAdapter
import ir.amirab.util.ifThen

@Composable
private fun SideBar(
    settingsComponent: DesktopSettingsComponent,
    modifier: Modifier = Modifier,
) {
    val shape = myShapes.defaultRounded
    Column(
        modifier
            .fillMaxHeight()
            .border(1.dp, myColors.surface / 0.5f, shape)
            .clip(shape)
    ) {
//        var searchText by remember { mutableStateOf("") }
//        SearchBox(
//            searchText,
//            onTextChange = { searchText = it },
//            modifier = Modifier.height(38.dp),
//        )
        val collectAsState by settingsComponent.currentPage.collectAsState()
        for (i in settingsComponent.pages) {
            SideBarItem(
                icon = i.icon,
                name = i.name.rememberString(),
                isSelected = collectAsState == i,
                onClick = {
                    settingsComponent.setCurrentPage(i)
                }
            )
        }
    }
}

@Composable
private fun SideBarItem(icon: IconSource, name: String, isSelected: Boolean, onClick: () -> Unit) {
    Box(
        Modifier
            .height(IntrinsicSize.Max)
            .ifThen(isSelected) {
                background(myColors.onBackground / 0.05f)
            }
            .selectable(
                selected = isSelected,
                onClick = onClick
            )
    ) {
        Row(
            Modifier
                .padding(vertical = 8.dp)
                .padding(start = 16.dp)
                .padding(end = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            WithContentAlpha(if (isSelected) 1f else 0.75f) {
                MyIcon(
                    icon,
                    null,
                    Modifier.size(16.dp)
                )
                Spacer(Modifier.width(4.dp))
                Text(
                    name,
                    Modifier.weight(1f),
                    fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal,
                    fontSize = myTextSizes.lg,
                    overflow = TextOverflow.Ellipsis,
                    maxLines = 1,
                )
            }
        }
        AnimatedVisibility(
            isSelected,
            modifier = Modifier
                .align(Alignment.CenterStart),
            enter = scaleIn(),
            exit = scaleOut(),
        ) {
            Spacer(
                Modifier
                    .height(16.dp)
                    .width(3.dp)
                    .clip(
                        RoundedCornerShape(
                            topStart = 0.dp,
                            bottomStart = 0.dp,
                            bottomEnd = 12.dp,
                            topEnd = 12.dp,
                        )
                    )
                    .background(myColors.primary)
            )
        }
        if (isSelected) {
            listOf(
                Alignment.TopCenter,
                Alignment.BottomCenter,
            ).forEach {
                Spacer(
                    Modifier
                        .align(it)
                        .fillMaxWidth()
                        .height(1.dp)
                        .background(
                            Brush.horizontalGradient(
                                listOf(
                                    Color.Transparent,
                                    myColors.onBackground / 0.1f,
                                    myColors.onBackground / 0.1f,
                                    Color.Transparent,
                                )
                            )
                        )
                )
            }
        }
    }
}

@Composable
fun SettingsPage(
    settingsComponent: DesktopSettingsComponent,
    onDismissRequest: () -> Unit,
) {
//    WindowIcon(MyIcons.settings)
    WindowIcon(MyIcons.appIcon)
    Column {
        Spacer(
            Modifier
                .fillMaxWidth()
                .height(1.dp)
                .background(myColors.surface)
        )
        Row {
            var sideBarWidth by remember { mutableStateOf(250.dp) }
            SideBar(
                settingsComponent,
                Modifier
                    .fillMaxHeight()
                    .width(sideBarWidth)
                    .padding(8.dp)
            )
            val currentConfigurables by settingsComponent.configurables.collectAsState()
            Handle(
                Modifier.width(5.dp).fillMaxHeight(),
                orientation = Orientation.Horizontal
            ) {
                sideBarWidth = (sideBarWidth + it).coerceIn(150.dp..300.dp)
            }
            AnimatedContent(currentConfigurables) { configurableGroups ->
                val scrollState = rememberScrollState()
                val scrollbarAdapter = rememberScrollbarAdapter(scrollState)
                val needScroll = scrollbarAdapter.needScroll()
                Row {
                    Column(
                        Modifier
                            .weight(1f)
                            .verticalScroll(scrollState)
                            .padding(
                                start = 8.dp,
                                end = if (needScroll) 0.dp else 8.dp,
                                top = 8.dp,
                                bottom = 8.dp,
                            ),
                        verticalArrangement = Arrangement.spacedBy(16.dp)
                    ) {
                        for (cfgGroup in configurableGroups) {
                            RenderConfigurableGroup(
                                cfgGroup,
                                Modifier,
                                itemPadding = PaddingValues(
                                    vertical = 8.dp,
                                    horizontal = 16.dp
                                )
                            )
                        }
                    }
                    if (needScroll) {
                        val scrollbarStyle = LocalMultiplatformScrollbarStyle.current
                        val expandedScrollbarStyle = remember(scrollbarStyle) {
                            scrollbarStyle.copy(
                                thickness = 10.dp,
                                thumbStyle = scrollbarStyle.thumbStyle.copy(
                                    shape = EndAlignedThumbShape(
                                        visualWidth = scrollbarStyle.thickness,
                                        endInset = 0.dp,
                                        cornerRadius = 4.dp,
                                    )
                                )
                            )
                        }
                        MultiplatformVerticalScrollbar(
                            adapter = scrollbarAdapter,
                            style = expandedScrollbarStyle,
                            modifier = Modifier
                                .padding(vertical = 8.dp)
                                .padding(end = 4.dp),
                        )
                    }
                }
            }

        }
    }
}

/**
 * Draws a rounded pill of [visualWidth] aligned near the end of a wider scrollbar hit box,
 * so the extra hit area extends inward between the content and the thumb.
 */
private class EndAlignedThumbShape(
    private val visualWidth: Dp,
    private val endInset: Dp,
    private val cornerRadius: Dp,
) : Shape {
    override fun createOutline(
        size: Size,
        layoutDirection: LayoutDirection,
        density: Density,
    ): Outline {
        val visualWidthPx = with(density) { visualWidth.toPx() }.coerceAtMost(size.width)
        val endInsetPx = with(density) { endInset.toPx() }.coerceAtMost((size.width - visualWidthPx).coerceAtLeast(0f))
        val right = size.width - endInsetPx
        val left = (right - visualWidthPx).coerceAtLeast(0f)
        val radiusPx = with(density) { cornerRadius.toPx() }
        return Outline.Rounded(
            RoundRect(
                left = left,
                top = 0f,
                right = right,
                bottom = size.height,
                cornerRadius = CornerRadius(radiusPx, radiusPx),
            )
        )
    }
}



