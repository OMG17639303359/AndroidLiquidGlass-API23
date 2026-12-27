# AndroidLiquidGlass-API23 — Liquid Glass for Android 6.0+ (CPU software renderer)

![frontPhoto](artworks/banner.jpg)

A fork of [Kyant0/AndroidLiquidGlass](https://github.com/Kyant0/AndroidLiquidGlass) that ports the Liquid Glass backdrop renderer down to **Android 6.0 (API 23)**. On Android 13+ (API 33+) the original GPU pipeline (`RenderEffect` + AGSL `RuntimeShader`) is kept untouched; on Android 6.0–12L (API 23–32) every effect is evaluated by a CPU software pixel pipeline with the same mathematical parameters, so the refraction angles, blur radii, chromatic aberration and highlights stay identical to the upstream implementation.

**中文说明见下方 [中文说明](#中文说明)。**

## Screenshots / 宣传图

| | | |
| --- | --- | --- |
| ![Buttons](artworks/02-buttons.jpg) | ![Toggle](artworks/04-toggle-on.jpg) | ![Slider](artworks/05-slider.jpg) |
| ![Dialog](artworks/08-dialog.jpg) | ![Magnifier toolbar](artworks/17-magnifier-toolbar.jpg) | ![Glass playground](artworks/10-glass-playground.jpg) |

More demo screenshots are in [`artworks/`](artworks/) (home, bottom tabs, lock screen, progressive blur, adaptive luminance, magnifier lens, etc.).

---

## English

### Highlights

- **Liquid Glass on Android 6.0+**: `minSdk = 23` across all modules (`androidApp`, `app`, `backdrop`). API 23–32 use the CPU software renderer; API 33+ keep the original GPU/AGSL path.
- **Exact upstream parameters**: `vibrancy()`, `blur()`, `lens()` (refraction height/width, depth effect, chromatic aberration), color matrices, highlights, shadows and inner shadows are replicated in `SoftwarePixelPipeline` / `SoftwareBackdropBuffer`; shapes and effect DSL are unchanged.
- **Low-cost software pipeline**: backdrop is re-drawn into a bitmap, processed per-pixel with up to 4 worker threads and written back with an anti-aliased shape coverage mask; integer padding avoids sub-pixel jitter.
- **Control Center performance**: optional half-resolution software rendering (`softwareScale(0.5f)`), quantized effect progress (20 steps), accelerometer highlight angle smoothing/quantization (2°), per-pixel gradient cache for highlight textures, and no full-screen GPU blur on software devices.
- **Crisp edges**: software mode replaces hard `placeWithLayer(clip = true, shape)` clipping with anti-aliased `clipPath`, and all solid surfaces (buttons, toggle/slider knobs and tracks, cards) are drawn as anti-aliased rounded rects.
- **Editable magnifier demo**: self-managed text editor (visible text is plain `BasicText`, a hidden 1dp `BasicTextField` only receives IME input) with a draggable caret, self-drawn selection highlight, selection handles, per-page liquid-glass magnifier and a **liquid-glass selection toolbar** (Cut / Copy / Paste / Select all). Android's native magnifier, ActionMode bar and handles can never appear because no touch reaches the hidden text field.
- **3D toggles and sliders**: glass lens, ambient highlight, inner shadow and soft drop shadow are visible even at rest, with a vertical white-to-light-gray surface gradient.
- **Global background switch**: on the home page, top-right “打开全局同背景” (Use same background globally) glass toggle launches the system photo picker; the chosen image becomes the background of the home page and every demo page. Turning it off restores per-page backgrounds.
- **Signed for Android 6+**: APK is signed with v1 (JAR) + v2 + v3 schemes.
- **App identity**: display name `AndroidLiquidGlass-API23`, applicationId `com.androidliquidglass.api23` — it installs alongside the upstream `com.kyant.backdrop.catalog` app.

### Compatibility

| Android version | API | Backdrop pipeline |
| --- | --- | --- |
| Android 13+ | 33+ | Original GPU path (`RenderEffect` + AGSL `RuntimeShader`) |
| Android 6.0 – Android 12L | 23–32 | CPU software pipeline (`SoftwarePixelPipeline` + `SoftwareBackdropBuffer`) |

Why not lower than API 23? Compose Multiplatform 1.12 (`components-resources-android 1.12.0`) declares `minSdk 23`; setting 21 fails Manifest merge. Lowering further would require downgrading the whole Compose/AndroidX stack.

### Build

Requirements: JDK 21, Android SDK 37 (or a compatible compileSdk), Gradle wrapper (9.7.1).

```bash
./gradlew :androidApp:assembleRelease
# output: androidApp/build/outputs/apk/release/androidApp-release-unsigned.apk
```

Sign the APK with **v1 + v2 + v3** (Android 6 requires v1):

```bash
apksigner sign --ks your-release.jks --ks-key-alias yourAlias \
  --v1-signing-enabled true --v2-signing-enabled true --v3-signing-enabled true \
  --out app-release.apk androidApp-release-unsigned.apk
```

No keystore is included in this repository. If you install over an existing build, you must sign with the same key; otherwise uninstall first.

### Documentation

### Web version (Compose Multiplatform / WebAssembly)

The same Backdrop Catalog demo is also compiled from the original Compose Multiplatform source to WebAssembly and published in [`docs/`](docs/) (GitHub Pages).

- Online: <https://omg17639303359.github.io/>
- Local preview: `cd docs && python3 -m http.server 8080` (serve over HTTP; do not open via `file://`)
- Mobile touch: the bottom tabs, buttons and toggles support long-press and drag (liquid glass reacts while pressing/dragging)
- Change background: the top-right "打开全局同背景" switch on the home page and the bottom "Pick an image" button open the system file picker
- Appearance: the top-left rounded dropdown shows the current mode (`跟随系统` / `浅色` / `暗色`) and opens a liquid-glass menu to switch between Follow system, Light and Dark; the choice is saved

### Credits & License

Based on [Kyant0/AndroidLiquidGlass](https://github.com/Kyant0/AndroidLiquidGlass) (Apache License 2.0). All original components, effect algorithms and artworks belong to the upstream author. This fork only adds the Android 13-below software compatibility layer, UI fixes and demos described above.

---

## 中文说明

### 项目简介

本项目是 [Kyant0/AndroidLiquidGlass](https://github.com/Kyant0/AndroidLiquidGlass) 的兼容分支，把原版只能在 **Android 13（API 33）及以上**运行的液态玻璃渲染，下探到 **Android 6.0（API 23）**：

- **Android 13+（API 33+）**：保留原版 GPU 管线（`RenderEffect` + AGSL `RuntimeShader`），效果与上游完全一致；
- **Android 6.0 ~ Android 12L（API 23–32）**：所有效果改用 CPU 软件像素管线计算，但折射角度、模糊半径、色散、高光/阴影的参数与原版一致（不是“近似风格”，而是同一套公式的软件实现）。

### 主要特性

- **minSdk = 23（Android 6.0）**：三个模块（`androidApp` / `app` / `backdrop`）统一降到 API 23；APK 带 **v1 + v2 + v3** 签名，Android 6 可直接安装。
- **完整软件管线**：`vibrancy()`、`blur()`、`lens()`（折射高度/宽度、景深、色散）、颜色矩阵、高光、外阴影/内阴影全部在 `SoftwarePixelPipeline` / `SoftwareBackdropBuffer` 中复刻；形状与效果 DSL 与原版相同。
- **边缘毛刺修复**：软件模式改用抗锯齿 `clipPath` 裁剪替代图层硬裁剪；按钮、开关/滑块圆钮、轨道、卡片等实心表面改用原生抗锯齿圆角矩形/带形状背景绘制。
- **控制中心流畅优化**：控制中心 0.5 分辨率软件渲染 + 双线性放大、折射进度量化 20 档、加速度计角度平滑并量化 2°、高光贴图缓存与逐像素梯度预计算、软件设备关闭全屏 GPU 模糊，配合 4 线程并行。
- **开关/滑块立体感**：静止状态保留玻璃折射 + 景深、环境高光、内阴影和柔和投影，白色圆钮改为上白下浅灰渐变。
- **放大镜页自管编辑器**：可见文字为纯 `BasicText`，隐藏的 1dp `BasicTextField` 只负责接收输入法；支持点击定位光标、双击选词、长按拖选、可拖动蓝色光标、自绘选区高亮、自绘液态玻璃放大镜、自绘**液态玻璃选区工具条**（剪切 / 复制 / 粘贴 / 全选）。安卓原生放大镜、原生 ActionMode 蓝条与选区手柄从根源上不会出现。
- **主页面全局同背景开关**：右上角「打开全局同背景」液态玻璃开关，打开后弹出系统图片选择器，选中的图片成为主页与全部演示页的统一背景；关闭后恢复各页原背景。
- **应用名称与包名**：显示名称 `AndroidLiquidGlass-API23`，包名（applicationId）`com.androidliquidglass.api23`（仓库名含大写和连字符，按 Android 规则转写为小写点分形式），可与原版 `com.kyant.backdrop.catalog` 并存安装。

### 兼容范围

| 系统版本 | API | 渲染路径 |
| --- | --- | --- |
| Android 13 及以上 | 33+ | 原版 GPU（`RenderEffect` + AGSL `RuntimeShader`） |
| Android 6.0 ~ Android 12L | 23–32 | CPU 软件管线（`SoftwarePixelPipeline` + `SoftwareBackdropBuffer`） |

**为什么不能更低？** 当前 Compose Multiplatform 1.12 的 `components-resources-android:1.12.0` 要求最低 `minSdk 23`，设 21 会在 Manifest 合并阶段报错；再低只能整套降级 Compose/AndroidX 依赖，本分支未改动依赖版本。

### 编译与签名

环境：JDK 21、Android SDK 37（或兼容的 compileSdk）、Gradle Wrapper 9.7.1。

```bash
./gradlew :androidApp:assembleRelease
# 产物：androidApp/build/outputs/apk/release/androidApp-release-unsigned.apk
```

签名必须包含 **v1 + v2 + v3**（Android 6 只认 v1）：

```bash
apksigner sign --ks your-release.jks --ks-key-alias yourAlias \
  --v1-signing-enabled true --v2-signing-enabled true --v3-signing-enabled true \
  --out app-release.apk androidApp-release-unsigned.apk
```

本仓库不包含密钥库；若覆盖安装旧版 APK，请使用与旧版相同的签名密钥，否则需先卸载旧版。

### 网页版（Compose Multiplatform / WebAssembly）

同一份 Backdrop Catalog 演示也已用原版 Compose Multiplatform 源码编译为 WebAssembly，放在本仓库的 [`docs/`](docs/) 目录，并通过 GitHub Pages 提供在线访问：<https://omg17639303359.github.io/>

- 本地预览：`cd docs && python3 -m http.server 8080`（需要通过 HTTP 服务打开，不能直接双击 `file://`）
- 手机触屏：底部 Tab 栏、按钮、开关支持长按 / 拖动，按压拖动时会出现液态玻璃效果
- 更换背景：首页右上角「打开全局同背景」开关和页面底部「Pick an image」按钮都能调起系统选图，选中的图片作为全站背景
- 浅色 / 暗色模式：左上角圆角框显示当前模式（跟随系统 / 浅色 / 暗色），点击弹出液态玻璃菜单，可直接切换「跟随系统 / 浅色 / 暗色」，选择会被记住；暗色下首页黑底白字，卡片、开关均为暗色样式

### 致谢与开源协议

基于 [Kyant0/AndroidLiquidGlass](https://github.com/Kyant0/AndroidLiquidGlass)，遵循 Apache License 2.0。原始组件、效果算法与美术资源版权归上游作者所有；本分支仅新增 Android 13 以下软件兼容层、界面修复与上述演示功能。
