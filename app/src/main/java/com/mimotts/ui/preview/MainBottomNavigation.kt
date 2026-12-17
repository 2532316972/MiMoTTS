package com.mimotts.ui.preview

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.MenuBook
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp

/**
 * 应用主底部导航栏
 *
 * @param selectedIndex 当前选中项索引，0=合成，1=实时，2=预制书
 * @param onItemSelected 点击导航项时的回调
 */
@Composable
internal fun MainBottomNavigation(
    selectedIndex: Int,
    onItemSelected: (Int) -> Unit = {},
    modifier: Modifier = Modifier
) {
    val items = listOf("合成", "实时", "预制书")
    val icons = listOf(
        Icons.Default.Mic,
        Icons.Default.Home,
        Icons.Default.MenuBook
    )
    // 容器色与高度都显式给：NavigationBar 默认「surface + 3dp tonal elevation」，高度叠加会把底栏
    // 染成比页面（#1A191A）和顶栏（#312F31）都偏蓝的一块灰。这里让它跟顶栏同色、不做高度叠加，
    // 深色下就是一条干净的深灰带，浅色下是纯白。
    NavigationBar(
        modifier = modifier,
        containerColor = MaterialTheme.colorScheme.surface,
        tonalElevation = 0.dp
    ) {
        items.forEachIndexed { index, label ->
            val selected = selectedIndex == index
            // 选中时图标弹一下：底栏平时只有 M3 指示条在动，太安静；
            // spring 回弹给一个明确的「选中了」反馈，再点已选中项也会轻轻跳一下。
            val iconScale by animateFloatAsState(
                targetValue = if (selected) 1.12f else 1f,
                animationSpec = spring(dampingRatio = 0.45f, stiffness = 700f),
                label = "bottomNavIconScale"
            )
            NavigationBarItem(
                icon = {
                    Icon(
                        icons[index],
                        contentDescription = label,
                        modifier = Modifier.graphicsLayer {
                            scaleX = iconScale
                            scaleY = iconScale
                        }
                    )
                },
                label = { Text(label) },
                selected = selected,
                onClick = { onItemSelected(index) }
            )
        }
    }
}
