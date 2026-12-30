# Pinleaf 0.4.1

原生桌面截图和贴图工具。菜单栏或托盘常驻，框选后只显示一条工具栏。回车或双击复制，按 **P** 贴到桌面，按 **S** 另存 PNG。所有图像在本机处理。

[快速使用](QUICKSTART.md) · [操作与验证](docs/FEATURES.md) · [共享截图接口](core/README.md) · [本地验收](VERIFICATION.md) · [第三方声明](THIRD_PARTY.md)

![隔离的 X11 桌面中，Pinleaf 选区下方的浮动工具条和箭头标注](docs/selection.png)

上图来自隔离桌面中实际运行的 Pinleaf。底图是本项目绘制的测试卡。[从贴图复制的结果](docs/confirmed.png)只包含原始选区和箭头。

## macOS 0.4.1 修复

从菜单栏或快捷键打开截图后，框选前就可以按 Esc 取消。截图面板自身获得键盘焦点时也会转发按键。输入法组字和调色面板仍优先处理各自的取消操作。

0.4.1 仅更新 macOS。为保留正在运行的 0.4.0，开发签名版在验签通过后输出到单独的版本目录。请确认修复版已生成，再保存需要的贴图、从菜单退出旧版并打开修复版。Windows 和 Linux 仍使用 0.4.0。

## 0.4.0 的贴图操作

- **拖边缩放**。从四边和四角拖动会调整显示大小，图片保持比例。从中间拖动可以移动。按 0 回到原始像素。缩放不改变复制或保存的分辨率。
- **鼠标穿透**。选中一张贴图后按 X，或在右键菜单中开启。点击会交给下面的窗口。从常驻菜单的“取消全部鼠标穿透”恢复操作。开启穿透的贴图仍有键盘焦点时，也可按 X 或 Esc 单独恢复。

[查看穿透提示](docs/through.png) · [查看隔离桌面的恢复菜单](docs/restore-input.png) · [检查拖边和穿透](docs/FEATURES.md)

## 选色与剪贴板

- 框选后按 **G**，或按 I 再点击彩色加号，自定义标注的 RGB、透明度和 HEX。选中已有图形或文字后可以直接预览。确认会形成一步修改，Esc 放弃草稿。
- 复制一段文字后，中键点常驻图标即可生成桌面贴图。菜单里的“按格式贴图”可以指定纯文本、HTML 源码或文件路径。右键贴图可复制原文。HTML 按源码显示，路径仅供阅读，不打开文件或网址。

![在隔离桌面为选中的矩形调整颜色与不透明度](docs/ink-picker.png)

[查看从中文贴图复制的图片](docs/text-card.png) · [查看文件路径贴图](docs/file-card.png)

## 启动

| 平台 | 本地成品 | 区域截图 | 贴图或找回 |
| --- | --- | --- | --- |
| Apple Silicon，macOS 14+，0.4.1 开发签名版（验签后） | `dist/0.4.1/development/Pinleaf.app` | ⌃⌥A | ⌃⌥V |
| Apple Silicon，macOS 14+，可选临时签名版（需指定 `--ad-hoc` 构建） | `dist/0.4.1/Pinleaf.app` | ⌃⌥A | ⌃⌥V |
| Windows x64 | `dist/0.4.0/Pinleaf-windows-x64/Pinleaf.exe` | Ctrl+Alt+A | Ctrl+Alt+V |
| Linux x64，X11 | `dist/0.4.0/Pinleaf-linux-x64/pinleaf` | Ctrl+Alt+A | Ctrl+Alt+V |
| Linux x64，Wayland 或 XWayland | 同上 | 小入口或 `--capture` | 小入口或 `--paste` |

- Windows 和 Linux 包按版本放在 `dist/0.4.0/`。macOS 0.4.0 开发签名版保留在 `dist/development/Pinleaf.app`，同目录的压缩包带版本号。
- 首次运行请看取景框叶片图标。左键截图，中键从剪贴板贴图，右键打开菜单。贴图快捷键会优先找回刚关闭的贴图。快捷键冲突时程序会尝试备用组合，菜单显示实际按键。可换到其他预设或停用全局快捷键。没有传统托盘的 Linux 桌面使用紧凑的三按钮入口。
- macOS 首次主动截图会申请系统录屏权限。没有权限时可以继续用剪贴板贴图。Wayland 需要[系统截图门户](https://flatpak.github.io/xdg-desktop-portal/docs/doc-org.freedesktop.portal.Screenshot.html)及对应后端。置顶、定位和透明度受窗口管理器或合成器支持程度限制。
- 可执行程序支持 `--capture`、`--paste` 和 `--help`。Linux 和 Windows 在可识别常驻实例时将前两种请求交给已有进程。Linux 随包的 desktop 文件供可选的桌面集成，假定 pinleaf 已在 PATH 中。解压直接运行二进制即可。
- 仅供本地开发使用。没有系统安装步骤，不开机自启。截图回放与下次启动恢复打开的贴图都默认关闭。Windows 包未签名，macOS 的开发签名版和临时签名版均未经公证。

## 从截图到贴图

1. 触发“区域截图”，在冻结画面上拖动。框选前或拖动中用 WASD 微移准星。选区确定后用方向键移动，按住 Alt 或 Option 可继续微移准星或查看放大镜。按 C 复制色值，按 Shift 切换格式。
2. 按 R 画矩形、A 画箭头、B 用画笔、T 输入文字、M 打马赛克。按 L 后拖动画直线，连续单击可画折线。Tab 切换箭头，右键收笔。I 选预设和粗细，G 自定义颜色，H 隐藏工具条。
3. 按住 ⌘ 或 Ctrl 单击已有标注，或撤销再重做，即可修改。文字框四角可缩放，拖动圆点旋转，按住 Shift 拖角回正。E 可重新输入选中的文字。
4. Enter 复制，P 或选区中键就地贴图，S 另存 PNG。Shift+S 快存到系统图片目录下的 Pinleaf 子文件夹。取消保存对话框可以继续编辑，Esc 取消本次截图。
5. 拖动贴图移动，拖边或滚轮缩放，按住 Shift 滚动调透明度。1、2 旋转，3、4 镜像，Shift+双击切换缩略图，中键恢复 100%。Alt 或 Option 放大取色，右键可复制点击处的颜色。复制和保存保留旋转、镜像与原始分辨率。
6. Esc 或双击关闭当前贴图，默认可在本次运行中找回最近关闭的 1 张。Shift+Esc 永久移除。常驻菜单可切换分组、隐藏或重新显示。详见[快速使用](QUICKSTART.md)。

![合成测试卡上的选中文字、旋转手柄和折线箭头](docs/transform.png)

上图是离屏回归图，展示编辑器几何和标注。可对照[仅含选区与标注的输出](docs/transformed-result.png)和[隔离桌面上旋转、镜像后的贴图取色](docs/pin-lens.png)。

常规截图默认失焦取消，可在选项里关闭。开启截图回放后，仅在内存保留成功输出的成图，用逗号和句号翻看。仅在另外开启“下次启动恢复打开的贴图”后，应用才会在正常退出时将仍打开和隐藏的贴图写入本地应用目录，下一次启动尝试恢复后删除。已关闭的贴图不写入该目录。单图上限 3200 万像素，多屏不拼接，Wayland 按门户实际交付的图像处理。

## 构建

使用 JDK 21、Git、Gradle Wrapper 8.13、Kotlin/Native 2.2.21。Python 3.9 或更高版本只用于构建、校验和隔离测试脚本。正式应用不需要 Python 或 JVM。

`gradle/marki.lock` 固定 MarkI 到 `603f613ceeae1ae4c8ca74d34e86965fd6654539`。这是本地提交，构建时需要含该对象的仓库或已检出的私有依赖。Gradle 优先从同级 Git 仓库读取该对象，隔离检出到 `.deps/marki-<SHA>`。也可传 `-PmarkiRepository=/path/to/mark-one-kt` 或向 Python 脚本传 `--marki-repository`。不会在同级工程中编译。使用其他宿主时，仅把 `core/` 加进宿主 composite，由宿主统一提供唯一的 MarkI。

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

### 用 Xcode 的开发证书签名

本机已在项目根目录的 `local.properties` 中设置 `pinleaf.appleDevelopmentIdentity`。普通打包和三端打包会默认使用该证书签署 macOS 应用，归档检查也会核对同一指纹。常规打包会更新 `dist/development/Pinleaf.app`，请先退出该副本。本次 0.4.1 使用独立构建目录，单独保留修复版。切换签名后是否需要重新授权截屏由 macOS 决定。

```sh
python3 -B tools/package.py macos
python3 -B tools/check.py --archives-only
```

脚本通过 `xcrun codesign` 使用已有的 Apple Development 身份。若证书不可用，或现有开发版的签名与配置不符，打包会停止并保留旧副本。清空 `dist/` 后依然使用本地配置。若主动换证，请先移走旧开发版，再更新配置。

其他检出可用 `security find-identity -v -p codesigning` 查看可用身份。在不纳入 Git 的 `local.properties` 中添加一行 `pinleaf.appleDevelopmentIdentity=证书的40位SHA1指纹` 即可指定默认值。未配置的检出沿用临时签名，可用 `--apple-development` 显式选择开发签名。需要临时签名时，在打包和归档检查命令中都加 `--ad-hoc`，仅影响本次操作，输出到版本目录。

开发签名包包含开发者证书的公开身份信息，仅供本机开发使用。打包不导出私钥、不配置开发者账号、不上传公证。

### 在 Apple Silicon 上一次构建三端

交叉编译 Linux 需提供 x86_64 sysroot，包括 GTK 3、GLib/GIO、Cairo、Pango、GdkPixbuf、ATK、HarfBuzz 和 X11 头文件及可用的动态链接库。确保 `usr/lib/x86_64-linux-gnu/libX11.so` 的链接目标实际存在。直接运行 Gradle 时用 `-PlinuxSysroot=/absolute/path`。脚本接受 `LINUX_SYSROOT` 或 `--linux-sysroot`。Windows 资源工具可通过 `LLVM_RC` 指定。

```sh
export LINUX_SYSROOT="$PWD/tmp/linux-sdk"
python3 -B tools/check.py --all --offline
python3 -B tools/package.py all --offline
python3 -B tools/check.py --all --archives-only
(cd dist/0.4.1 && shasum -a 256 -c *linux*.sha256 *windows*.sha256)
(cd dist/development && shasum -a 256 -c *.sha256)
```

`--all` 会在当前系统上运行本机测试，并交叉链接其他目标的测试二进制和最小宿主。其他系统的运行结果与具体复验方式另见[验收记录](VERIFICATION.md)。

## 代码边界

- [Core](core/) 提供 `captureRegion`、物理像素选区、标注历史、浮动工具条、原生文字输入、MarkI 绘制和最终合成。系统适配只管理一次请求及其覆盖窗。可以传入合成图片验证，无须读取屏幕。
- [独立应用](src/) 管理常驻入口、命令、热键、剪贴板、文件选择器和多张贴图。全局快捷键分别使用 RegisterEventHotKey、RegisterHotKey 和 XGrabKey，不使用全局键盘记录。空闲由系统事件循环驱动。
- [最小宿主](examples/consumer/) 只依赖 `io.github.hshevin:pinleaf-core:0.2.0`。回调在覆盖窗清理后异步返回一次。确认图像由接收方负责 close。嵌入不启动 Pinleaf 进程，不替换宿主的应用委托。
- [平台资源](packaging/) 和[本地工具](tools/) 生成独立应用包。所有应用、托盘和编辑按钮图标均来自本项目的矢量绘制代码。
