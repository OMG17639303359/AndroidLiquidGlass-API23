package com.kyant.backdrop.catalog

import android.graphics.BitmapFactory
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kyant.backdrop.backdrops.rememberCanvasBackdrop
import com.kyant.backdrop.catalog.components.LiquidToggle

@Composable
actual fun GlobalBackgroundSwitch(modifier: Modifier) {
    val context = LocalContext.current
    val isLightTheme = !isSystemInDarkTheme()
    // 打开全局同背景后主页会显示所选图片 + 暗色遮罩，文字统一用白色。
    val hasGlobalImage = GlobalBackgroundState.enabled && GlobalBackgroundState.painter != null
    val labelColor = if (hasGlobalImage) Color.White else if (isLightTheme) Color.Black else Color.White
    val pageBackground = if (isLightTheme) Color.White else Color.Black

    val pickMedia = rememberLauncherForActivityResult(
        ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null) {
            try {
                context.contentResolver.openInputStream(uri)?.use { inputStream ->
                    val imageBitmap = BitmapFactory.decodeStream(inputStream)?.asImageBitmap()
                    if (imageBitmap != null) {
                        GlobalBackgroundState.painter = BitmapPainter(imageBitmap)
                        GlobalBackgroundState.enabled = true
                        return@rememberLauncherForActivityResult
                    }
                }
            } catch (_: Exception) {
            }
        }
        // 取消选择：开关退回关闭状态，各页面恢复原来的背景。
        GlobalBackgroundState.enabled = false
    }

    Row(
        modifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8f.dp)
    ) {
        BasicText(
            "打开全局同背景",
            style = TextStyle(
                color = labelColor,
                fontSize = 14f.sp,
                fontWeight = FontWeight.Medium
            )
        )
        LiquidToggle(
            selected = { GlobalBackgroundState.enabled },
            onSelect = { on ->
                if (on) {
                    // 乐观打开：开关先切到开启态并弹出图片选择器；取消则在上面的回调里关回去。
                    GlobalBackgroundState.enabled = true
                    pickMedia.launch(
                        PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                    )
                } else {
                    GlobalBackgroundState.enabled = false
                }
            },
            backdrop = rememberCanvasBackdrop { drawRect(pageBackground) }
        )
    }
}
