package com.kyant.backdrop.catalog

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier

/**
 * 主页右上角的「打开全局同背景」液态玻璃开关。
 * Android 端有实际实现（打开后弹出系统图片选择器）；其它平台为占位实现。
 */
@Composable
expect fun GlobalBackgroundSwitch(modifier: Modifier = Modifier)
