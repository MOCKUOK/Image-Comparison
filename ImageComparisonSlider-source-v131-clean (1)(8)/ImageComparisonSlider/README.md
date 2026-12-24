# 对比滑块（Image Comparison Slider）

一个原生 Android 小工具：把两张图放在一起，拖动分割线看差异，双指缩放看细节。
纯平台 API（Java + 自定义 View），无任何第三方依赖，APK 约 65 KB。

- 包名：`com.arona.imageslider`
- 版本：`1.3.1`（versionCode 5）
- 系统要求：Android 7.0+（minSdk 24，targetSdk 35），已适配全面屏、挖孔屏与深色模式
- 界面语言：简体中文

## 功能

| 功能 | 说明 |
| --- | --- |
| 左右 / 上下对比 | 底部栏一键切换方向，A 图在左/上，B 图在右/下 |
| 拖动分割线 | 分割线左右（或上下）±30dp 范围内按住拖动；松手后停在原地；线两侧严格共用同一套画框变换 |
| 双指缩放 | 1x–20x，以双指焦点为中心缩放；两图联动、始终对齐；缩放后分割线仍固定在原来的屏幕位置 |
| 单指平移 | 放大后拖动画面查看任意细节（未放大时拖动不会移动画框） |
| 双击复位 | 双击画面或点底部「复位」，220ms 平滑回弹到适应屏幕 |
| 选图 | 从相册 / 文件选择：Android 13+ 用系统照片选择器，旧系统回退到文档选择器（SAF）；支持一次选两张，也可点底部「换图」重新选择 |
| 切换模式 | 底部「滑块/切换」切换对比方式：切换模式下无分割线，默认显示左图，按住右下角「对比」按钮瞬间切换到右图，松开回到左图（两图共用同一画框变换，切换严格对齐） |
| 保存对比图 | 把当前看到的画面（含分割线、A/B 标签、当前缩放位置）导出成高清 JPG 存到相册 `Pictures/ImageSlider`，分辨率约 2048–3000 像素长边 |
| 其他 | 横竖屏不丢图不丢状态；只有一张图时，点击空着的那一半或占位提示可直接补选另一张；加载时后台采样解码（最大边 3200px）+ EXIF 方向修正 + OOM 兜底 |

## 目录

```
ImageComparisonSlider/
├── app/
│   ├── build.gradle
│   ├── proguard-rules.pro
│   └── src/main/
│       ├── AndroidManifest.xml
│       ├── java/com/arona/imageslider/
│       │   ├── MainActivity.java      # 界面、选图、后台解码、保存到相册
│       │   └── SliderView.java        # 自定义 View：画框变换、手势、绘制、导出
│       └── res/
│           ├── layout/activity_main.xml
│           ├── drawable/…              # 图标、圆角背景（浅色 / 深色各一套颜色）
│           ├── mipmap-*/…              # 启动图标
│           └── values/, values-night/  # 配色、主题、文案
├── gradle/wrapper/…                    # Gradle 8.9 Wrapper
├── preview/image-comparison-slider-预览.html  # 无需安装的网页版，功能同款
├── build.gradle / settings.gradle / gradle.properties
└── README.md
```

## 直接安装（用现成的 APK）

Releases 里的 `ImageComparisonSlider131.apk` 已经用 release 配置**真实构建并签名**，可以直接装到 Android 7.0 及以上的手机。

1. 把 `ImageComparisonSlider131.apk` 传到手机：微信「文件传输助手」发给自己、数据线拖进手机、或网盘/蓝牙均可。
2. 在手机上点开 APK。系统会提示「为了安全，您的手机目前不允许安装未知来源的应用」之类。
3. 点「设置」→ 打开「允许来自此来源的应用」（来源通常是当时点开它的那个 App：微信、文件管理、浏览器等）→ 返回继续安装。
   - 一加 / OPPO（ColorOS）也可能显示「外部来源应用」或「未知应用安装权限」，打开对应开关即可。
   - Google Play Protect 可能提示「未识别的开发者」：点「更多详情 / 仍要安装」即可，这是自签名的正常提示。
4. 安装后桌面出现名为「对比滑块」的图标（蓝底双山与滑块）。

> 为什么需要开「未知来源」：这个 APK 不是从应用商店下载的，而是用项目自带的个人签名密钥签名。Android 对商店以外的 APK 默认要求用户授权一次。首次安装后如果后续更新仍用同一个密钥签名，可以直接覆盖升级。

### 签名与权限

- 权限：**没有网络权限**。Android 10+ 不需要任何权限（选图走系统照片选择器 / SAF，保存走 MediaStore 分区存储）。只在 Android 7–9 上保存时申请 `WRITE_EXTERNAL_STORAGE`。
- **源码不附带任何签名密钥**。自己构建 release 版时，在项目根目录放一个本地 `keystore.properties`（含 `storeFile` / `storePassword` / `keyAlias` / `keyPassword`）指向你自己的密钥库；没有这个文件时可直接构建 debug 版。密钥和密码请勿提交到仓库。

## 网页版预览（无需安装）

打开 `preview/image-comparison-slider-预览.html` 即可试用，单文件、零外部依赖、不联网。

- 内置一组演示图（原图 A / 调色后 B：热气球、灯光、野花等差异），打开就能拖。
- 底栏：换图 / 左右·上下 / 滑块·切换 / 复位 / 保存；底栏切换左右 / 上下；也支持点空着的一侧直接选图、一次选两张。
- 手机：双指捏合缩放、放大后单指平移、拖动分割线、双击复位。桌面：滚轮缩放、鼠标拖动、双击复位。
- 与 APK 的差异：
  - 保存 = 在浏览器里生成 PNG 并触发下载（`对比图_日期_时间.png`），不会写进系统相册；不会带上水印。
  - 选图受浏览器支持影响（建议系统浏览器 / Chrome / Edge；部分微信内置浏览器会限制本地文件或下载，如遇问题请用系统浏览器打开本文件）。
  - 超过 3200px 的大图会在浏览器里等比缩到 3200px 再使用，避免手机内存吃紧。
  - 不读取、不上传任何文件；所有处理都在本机浏览器内完成。

## 自己构建 APK

环境要求：JDK 17、Android SDK Platform 35、Build-Tools 35.0.0。Android Studio Ladybug（2024.2）及以上可以直接打开根目录并 Sync（AGP 8.7.3）。

命令行（Linux / macOS；Windows 用 `gradlew.bat`）：

```bash
export JAVA_HOME=/path/to/jdk-17
export ANDROID_HOME=/path/to/android-sdk      # 或写 local.properties: sdk.dir=...
./gradlew :app:assembleRelease
# 产物：app/build/outputs/apk/release/app-release.apk
```

- 仓库已配置阿里云镜像（google / public / gradle-plugin），并优先于官方源；Gradle Wrapper 使用腾讯镜像 `gradle-8.9-bin.zip`。如果网络正常，无需修改任何配置。删掉镜像也可回退官方仓库。
- 如果包名或签名想改：改 `app/build.gradle` 里的 `applicationId` / `signingConfigs.release`；换密钥示例：
  ```bash
  keytool -genkeypair -v -keystore my-release.jks -keyalg RSA -keysize 2048 -validity 10000 -alias mykey
  ```
- 不需要 Kotlin 插件、AndroidX 或任何第三方库；删掉缓存后重新构建只需联网下载 AGP 8.7.3 及其传递依赖（约几十 MB）。

## 实现要点

- **两图对齐**：两张图各自等比**完整适配**画面、居中显示，绝不裁切——横图按宽度撑满、竖图按高度撑满，各自最大化（v1.3.1 修复了旧版以左图比例为画框、右图被裁切的问题）。缩放和平移以画面中心联动，分割线两侧严格对齐。
- **缩放**：单指触摸时由 `SliderView` 自己处理拖分割线 / 平移；双指交给系统 `ScaleGestureDetector` 做缩放（1x–20x）与按双指焦点平移；两者互斥，切换时不会跳变。分割线位置以屏幕比例 `dividerRatio` 保存，绘制在画框之上，因此缩放后分割线仍固定在原来的屏幕位置。
- **平滑复位**：`ValueAnimator`（220ms，Decelerate）同时把 zoom→1、pan→0，动画过程中继续 clamp 平移范围。
- **解码**：`BitmapFactory` 先 `inJustDecodeBounds`，按 2 的幂采样到最大边不超过 ~3200px，读 `ExifInterface` 修正方向；捕获 `OutOfMemoryError` 并给出提示。
- **保存**：`SliderView.exportBitmap()` 在主线程按当前视图状态重绘到一张 ARGB_8888 位图（圆角为 0、固定深色底），后台线程 JPEG 质量 95 压缩并写入 MediaStore。
- **配置变化**：用 `onRetainNonConfigurationInstance` 保留 Bitmap 与 `SliderView.ViewState`；方向变化由 `configChanges` 直接处理；深色模式切换重建时也能恢复。
- **深色模式**：`values/` 与 `values-night/` 两套配色，`setupWindow()` 在 Android 10+ 按夜间模式切换状态栏/导航栏图标深浅。7.x 浅色主题下导航栏用深色底，保证返回键可见。

## 注意事项与已知限制

- v1.3.1 已在真机上实测通过（选图、滑块/按住切换、缩放平移、不同比例图片完整显示）。
- 当 A、B 比例差异较大时，两张图各自完整显示、互不裁切，画面边缘可能留有底色区域；对比构图相近的两张图效果最好。
- 保存的对比图固定用深色底、无圆角、分割线位置与缩放位置与屏幕所见一致；导出不含界面按钮。
- 单张图最大边约 3200px，超大图（比如 1 亿像素）会先采样，足够手机屏幕与 3000px 导出使用。
- 网页版只用 `canvas` 2D 与指针事件，没有外部字体、图片或脚本；演示图为内嵌 SVG 矢量绘制。
