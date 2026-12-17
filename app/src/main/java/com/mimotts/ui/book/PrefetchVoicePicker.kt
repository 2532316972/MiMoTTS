package com.mimotts.ui.book

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mimotts.data.VoiceItem
import com.mimotts.data.presetVoices
import com.mimotts.text.PrefetchText
import com.mimotts.ui.designsystem.cloneVoiceColor

/**
 * 「选择预制音色」弹窗的视觉组件：分组分段控件 + 音色行 + 空态。
 *
 * 单独成文件的原因：这段是全应用「音色」语言的展示面（身份色头像 + 主色环 + 实心勾，
 * 同预制书章节选择页的 VoiceCastTile），与预制书的任务列表/骨架无关，
 * 混在 PrefetchBookScreen 的 2000 行里会被淹没。
 *
 * 分组本身是用户明确要的（预置音色 / 克隆音色），这里只负责把它做得不像表单控件。
 */

/**
 * 音色分组分段控件：凹槽轨道 + 滑块。
 *
 * 刻意不用 Material3 的 TabRow——它的指示器只有一条下划线，放进弹窗像「表单控件」；
 * 分段控件的「选中项整块浮起」能一眼看出两组互斥，也贴合底部音色栏的圆角语言。
 */
@Composable
internal fun VoiceGroupSegmented(
    selected: VoiceGroupTab,
    onSelect: (VoiceGroupTab) -> Unit,
    modifier: Modifier = Modifier,
) {
    val tabs = VoiceGroupTab.values()
    val slide by animateFloatAsState(
        targetValue = tabs.indexOf(selected).toFloat(),
        animationSpec = tween(durationMillis = 220, easing = FastOutSlowInEasing),
        label = "voiceGroupSlide",
    )
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(42.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f)),
    ) {
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .padding(4.dp),
        ) {
            // 滑块宽度 = 1/n，位置 = 段宽 × 选中下标（动画量在 px 之下用 Dp 直接推）
            val segmentWidth = maxWidth / tabs.size
            Box(
                modifier = Modifier
                    .offset(x = segmentWidth * slide)
                    .width(segmentWidth)
                    .fillMaxHeight()
                    .background(MaterialTheme.colorScheme.surface, RoundedCornerShape(9.dp)),
            )
            Row(modifier = Modifier.fillMaxSize().selectableGroup()) {
                tabs.forEach { tab ->
                    val isSelected = tab == selected
                    val textColor by animateColorAsState(
                        targetValue = if (isSelected) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                        animationSpec = tween(durationMillis = 220),
                        label = "voiceGroupText",
                    )
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                            .clip(RoundedCornerShape(9.dp))
                            .selectable(
                                selected = isSelected,
                                role = Role.RadioButton,
                                onClick = { onSelect(tab) },
                            ),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = tab.title,
                            fontSize = 13.sp,
                            fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
                            color = textColor,
                            maxLines = 1,
                        )
                    }
                }
            }
        }
    }
}

/**
 * 音色行：身份色头像 + 名称/副标题，选中态 = 主色环 + 主色淡底 + 实心勾。
 *
 * 单选语义交给 [selectable]（Role.RadioButton），与设置页克隆库一致；
 * [preset] 非空表示这是预置音色（头像字与身份色取音色目录的固定搭配），克隆走 id 派生色。
 */
@Composable
internal fun VoicePickerRow(
    option: VoiceOption,
    preset: VoiceItem?,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    val containerColor by animateColorAsState(
        targetValue = if (selected) scheme.primary.copy(alpha = 0.08f) else Color.Transparent,
        animationSpec = tween(durationMillis = 200),
        label = "voiceRowContainer",
    )
    val nameColor by animateColorAsState(
        targetValue = if (selected) scheme.primary else scheme.onSurface,
        animationSpec = tween(durationMillis = 200),
        label = "voiceRowName",
    )
    val (avatarText, avatarColor) = avatarOf(option, preset)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(containerColor)
            .selectable(selected = selected, role = Role.RadioButton, onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        VoiceAvatar(text = avatarText, color = avatarColor, selected = selected)
        Column(modifier = Modifier.weight(1f)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    text = option.name,
                    fontSize = 14.sp,
                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                    color = nameColor,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    // fill = false：先给右侧徽标留位，长名字自己省略号收尾
                    modifier = Modifier.weight(1f, fill = false),
                )
                if (option.id == PREFETCH_DEFAULT_VOICE_ID) {
                    // 解释「为什么默认勾的是它」——只影响初始勾选，不写盘
                    Surface(
                        shape = RoundedCornerShape(4.dp),
                        color = scheme.primary.copy(alpha = 0.10f),
                    ) {
                        Text(
                            text = PrefetchText.voiceDefaultBadge,
                            fontSize = 9.sp,
                            fontWeight = FontWeight.Medium,
                            color = scheme.primary,
                            modifier = Modifier.padding(horizontal = 4.dp, vertical = 1.dp),
                        )
                    }
                }
            }
            Text(
                text = option.subtitle,
                fontSize = 11.sp,
                color = scheme.onSurfaceVariant,
                maxLines = 1,
            )
        }
        // 勾与占位同宽，选中/未选中都不让文字左右跳
        if (selected) {
            Box(
                modifier = Modifier
                    .size(20.dp)
                    .background(scheme.primary, CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.Default.Check,
                    contentDescription = PrefetchText.cdVoiceSelected,
                    tint = Color.White,
                    modifier = Modifier.size(12.dp),
                )
            }
        } else {
            Spacer(modifier = Modifier.width(20.dp))
        }
    }
}

/**
 * 音色头像：身份色圆 + 白色首字；选中时补一圈主色环。
 *
 * 环与头像之间留 3dp 背景色间隔，避免环与头像色粘连（同设置页 VoiceCastTile 的画法）。
 */
@Composable
private fun VoiceAvatar(text: String, color: Color, selected: Boolean) {
    val ringColor by animateColorAsState(
        targetValue = if (selected) MaterialTheme.colorScheme.primary else Color.Transparent,
        animationSpec = tween(durationMillis = 200),
        label = "voiceAvatarRing",
    )
    Box(
        modifier = Modifier
            .size(38.dp)
            .border(2.dp, ringColor, CircleShape)
            .padding(3.dp)
            .background(color, CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = text,
            color = Color.White,
            fontSize = 15.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
        )
    }
}

/** 空态：图标 + 一句能照做的指引（只留一行灰字会显得像出错） */
@Composable
internal fun VoiceGroupEmpty(tab: VoiceGroupTab, modifier: Modifier = Modifier) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(vertical = 22.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Box(
            modifier = Modifier
                .size(40.dp)
                .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f), CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = Icons.Default.Mic,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
                modifier = Modifier.size(19.dp),
            )
        }
        Text(
            text = PrefetchText.voiceEmptyInGroup(tab.title),
            fontSize = 13.sp,
            fontWeight = FontWeight.Medium,
            color = MaterialTheme.colorScheme.onSurface,
        )
        Text(
            text = PrefetchText.voiceEmptyHint,
            fontSize = 11.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
    }
}

/** 头像字与身份色：预置取音色目录里的固定搭配，克隆按 id 生成确定性色相（同 id 恒同色） */
private fun avatarOf(option: VoiceOption, preset: VoiceItem?): Pair<String, Color> {
    val text = preset?.avatarText ?: option.name.firstOrNull()?.toString() ?: PrefetchText.voiceAvatarFallback
    val color = preset?.avatarColor ?: cloneVoiceColor(option.id)
    return text to color
}
