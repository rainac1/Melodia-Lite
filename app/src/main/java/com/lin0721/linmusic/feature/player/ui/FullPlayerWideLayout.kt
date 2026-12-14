package com.lin0721.linmusic.feature.player.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.lerp
import com.lin0721.linmusic.core.ui.theme.MelodiaSpacing

private val LeftColumnMaxWidth = 420.dp
private val LeftColumnPreferredMinWidth = 336.dp
private val LeftColumnStartPadding = 48.dp
private val LeftColumnCompactStartPadding = 16.dp
private val ColumnGap = 56.dp
private val CompactColumnGap = 24.dp
private val WideCompactThreshold = 760.dp
private val WideComfortableThreshold = 1020.dp
private val RightColumnEndPadding = 24.dp
private const val DEFAULT_LEFT_FRACTION = 0.4f
private const val MAX_ADAPTIVE_LEFT_FRACTION = 0.48f

internal data class WideLayoutMetrics(
    val leftFraction: Float,
    val leftStartPadding: Dp,
    val columnGap: Dp
)

// 中等宽屏窗口下收窄外留白并适度提高左栏占比，确保播控行有足够展示空间；大屏维持原比例
internal fun calculateWideLayoutMetrics(
    totalWidth: Dp,
    requestedLeftFraction: Float?
): WideLayoutMetrics {
    val progress = ((totalWidth - WideCompactThreshold) / (WideComfortableThreshold - WideCompactThreshold))
        .coerceIn(0f, 1f)
    val startPadding = lerp(LeftColumnCompactStartPadding, LeftColumnStartPadding, progress)
    val columnGap = lerp(CompactColumnGap, ColumnGap, progress)
    if (requestedLeftFraction != null) {
        return WideLayoutMetrics(
            leftFraction = requestedLeftFraction.coerceIn(0.1f, 0.9f),
            leftStartPadding = startPadding,
            columnGap = columnGap
        )
    }
    val availableWidth = (totalWidth - columnGap).coerceAtLeast(0.dp)
    val neededFraction = if (availableWidth > 0.dp) {
        (LeftColumnPreferredMinWidth + startPadding) / availableWidth
    } else {
        DEFAULT_LEFT_FRACTION
    }
    val leftFraction = neededFraction.coerceIn(DEFAULT_LEFT_FRACTION, MAX_ADAPTIVE_LEFT_FRACTION)
    return WideLayoutMetrics(
        leftFraction = leftFraction,
        leftStartPadding = startPadding,
        columnGap = columnGap
    )
}

// 平板横屏全屏播放器：左栏封面与播放控件固定不动；右栏只承载信息卡片。
@Composable
fun FullPlayerWideLayout(
    sourceBar: @Composable (Modifier) -> Unit,
    cover: @Composable (Modifier) -> Unit,
    playbackControls: @Composable ColumnScope.() -> Unit,
    infoCards: LazyListScope.() -> Unit,
    modifier: Modifier = Modifier,
    // 插件布局：替换左栏的封面与播放控件，leftFraction 为左栏宽度占比
    pluginLeftColumn: (@Composable () -> Unit)? = null,
    leftFraction: Float? = null,
    // 插件去掉宿主顶栏时为假；overlay 在整页左上角补收起按钮等
    showSourceBar: Boolean = true,
    overlay: (@Composable BoxScope.() -> Unit)? = null,
    showCards: Boolean = true
) {
    Box(modifier = modifier.fillMaxSize()) {
    Column(modifier = Modifier.fillMaxSize()) {
        if (showSourceBar) sourceBar(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = MelodiaSpacing.lg)
                .padding(top = MelodiaSpacing.md)
        )
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .padding(top = MelodiaSpacing.sm, bottom = MelodiaSpacing.md)
        ) {
            val layoutMetrics = calculateWideLayoutMetrics(maxWidth, leftFraction)
            Row(modifier = Modifier.fillMaxSize()) {
                Box(
                    modifier = Modifier
                        .weight(layoutMetrics.leftFraction)
                        .fillMaxHeight()
                        .padding(start = layoutMetrics.leftStartPadding),
                    contentAlignment = Alignment.Center
                ) {
                    if (pluginLeftColumn != null) {
                        Box(modifier = Modifier.widthIn(max = LeftColumnMaxWidth).fillMaxSize()) {
                            pluginLeftColumn()
                        }
                    } else {
                        Column(
                            modifier = Modifier
                                .widthIn(max = LeftColumnMaxWidth)
                                .fillMaxSize(),
                            verticalArrangement = Arrangement.Center
                        ) {
                            // 封面取栏宽与扣掉控件后剩余高度中较小者，控件区始终完整可见
                            Box(
                                modifier = Modifier
                                    .weight(1f, fill = false)
                                    .fillMaxWidth(),
                                contentAlignment = Alignment.Center
                            ) {
                                cover(Modifier.aspectRatio(1f, matchHeightConstraintsFirst = true))
                            }
                            Spacer(modifier = Modifier.height(MelodiaSpacing.md))
                            playbackControls()
                        }
                    }
                }
                Spacer(modifier = Modifier.width(layoutMetrics.columnGap))
                LazyColumn(
                    state = rememberLazyListState(),
                    modifier = Modifier
                        .weight(1f - layoutMetrics.leftFraction)
                        .fillMaxHeight()
                        .padding(end = RightColumnEndPadding)
                ) {
                    if (showCards) {
                        infoCards()
                        item(key = "wide_bottom_spacer") {
                            Spacer(modifier = Modifier.height(MelodiaSpacing.lg))
                        }
                    }
                }
            }
        }
    }
    overlay?.invoke(this)
    }
}
