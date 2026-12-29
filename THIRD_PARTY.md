# Pinleaf 第三方声明

这些本地构建材料不授予对私有代码或二进制的再分发许可。应用包保留上游的完整声明。macOS 的声明位于包内 `Contents/Resources/licenses/`，Windows 和 Linux 的声明位于随包 `licenses/`。

## 编译进应用的组件

- [MarkI](https://github.com/Hshevin/mark-one-kt) 固定到 `603f613ceeae1ae4c8ca74d34e86965fd6654539`。包内包含原始的 `MarkI-LICENSE.txt`、`MarkI-LICENSE-XNotes.txt`、`MarkI-Rhenium-Desktop.txt` 与 `marki.lock`。上游许可沿用 Rhenium Proprietary License 名称。XNotes 的 MIT 声明属于 Shardul Vikram Singh。
- [Kotlin/Native 2.2.21](https://github.com/JetBrains/kotlin/tree/v2.2.21) 标准库和原生运行时来自 JetBrains 与 Kotlin 贡献者。随包附 Apache License 2.0、版权、NOTICE，以及上游提供的 Boost、Guava、GWT、ThreeTen、Unicode、LLVM、libffi、libbacktrace 与 MPMC 队列声明。Windows 包另含 MinGW-w64 头文件和 zlib 条款，Linux 包另含工具链所附的 glibc 许可说明。
- Pinleaf Core 与独立应用均使用同一份 MarkI。没有引入 PDFium、其他查看器或浏览器运行时。

## 系统依赖和开发工具

macOS 使用系统 AppKit、Core Graphics、ImageIO、Carbon 热键接口与 ScreenCaptureKit。Windows 使用系统 Win32、Direct2D、DirectWrite、WIC、Shell 与公共控件。Linux 动态使用系统 GTK 3、GDK、GLib/GIO、ATK、GdkPixbuf、Pango、Cairo 与 Xlib，Wayland 截图可用性取决于桌面门户。以上系统组件不随应用复制。

源码构建使用 [Gradle 8.13 Wrapper](https://github.com/gradle/gradle/tree/v8.13.0)，Apache License 2.0。Kotlin/Native、LLVM 资源工具、Xcode、Python 与虚拟机只用于构建或测试。Debian、Wine、Weston、文泉驿字体和隔离测试数据不随应用包分发。应用图标、工具条矢量图标、测试卡和测试门户代码由本项目提供。
