package com.kyant.backdrop.catalog.destinations

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kyant.backdrop.backdrops.layerBackdrop
import com.kyant.backdrop.backdrops.rememberCombinedBackdrop
import com.kyant.backdrop.backdrops.rememberLayerBackdrop
import com.kyant.backdrop.catalog.BackdropDemoScaffold
import com.kyant.backdrop.catalog.utils.LoremIpsum
import com.kyant.backdrop.drawBackdrop
import com.kyant.backdrop.effects.blur
import com.kyant.backdrop.effects.lens
import com.kyant.backdrop.effects.vibrancy
import com.kyant.backdrop.shadow.InnerShadow
import com.kyant.shapes.Capsule
import com.kyant.shapes.RoundedRectangle
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.roundToInt

/*
 * ============================================================================
 * 【特标 · 重要】本页面彻底禁用了 Android 原生放大镜 / 原生选区工具条 / 选区手柄
 * ----------------------------------------------------------------------------
 * 说明（源码级「修改 API 不让安卓原生放大镜在软件中出现」的实现方式）：
 *
 * 1. 安卓原生放大镜（android.widget.Magnifier）和原生蓝色浮动工具条（ActionMode）、
 *    水滴状选区手柄，都是 Compose 的 BasicTextField 内部选区管理器（TextFieldSelectionManager）
 *    在「触摸事件落到文本框上」时创建的，系统并没有提供可以关闭它们的公开 API / Flag。
 *
 * 2. 所以本页不再把 BasicTextField 当作可见的文本编辑器，而是拆成两层：
 *    - 屏幕上的文字是一块纯 BasicText（只读、不接任何选区/手势 API）。它的触摸手势全部由
 *      本页自己的 pointerInput 处理（单击定位光标、双击选词、长按选词并拖动扩选）。
 *    - 另外放一个 1dp 大小、alpha=0、并偏移到屏幕外的隐藏 BasicTextField
 *      （见下方 HiddenImeTextField），它只负责一件事：接收输入法（软键盘）的文本输入。
 *      因为它被放在屏幕外且完全透明，用户的触摸永远不会落到它身上，它的选区管理器
 *      永远处于空闲状态 —— 于是安卓原生放大镜、原生 ActionMode 蓝条、原生选区手柄
 *      在本软件里从根源上不可能出现（禁用它，而不是去遮它）。
 *
 * 3. 取而代之的是全部自绘的同类控件：
 *    - 蓝色胶囊光标（可拖动，按字符边界移动，带自绘液态玻璃放大镜）；
 *    - 自绘选区高亮（TextLayoutResult.getPathForRange）；
 *    - 自绘透明液态玻璃胶囊工具条（剪切 / 复制 / 粘贴 / 全选），读写剪贴板走
 *      LocalClipboardManager（ClipboardManager API）。
 * ============================================================================
 */

private class MenuAction(val label: String, val onClick: () -> Unit)

@Composable
fun MagnifierContent() {
    val isLightTheme = !isSystemInDarkTheme()
    val contentColor = if (isLightTheme) Color.Black else Color.White
    val accentColor =
        if (isLightTheme) Color(0xFF0088FF)
        else Color(0xFF0091FF)
    val backgroundColor =
        if (isLightTheme) Color(0xFFFFFFFF)
        else Color(0xFF121212)
    val clipboard = LocalClipboardManager.current

    BackdropDemoScaffold { backdrop ->
        val contentBackdrop = rememberLayerBackdrop()
        val cursorBackdrop = rememberLayerBackdrop()
        // 【选区工具条】液态玻璃工具条的“背后”：壁纸 + 文本卡片（含文字/选区高亮）。
        // 工具条悬浮在卡片之上，所以用 combined backdrop 采样它下面真正的画面。
        val toolbarBackdrop = rememberCombinedBackdrop(backdrop, contentBackdrop)
        val density = LocalDensity.current

        // Single source of truth for the editable text, caret and selection.
        var textFieldValue by remember {
            mutableStateOf(TextFieldValue(text = LoremIpsum, selection = TextRange(0)))
        }
        var layoutResult by remember { mutableStateOf<TextLayoutResult?>(null) }
        var isFocused by remember { mutableStateOf(false) }

        // Coordinates used to place the caret / magnifier in the page coordinate space.
        var boxCoords by remember { mutableStateOf<LayoutCoordinates?>(null) }
        var textCoords by remember { mutableStateOf<LayoutCoordinates?>(null) }
        var boxSize by remember { mutableStateOf(IntSize.Zero) }
        var textOriginInBox by remember { mutableStateOf(Offset.Zero) }
        var textRootInRoot by remember { mutableStateOf(Offset.Zero) }
        var textSize by remember { mutableStateOf(IntSize.Zero) }

        // Coordinates of the draggable caret capsule itself. This is the node that receives the
        // drag gesture, so its local coordinates must be converted through its OWN LayoutCoordinates
        // (using the root Box's coordinates here was the cause of the jumpy / unresponsive caret).
        var capsuleCoords by remember { mutableStateOf<LayoutCoordinates?>(null) }

        val focusRequester = remember { FocusRequester() }

        // Magnifier is only shown while the user is holding / dragging on the text (long press
        // selection, caret scrub), and disappears as soon as the finger is lifted or while typing.
        var touchingCard by remember { mutableStateOf(false) }
        var holdingCard by remember { mutableStateOf(false) }
        var isDraggingCaret by remember { mutableStateOf(false) }
        LaunchedEffect(touchingCard) {
            if (touchingCard) {
                delay(130)
                holdingCard = true
            } else {
                holdingCard = false
            }
        }

        // Custom selection state. showMenu controls the self-drawn toolbar; dragCursorIndex is the
        // moving end of a long-press selection so the magnifier can follow the finger.
        var showMenu by remember { mutableStateOf(false) }
        var dragCursorIndex by remember { mutableStateOf<Int?>(null) }

        fun refreshOrigins() {
            val box = boxCoords
            val text = textCoords
            if (box != null && text != null && box.isAttached && text.isAttached) {
                textOriginInBox = box.localPositionOf(text, Offset.Zero)
                textRootInRoot = text.positionInRoot()
                textSize = text.size
            }
        }

        val text = textFieldValue.text
        val selection = textFieldValue.selection
        val selMin = minOf(selection.start, selection.end)
        val selMax = maxOf(selection.start, selection.end)
        val hasSelection = selMax > selMin

        val cursorIndexClamped = (dragCursorIndex ?: selection.end)
            .coerceIn(0, text.length)
        val cursorRect = remember(layoutResult, cursorIndexClamped, text) {
            val layout = layoutResult
            if (layout == null) {
                null
            } else {
                val offset = cursorIndexClamped.coerceIn(0, layout.layoutInput.text.length)
                layout.getCursorRect(offset)
            }
        }

        // During a selection drag the active end still shows the capsule so it is visible in the
        // magnifier; with a finished range selection the capsule is hidden like before.
        val showCaret = cursorRect != null &&
            (selection.collapsed || !isFocused || dragCursorIndex != null)
        val showMagnifier = cursorRect != null && (holdingCard || isDraggingCaret)

        val cursorTouchHalfPx = with(density) { 14.dp.toPx() }
        val fallbackCursorHeightPx = with(density) { 24.dp.toPx() }
        val cursorHeightPx = cursorRect?.height?.takeIf { it > 0f } ?: fallbackCursorHeightPx
        val cursorCenterX = textOriginInBox.x + (cursorRect?.let { it.left + it.width * 0.5f } ?: 0f)
        val cursorTop = textOriginInBox.y + (cursorRect?.top ?: 0f)
        val cursorTopLeft = Offset(cursorCenterX - cursorTouchHalfPx, cursorTop)
        val cursorTouchWidthDp = with(density) { (cursorTouchHalfPx * 2f).toDp() }
        val cursorHeightDp = with(density) { cursorHeightPx.toDp() }

        // Magnifier floats 80dp above the caret and is clamped to stay on screen.
        val halfMagW = with(density) { 64.dp.toPx() }
        val magOffsetY = with(density) { 128.dp.toPx() } // 48dp (half magnifier height) + 80dp
        val magMarginPx = with(density) { 8.dp.toPx() }
        val magWidthPx = with(density) { 128.dp.toPx() }
        val magHeightPx = with(density) { 96.dp.toPx() }
        val magTopLeft =
            if (boxSize.width > 0 && boxSize.height > 0) {
                Offset(
                    (cursorCenterX - halfMagW).coerceIn(magMarginPx, (boxSize.width - magWidthPx - magMarginPx).coerceAtLeast(magMarginPx)),
                    (cursorTop + cursorHeightPx * 0.5f - magOffsetY).coerceIn(magMarginPx, (boxSize.height - magHeightPx - magMarginPx).coerceAtLeast(magMarginPx))
                )
            } else {
                Offset.Zero
            }

        // Latest values for the pointer input coroutines.
        val latestLayout = rememberUpdatedState(layoutResult)
        val latestValue = rememberUpdatedState(textFieldValue)
        val latestTextRoot = rememberUpdatedState(textRootInRoot)

        fun moveCaretToRoot(rootPos: Offset) {
            val layout = latestLayout.value ?: return
            val local = rootPos - latestTextRoot.value
            val value = latestValue.value
            val offset = layout.getOffsetForPosition(local).coerceIn(0, value.text.length)
            if (value.selection != TextRange(offset)) {
                textFieldValue = value.copy(selection = TextRange(offset))
            }
        }

        // Text shown on screen, with the IME composing region (e.g. pinyin) underlined.
        val displayText = remember(text, textFieldValue.composition) {
            val composition = textFieldValue.composition
            if (composition != null &&
                !composition.collapsed &&
                composition.start >= 0 &&
                composition.end <= text.length
            ) {
                buildAnnotatedString {
                    append(text)
                    addStyle(
                        SpanStyle(
                            color = accentColor,
                            textDecoration = TextDecoration.Underline
                        ),
                        composition.start,
                        composition.end
                    )
                }
            } else {
                AnnotatedString(text)
            }
        }

        Box(
            Modifier
                .fillMaxSize()
                .onGloballyPositioned {
                    boxCoords = it
                    boxSize = it.size
                    refreshOrigins()
                }
                .pointerInput(Unit) {
                    // Tracks finger down on the text area to drive the magnifier visibility only.
                    val textMargin = 20.dp.toPx()
                    var pressActive = false
                    awaitPointerEventScope {
                        while (true) {
                            val event = awaitPointerEvent(PointerEventPass.Initial)
                            val pressedAny = event.changes.any { it.pressed }
                            if (pressedAny) {
                                if (!pressActive) {
                                    val down = event.changes.firstOrNull { it.pressed }?.position ?: Offset.Zero
                                    val inside = textSize.width > 0 &&
                                        down.x >= textRootInRoot.x - textMargin &&
                                        down.x <= textRootInRoot.x + textSize.width + textMargin &&
                                        down.y >= textRootInRoot.y - textMargin &&
                                        down.y <= textRootInRoot.y + textSize.height + textMargin
                                    if (inside) {
                                        pressActive = true
                                        touchingCard = true
                                    }
                                }
                            } else if (pressActive) {
                                pressActive = false
                                touchingCard = false
                            }
                        }
                    }
                }
        ) {
            // ================================================================
            // 【特标】隐藏的输入法接收器（见文件顶部说明）
            // 1dp、完全透明、位于屏幕左上方以外的空白区域：只接收软键盘输入，
            // 用户的触摸永远不会落在这里 —— 原生放大镜 / 原生工具条因此不会出现。
            // ================================================================
            BasicTextField(
                value = textFieldValue,
                onValueChange = { newValue ->
                    textFieldValue = newValue
                    dragCursorIndex = null
                    showMenu = false
                },
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .offset(x = (-100).dp, y = (-100).dp)
                    .size(1.dp)
                    .alpha(0f)
                    .focusRequester(focusRequester)
                    .onFocusChanged { isFocused = it.isFocused },
                textStyle = TextStyle(fontSize = 1f.sp),
                cursorBrush = SolidColor(Color.Transparent)
            )

            // Visible text card. The visible text is a plain, non-interactive BasicText: all touch
            // handling is implemented by this page below, so Compose's native selection manager
            // (and its magnifier / toolbar / handles) is never involved.
            Box(
                Modifier
                    .align(Alignment.Center)
                    .padding(24f.dp)
                    .layerBackdrop(contentBackdrop)
                    .clip(RoundedRectangle(32f.dp))
                    .background(backgroundColor.copy(alpha = 0.9f))
                    .padding(24f.dp)
            ) {
                BasicText(
                    text = displayText,
                    modifier = Modifier
                        .onGloballyPositioned {
                            textCoords = it
                            refreshOrigins()
                        }
                        .drawBehind {
                            // Self-drawn selection highlight (replaces Compose's selection drawing).
                            val layout = layoutResult
                            val sel = textFieldValue.selection
                            val s = minOf(sel.start, sel.end).coerceIn(0, layout?.layoutInput?.text?.length ?: 0)
                            val e = maxOf(sel.start, sel.end).coerceIn(0, layout?.layoutInput?.text?.length ?: 0)
                            if (layout != null && e > s) {
                                drawPath(
                                    layout.getPathForRange(s, e),
                                    color = accentColor.copy(alpha = 0.35f)
                                )
                            }
                        }
                        .pointerInput(Unit) {
                            // Self-managed gestures: tap = place caret, double tap = select word,
                            // long press + drag = select word and extend selection.
                            var wordStart = 0
                            var wordEnd = 0
                            var dragAnchor = -1
                            var lastTapUptime = 0L
                            var lastTapPos = Offset.Zero

                            awaitEachGesture {
                                val down = awaitFirstDown(requireUnconsumed = false)
                                val downPos = down.position

                                val released = withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis) {
                                    var upChange: androidx.compose.ui.input.pointer.PointerInputChange? = null
                                    var stillDown = true
                                    while (stillDown) {
                                        val event = awaitPointerEvent()
                                        val change = event.changes.firstOrNull { it.id == down.id }
                                        if (change == null || !change.pressed) {
                                            upChange = change
                                            stillDown = false
                                        }
                                    }
                                    upChange
                                }

                                if (released != null) {
                                    // ---- Tap / double tap ----
                                    focusRequester.requestFocus()
                                    val now = System.currentTimeMillis()
                                    val isDoubleTap = now - lastTapUptime in 1..viewConfiguration.doubleTapTimeoutMillis &&
                                        (downPos - lastTapPos).getDistance() < viewConfiguration.touchSlop * 4f
                                    val layout = layoutResult
                                    if (layout != null) {
                                        val offset = layout.getOffsetForPosition(downPos)
                                        if (isDoubleTap) {
                                            lastTapUptime = 0L
                                            val word = layout.getWordBoundary(offset)
                                            if (word.start < word.end) {
                                                dragCursorIndex = null
                                                textFieldValue = textFieldValue.copy(selection = word)
                                                showMenu = true
                                            } else {
                                                dragCursorIndex = null
                                                textFieldValue = textFieldValue.copy(selection = TextRange(offset))
                                                showMenu = false
                                            }
                                        } else {
                                            lastTapUptime = now
                                            lastTapPos = downPos
                                            dragCursorIndex = null
                                            textFieldValue = textFieldValue.copy(selection = TextRange(offset))
                                            showMenu = false
                                        }
                                    }
                                } else {
                                    // ---- Long press: select word, then follow the finger ----
                                    focusRequester.requestFocus()
                                    val layout = layoutResult
                                    if (layout != null) {
                                        val offset = layout.getOffsetForPosition(downPos)
                                            .coerceIn(0, textFieldValue.text.length)
                                        val word = layout.getWordBoundary(offset)
                                        wordStart = word.start
                                        wordEnd = word.end
                                        dragAnchor = -1
                                        dragCursorIndex = word.end
                                        textFieldValue = textFieldValue.copy(selection = word)
                                        showMenu = false

                                        while (true) {
                                            val event = awaitPointerEvent()
                                            val change = event.changes.firstOrNull { it.id == down.id } ?: break
                                            if (!change.pressed) break
                                            if (change.positionChanged()) {
                                                change.consume()
                                                val l = layoutResult ?: continue
                                                val off = l.getOffsetForPosition(change.position)
                                                    .coerceIn(0, textFieldValue.text.length)
                                                if (dragAnchor < 0) {
                                                    if (off > wordEnd) {
                                                        dragAnchor = wordStart
                                                    } else if (off < wordStart) {
                                                        dragAnchor = wordEnd
                                                    }
                                                }
                                                val sel = if (dragAnchor >= 0) {
                                                    TextRange(
                                                        minOf(dragAnchor, off),
                                                        maxOf(dragAnchor, off)
                                                    )
                                                } else {
                                                    TextRange(wordStart, wordEnd)
                                                }
                                                dragCursorIndex = off
                                                textFieldValue = textFieldValue.copy(selection = sel)
                                            }
                                        }
                                    }
                                    dragCursorIndex = null
                                    val s = textFieldValue.selection
                                    showMenu = minOf(s.start, s.end) < maxOf(s.start, s.end)
                                }
                            }
                        },
                    style = TextStyle(contentColor, 16f.sp),
                    onTextLayout = {
                        layoutResult = it
                        textSize = it.size
                    }
                )
            }

            // Real text caret drawn as the original 4dp accent capsule. It sits on a wider
            // invisible touch target so it is easy to grab, and dragging it moves the caret from
            // character boundary to character boundary.
            if (showCaret) {
                Box(
                    Modifier
                        .offset {
                            IntOffset(
                                cursorTopLeft.x.roundToInt(),
                                cursorTopLeft.y.roundToInt()
                            )
                        }
                        .size(cursorTouchWidthDp, cursorHeightDp)
                        .onGloballyPositioned { capsuleCoords = it }
                        .pointerInput(Unit) {
                            detectDragGestures(
                                onDragStart = { start ->
                                    isDraggingCaret = true
                                    showMenu = false
                                    dragCursorIndex = null
                                    // Convert the capsule's OWN local coordinates to root coordinates
                                    // (the capsule moves every frame while scrubbing).
                                    val coords = capsuleCoords
                                    if (coords != null && coords.isAttached) {
                                        moveCaretToRoot(coords.localToRoot(start))
                                    }
                                },
                                onDrag = { change, _ ->
                                    change.consume()
                                    val coords = capsuleCoords
                                    if (coords != null && coords.isAttached) {
                                        moveCaretToRoot(coords.localToRoot(change.position))
                                    }
                                },
                                onDragEnd = { isDraggingCaret = false },
                                onDragCancel = { isDraggingCaret = false }
                            )
                        },
                    contentAlignment = Alignment.Center
                ) {
                    Box(
                        Modifier
                            .size(4f.dp, cursorHeightDp)
                            .layerBackdrop(cursorBackdrop)
                            .background(accentColor, Capsule())
                    )
                }
            }

            if (showMagnifier) {
                Box(
                    Modifier
                        .offset {
                            IntOffset(
                                magTopLeft.x.roundToInt(),
                                magTopLeft.y.roundToInt()
                            )
                        }
                        .drawBackdrop(
                            backdrop = rememberCombinedBackdrop(backdrop, contentBackdrop, cursorBackdrop),
                            shape = { Capsule() },
                            effects = {
                                lens(
                                    8f.dp.toPx(),
                                    24f.dp.toPx(),
                                    depthEffect = true,
                                    chromaticAberration = true
                                )
                            },
                            innerShadow = {
                                InnerShadow(radius = 16f.dp)
                            },
                            onDrawBackdrop = { drawBackdrop ->
                                val translateY = -80f.dp.toPx()
                                withTransform({
                                    scale(1.5f, 1.5f)
                                    translate(top = translateY)
                                }) {
                                    drawBackdrop()
                                }
                            }
                        )
                        .size(128f.dp, 96f.dp)
                )
            }

            // Self-drawn liquid-glass style text selection toolbar (cut / copy / paste / select
            // all). It entirely replaces the native Android ActionMode floating bar.
            if (showMenu && hasSelection) {
                val layout = layoutResult
                val menuRect = if (layout != null && selMax <= text.length) {
                    val bounds = layout.getPathForRange(selMin, selMax).getBounds()
                    Rect(
                        bounds.left + textRootInRoot.x,
                        bounds.top + textRootInRoot.y,
                        bounds.right + textRootInRoot.x,
                        bounds.bottom + textRootInRoot.y
                    )
                } else {
                    null
                }
                val clipboardText = clipboard.getText()?.text
                val actions = ArrayList<MenuAction>(4)
                actions.add(
                    MenuAction("剪切") {
                        clipboard.setText(AnnotatedString(text.substring(selMin, selMax)))
                        val newText = text.removeRange(selMin, selMax)
                        textFieldValue = TextFieldValue(newText, TextRange(selMin))
                        dragCursorIndex = null
                        showMenu = false
                    }
                )
                actions.add(
                    MenuAction("复制") {
                        clipboard.setText(AnnotatedString(text.substring(selMin, selMax)))
                        showMenu = false
                    }
                )
                if (!clipboardText.isNullOrEmpty()) {
                    actions.add(
                        MenuAction("粘贴") {
                            val newText = text.replaceRange(selMin, selMax, clipboardText)
                            val caret = (selMin + clipboardText.length).coerceIn(0, newText.length)
                            textFieldValue = TextFieldValue(newText, TextRange(caret))
                            dragCursorIndex = null
                            showMenu = false
                        }
                    )
                }
                if (!(selMin == 0 && selMax == text.length)) {
                    actions.add(
                        MenuAction("全选") {
                            dragCursorIndex = null
                            textFieldValue = textFieldValue.copy(
                                selection = TextRange(0, text.length)
                            )
                        }
                    )
                }
                if (menuRect != null && actions.isNotEmpty()) {
                    val itemWidthDp = 72f.dp
                    val toolbarHeightDp = 44f.dp
                    val toolbarWidthPx = with(density) { (itemWidthDp * actions.size + 8f.dp).toPx() }
                    val toolbarHeightPx = with(density) { toolbarHeightDp.toPx() }
                    val margin = with(density) { 12.dp.toPx() }
                    val gap = with(density) { 10.dp.toPx() }
                    val topSafe = with(density) { 40.dp.toPx() }
                    val x = (menuRect.center.x - toolbarWidthPx * 0.5f)
                        .coerceIn(margin, (boxSize.width - toolbarWidthPx - margin).coerceAtLeast(margin))
                    val above = menuRect.top - toolbarHeightPx - gap
                    val y = if (above >= topSafe) {
                        above
                    } else {
                        (menuRect.bottom + gap).coerceAtMost((boxSize.height - toolbarHeightPx - margin * 2f).coerceAtLeast(topSafe))
                    }
                    Row(
                        Modifier
                            .offset { IntOffset(x.roundToInt(), y.roundToInt()) }
                            .height(toolbarHeightDp)
                            // 【液态玻璃工具条】与 LiquidButton 同一套参数：vibrancy + blur(2dp)
                            // + lens(12dp,24dp)，采样 backdrops(壁纸 + 文本卡片)。表面用一层
                            // 半透明黑（alpha 0.28）压暗保证白字在亮色壁纸上也清晰，且用
                            // drawRoundRect 抗锯齿绘制，避免圆角毛刺；不再用实心裁剪背景。
                            .drawBackdrop(
                                backdrop = toolbarBackdrop,
                                shape = { Capsule() },
                                effects = {
                                    vibrancy()
                                    blur(2f.dp.toPx())
                                    lens(12f.dp.toPx(), 24f.dp.toPx())
                                },
                                innerShadow = {
                                    InnerShadow(
                                        radius = 2f.dp,
                                        alpha = 0.45f
                                    )
                                },
                                onDrawSurface = {
                                    drawRoundRect(
                                        color = Color.Black.copy(alpha = 0.28f),
                                        cornerRadius = CornerRadius(size.height / 2f)
                                    )
                                }
                            )
                            .padding(horizontal = 4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        actions.forEach { item ->
                            Box(
                                Modifier
                                    .fillMaxHeight()
                                    .width(itemWidthDp)
                                    .clickable(
                                        interactionSource = null,
                                        indication = null
                                    ) {
                                        item.onClick()
                                    },
                                contentAlignment = Alignment.Center
                            ) {
                                BasicText(
                                    item.label,
                                    style = TextStyle(
                                        color = Color.White,
                                        fontSize = 14f.sp,
                                        fontWeight = FontWeight.Medium
                                    )
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}