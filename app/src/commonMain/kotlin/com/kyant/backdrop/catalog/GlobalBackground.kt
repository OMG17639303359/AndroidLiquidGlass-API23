package com.kyant.backdrop.catalog

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.painter.Painter

/**
 * 【全局同背景】全应用共享的背景状态。
 *
 * 在主页面右上角打开「打开全局同背景」开关并选好图片后：
 * - enabled = true 且 painter != null；
 * - 所有用 BackdropDemoScaffold 的演示页（以及主页本身）都用这张图片作为背景，
 *   覆盖各页面原本自己的壁纸 / 单页「Pick an image」选择结果；
 * - 关闭开关后各页面恢复原来的壁纸 / 单页选择，互不影响。
 *
 * 放在 object 里保证跨页面导航（Home -> Buttons -> 返回 Home ...）不丢失。
 */
object GlobalBackgroundState {
    var enabled by mutableStateOf(false)
    var painter: Painter? by mutableStateOf(null)
}
