# Pinleaf

原生桌面截图和贴图工具。菜单栏或托盘常驻，框选后只显示一条工具栏。回车或双击复制，按 **P** 贴到桌面，按 **S** 另存 PNG。所有图像在本机处理。

[快速使用](QUICKSTART.md) · [共享截图接口](core/README.md) · [本地验收](VERIFICATION.md) · [第三方声明](THIRD_PARTY.md)

![隔离的 X11 桌面中，Pinleaf 选区下方的浮动工具条和箭头标注](docs/selection.png)

上图来自隔离桌面中实际运行的 Pinleaf。底图是本项目绘制的测试卡。[从贴图复制的结果](docs/confirmed.png)只包含原始选区和箭头。

## 启动

| 平台 | 本地成品 | 区域截图 | 剪贴板贴图 |
| --- | --- | --- | --- |
| Apple Silicon，macOS 14+ | `dist/Pinleaf.app` | ⌃⌥A | ⌃⌥V |
| Windows x64 | `dist/Pinleaf-windows-x64/Pinleaf.exe` | Ctrl+Alt+A | Ctrl+Alt+V |
| Linux x64，X11 | `dist/Pinleaf-linux-x64/pinleaf` | Ctrl+Alt+A | Ctrl+Alt+V |
| Linux x64，Wayland 或 XWayland | 同上 | 小入口或 `--capture` | 小入口或 `--paste` |

- 首次运行请看取景框叶片图标。快捷键冲突时程序会尝试备用组合，菜单显示实际按键。可换到其他预设或停用全局快捷键。没有传统托盘的 Linux 桌面使用紧凑的三按钮入口。
- macOS 首次主动截图会申请系统录屏权限。没有权限时可以继续用剪贴板贴图。Wayland 需要[系统截图门户](https://flatpak.github.io/xdg-desktop-portal/docs/doc-org.freedesktop.portal.Screenshot.html)及对应后端。置顶、定位和透明度受窗口管理器或合成器支持程度限制。
- 可执行程序支持 `--capture`、`--paste` 和 `--help`。Linux 和 Windows 在可识别常驻实例时将前两种请求交给已有进程。Linux 随包的 desktop 文件供可选的桌面集成，假定 pinleaf 已在 PATH 中。解压直接运行二进制即可。
- 仅供本地开发使用。没有系统安装步骤，没有自动启动或截图历史。Windows 包未签名，macOS 包为本地临时签名、未经公证。

## 从截图到贴图

1. 触发“区域截图”，在冻结画面上拖动。移动选区或拖动手柄后，方向键每次微调一个原始像素。
2. 按 R 画矩形、A 画箭头、B 用画笔、T 输入文字、M 打马赛克。按 I 选颜色和粗细。按 H 可临时隐藏工具条，方便标注贴近边缘的内容。
3. 双击或按 Enter 复制，按 P 就地贴图，按 S 另存 PNG。放弃保存后可以继续编辑。按 Esc 先退出文字或样式操作，再按一次取消截图，原剪贴板保留。
4. 贴图上拖动可移动，滚轮缩放，按住 Shift 滚动调整不透明度。右键可复制原图、保存或关闭。Esc 只关当前有焦点的贴图。可从常驻菜单关闭全部贴图或退出应用。

切换到其他应用时，常规截图会收起，正在输入、系统保存对话框等临时焦点变化由各平台处理。已经钉住的图片继续保留，关闭或退出后不再恢复。每次截取一块显示器，最多 3200 万像素。多屏不拼接，Wayland 按门户实际交付的图像处理。

## 构建

使用 JDK 21、Git、Gradle Wrapper 8.13、Kotlin/Native 2.2.21。Python 3.9 或更高版本只用于构建、校验和隔离测试脚本。正式应用不需要 Python 或 JVM。

`gradle/marki.lock` 固定 MarkI 提交。Gradle 优先从同级 Git 仓库读取该对象，隔离检出到 `.deps/marki-<SHA>`。也可传 `-PmarkiRepository=/path/to/mark-one-kt` 或向 Python 脚本传 `--marki-repository`。不会在同级工程中编译。使用其他宿主时，仅把 `core/` 加进宿主 composite，由宿主统一提供唯一的 MarkI。

| 构建目标 | 本机依赖 | 调试构建任务 |
| --- | --- | --- |
| macOS ARM64 | Xcode 和 macOS 14+ SDK | `linkDebugExecutableMacosArm64` |
| Linux x64 | GTK 3.22+、GLib/GIO、Xlib 开发包、pkg-config | `linkDebugExecutableLinuxX64` |
| Windows x64 | Kotlin/Native MinGW 工具链，打包另需 llvm-rc 或 windres | `linkDebugExecutableMingwX64` |

从仓库根目录运行。首次构建需准备 Gradle、插件和 Kotlin/Native 工具链缓存。离线环境还需要可读取锁定 SHA 的本地 MarkI 仓库。Linux 与 Windows 在打包时使用 Kotlin/Native 工具链中的 llvm-strip 移除副本里的本地符号。也可以通过 `LLVM_STRIP` 指定工具路径。Gradle 原始输出仍可用于调试。

```sh
# Apple Silicon 开发机
export JAVA_HOME=/opt/homebrew/opt/openjdk@21
./gradlew linkDebugExecutableMacosArm64
python3 -B tools/check.py
python3 -B tools/package.py macos
python3 -B tools/check.py --archives-only
```

Linux 或 Windows 本机使用对应任务，Windows 使用 `gradlew.bat` 与 `python`。运行 `tools/package.py` 不带平台名会选择当前宿主，生成优化版、图标、许可文件、归档和校验和。

### 在 Apple Silicon 上一次构建三端

交叉编译 Linux 需提供 x86_64 sysroot，包括 GTK 3、GLib/GIO、Cairo、Pango、GdkPixbuf、ATK、HarfBuzz 和 X11 头文件及可用的动态链接库。确保 `usr/lib/x86_64-linux-gnu/libX11.so` 的链接目标实际存在。直接运行 Gradle 时用 `-PlinuxSysroot=/absolute/path`。脚本接受 `LINUX_SYSROOT` 或 `--linux-sysroot`。Windows 资源工具可通过 `LLVM_RC` 指定。

```sh
export LINUX_SYSROOT="$PWD/tmp/linux-sdk"
python3 -B tools/check.py --all --offline
python3 -B tools/package.py all --offline
python3 -B tools/check.py --all --archives-only
(cd dist && shasum -a 256 -c *.sha256)
```

`--all` 会在当前系统上运行本机测试，并交叉链接其他目标的测试二进制和最小宿主。其他系统的运行结果与具体复验方式另见[验收记录](VERIFICATION.md)。

## 代码边界

- [Core](core/) 提供 `captureRegion`、物理像素选区、标注历史、浮动工具条、原生文字输入、MarkI 绘制和最终合成。系统适配只管理一次请求及其覆盖窗。可以传入合成图片验证，无须读取屏幕。
- [独立应用](src/) 管理常驻入口、命令、热键、剪贴板、文件选择器和多张贴图。全局快捷键分别使用 RegisterEventHotKey、RegisterHotKey 和 XGrabKey，不使用全局键盘记录。空闲由系统事件循环驱动。
- [最小宿主](examples/consumer/) 只依赖 `io.github.hshevin:pinleaf-core:0.1.0`。回调在覆盖窗清理后异步返回一次。确认图像由接收方负责 close。嵌入不启动 Pinleaf 进程，不替换宿主的应用委托。
- [平台资源](packaging/) 和[本地工具](tools/) 生成独立应用包。所有应用、托盘和编辑按钮图标均来自本项目的矢量绘制代码。
