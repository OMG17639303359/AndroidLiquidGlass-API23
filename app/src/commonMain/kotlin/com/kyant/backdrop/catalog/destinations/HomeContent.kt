package com.kyant.backdrop.catalog.destinations

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.displayCutoutPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kyant.backdrop.catalog.CatalogDestination
import com.kyant.backdrop.catalog.GlobalBackgroundState
import com.kyant.backdrop.catalog.GlobalBackgroundSwitch

@Composable
fun HomeContent(onNavigate: (CatalogDestination) -> Unit) {
    val isLightTheme = !isSystemInDarkTheme()
    val globalPainter = if (GlobalBackgroundState.enabled) GlobalBackgroundState.painter else null
    val contentColor = if (globalPainter != null) {
        Color.White
    } else {
        if (isLightTheme) Color.Black else Color.White
    }

    Box(Modifier.fillMaxSize()) {
        // 【全局同背景】开启后主页也显示所选图片，并加一层暗色遮罩保证文字可读。
        if (globalPainter != null) {
            Image(
                painter = globalPainter,
                contentDescription = null,
                modifier = Modifier.fillMaxSize(),
                contentScale = ContentScale.Crop
            )
            Box(
                Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.35f))
            )
        }

        Column(
            Modifier
                .verticalScroll(rememberScrollState())
                .systemBarsPadding()
                .displayCutoutPadding()
                .fillMaxSize(),
            verticalArrangement = Arrangement.spacedBy(16f.dp)
        ) {
            // 【主页面右上角】「打开全局同背景」液态玻璃开关。
            Box(
                Modifier
                    .fillMaxWidth()
                    .padding(start = 16f.dp, end = 16f.dp, top = 12f.dp),
                contentAlignment = Alignment.CenterEnd
            ) {
                GlobalBackgroundSwitch()
            }

            BasicText(
                "Backdrop Catalog",
                Modifier.padding(16f.dp, 8f.dp, 16f.dp, 16f.dp),
                style = TextStyle(contentColor, 28f.sp, FontWeight.Medium)
            )

            Column {
                Subtitle("Liquid glass components")
                ListItem({ onNavigate(CatalogDestination.Buttons) }, "Buttons", contentColor)
                ListItem({ onNavigate(CatalogDestination.Toggle) }, "Toggle", contentColor)
                ListItem({ onNavigate(CatalogDestination.Slider) }, "Slider", contentColor)
                ListItem({ onNavigate(CatalogDestination.BottomTabs) }, "Bottom tabs", contentColor)
                ListItem({ onNavigate(CatalogDestination.Dialog) }, "Dialog", contentColor)

                Subtitle("System UIs")
                ListItem({ onNavigate(CatalogDestination.LockScreen) }, "Lock screen (SDF texture)", contentColor)
                ListItem({ onNavigate(CatalogDestination.ControlCenter) }, "Control center", contentColor)
                ListItem({ onNavigate(CatalogDestination.Magnifier) }, "Magnifier", contentColor)

                Subtitle("Experiments")
                ListItem({ onNavigate(CatalogDestination.GlassPlayground) }, "Glass playground", contentColor)
                ListItem(
                    { onNavigate(CatalogDestination.AdaptiveLuminanceGlass) },
                    "Adaptive luminance glass",
                    contentColor
                )
                ListItem({ onNavigate(CatalogDestination.ProgressiveBlur) }, "Progressive blur", contentColor)
                ListItem({ onNavigate(CatalogDestination.ScrollContainer) }, "Scroll container", contentColor)
                ListItem(
                    { onNavigate(CatalogDestination.LazyScrollContainer) },
                    "Lazy scroll container",
                    contentColor
                )
            }
        }
    }
}

@Composable
private fun Subtitle(label: String) {
    BasicText(
        label,
        Modifier
            .padding(16f.dp, 24f.dp, 16f.dp, 8f.dp)
            .fillMaxWidth(),
        style = TextStyle(Color(0xFF0088FF), 15f.sp, FontWeight.Medium)
    )
}

@Composable
private fun ListItem(
    onClick: () -> Unit,
    label: String,
    contentColor: Color
) {
    BasicText(
        label,
        Modifier
            .clickable(onClick = onClick)
            .padding(16f.dp)
            .fillMaxWidth(),
        style = TextStyle(contentColor, 17f.sp)
    )
}
