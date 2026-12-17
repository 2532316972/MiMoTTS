package com.mimotts.service

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mimotts.core.LogEntry
import com.mimotts.core.LogManager
import com.mimotts.text.CommonText
import com.mimotts.text.ServiceText
import com.mimotts.ui.log.filterDebugLogs

@Composable
internal fun LogFloatWindowContent(
    onClose: () -> Unit,
    onMove: (Int, Int) -> Unit
) {
    val logs by LogManager.logs.collectAsState()
    val debugLogs = remember(logs) { filterDebugLogs(logs) }
    val listState = rememberLazyListState()
    var isMinimized by remember { mutableStateOf(false) }

    LaunchedEffect(debugLogs.size) {
        if (debugLogs.isNotEmpty() && !isMinimized) {
            listState.animateScrollToItem(debugLogs.lastIndex.coerceAtLeast(0))
        }
    }

    if (isMinimized) {
        FloatBall(
            count = debugLogs.size,
            onMove = onMove,
            onExpand = { isMinimized = false }
        )
    } else {
        FloatPanel(
            debugLogs = debugLogs,
            listState = listState,
            onMove = onMove,
            onMinimize = { isMinimized = true },
            onClose = onClose
        )
    }
}

@Composable
private fun FloatBall(
    count: Int,
    onMove: (Int, Int) -> Unit,
    onExpand: () -> Unit
) {
    Box(
        modifier = Modifier
            .padding(8.dp)
            .size(40.dp)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onExpand
            )
            .pointerInput(Unit) {
                detectDragGestures { change, dragAmount ->
                    change.consume()
                    onMove(dragAmount.x.toInt(), dragAmount.y.toInt())
                }
            }
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .clip(CircleShape)
                .background(Color.Black.copy(alpha = 0.85f)),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = count.toString(),
                color = Color.White,
                fontSize = 14.sp,
                fontWeight = FontWeight.Bold,
                fontFamily = FontFamily.Monospace
            )
        }
    }
}

@Composable
private fun FloatPanel(
    debugLogs: List<LogEntry>,
    listState: androidx.compose.foundation.lazy.LazyListState,
    onMove: (Int, Int) -> Unit,
    onMinimize: () -> Unit,
    onClose: () -> Unit
) {
    var isDragging by remember { mutableStateOf(false) }
    var totalDrag by remember { mutableStateOf(Offset.Zero) }

    val dragModifier = Modifier.pointerInput(Unit) {
        detectDragGestures(
            onDragStart = {
                isDragging = false
                totalDrag = Offset.Zero
            },
            onDrag = { change, dragAmount ->
                change.consume()
                totalDrag += dragAmount
                if (totalDrag.getDistance() > 10f) {
                    isDragging = true
                }
                onMove(dragAmount.x.toInt(), dragAmount.y.toInt())
            },
            onDragEnd = {
                isDragging = false
            }
        )
    }

    Box(
        modifier = Modifier
            .padding(8.dp)
            .width(260.dp)
            .height(340.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(Color.Black.copy(alpha = 0.85f))
    ) {
        Column(
            modifier = Modifier.padding(8.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = ServiceText.debugLogTitle(debugLogs.size),
                    modifier = Modifier
                        .weight(1f)
                        .then(dragModifier)
                        .padding(end = 4.dp),
                    color = Color.White,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                    fontFamily = FontFamily.Monospace
                )
                Row {
                    IconButton(
                        onClick = onMinimize,
                        modifier = Modifier.size(28.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.KeyboardArrowUp,
                            contentDescription = ServiceText.minimize,
                            tint = Color.White,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                    IconButton(
                        onClick = onClose,
                        modifier = Modifier.size(28.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Close,
                            contentDescription = CommonText.close,
                            tint = Color.White,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }

            LazyColumn(
                state = listState,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(240.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                items(debugLogs) { log ->
                    FloatLogItem(log = log)
                }
            }
        }
    }
}

@Composable
private fun FloatLogItem(log: LogEntry) {
    val levelColor = when (log.level) {
        "E" -> Color(0xFFFCA5A5)
        "W" -> Color(0xFFFCD34D)
        "I" -> Color(0xFF93C5FD)
        "D" -> Color(0xFFD1D5DB)
        else -> Color.White
    }

    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = log.timestamp,
                color = Color.Gray,
                fontSize = 9.sp,
                fontFamily = FontFamily.Monospace
            )
            Text(
                text = log.level,
                color = levelColor,
                fontSize = 9.sp,
                fontWeight = FontWeight.Bold,
                fontFamily = FontFamily.Monospace
            )
            Text(
                text = log.tag,
                color = Color(0xFF93C5FD),
                fontSize = 9.sp,
                fontFamily = FontFamily.Monospace,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            // 与日志页 LogItem 同款：折叠后显示重复次数
            if (log.repeatCount > 1) {
                Text(
                    text = "×${log.repeatCount}",
                    color = Color(0xFF93C5FD),
                    fontSize = 9.sp,
                    fontWeight = FontWeight.Bold,
                    fontFamily = FontFamily.Monospace
                )
            }
        }
        Text(
            text = log.message,
            color = Color.White,
            fontSize = 10.sp,
            fontFamily = FontFamily.Monospace,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis
        )
    }
}
