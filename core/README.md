# Pinleaf Core 0.2.0

一次性的区域截图与标注会话。嵌入方保留自己的主窗口、主循环和应用委托。默认的 `captureRegion` 不读写剪贴板、截图历史或文件，不安装全局快捷键、托盘或贴图服务。主机需要 Kotlin/Native 2.2.21 与同一个 MarkI 检出，独立应用的联调基线见仓库的 `gradle/marki.lock`。

独立应用 0.3.0 通过 `DesktopTools.colorPanel` 注入新版 MarkI 选色器。`captureRegion` 的签名、六色预设、确认和取消行为保持不变，嵌入宿主无需提供选色器或剪贴板服务。

![隐藏 AppKit 面板绘制的合成选区、箭头、中文标注与宿主确认按钮](../docs/embedded.png)

这张图来自隐藏的 AppKit 测试面板，使用注入的合成底图。确认回调只交付裁剪后的 956 × 504 像素，不含图中的工具条、边框、遮罩和尺寸提示。

## 接入现有应用

在宿主的 settings 中加入 `includeBuild(file("…/pinleaf/core"))`。宿主只提供一次 MarkI composite。不要同时 include Pinleaf 根项目。将以下依赖放进宿主的 `commonMain.dependencies`。

```kotlin
implementation("io.github.hshevin:pinleaf-core:0.2.0")
```

在宿主完成桌面和 DPI 初始化后，在 UI 线程调用 `io.github.hshevin.marki.MainLoop.start()`。由宿主管理应用内快捷键、暂隐入口、恢复窗口、复核目标文档和保存。Core 只管理本次覆盖窗，结束时在条件允许的情况下将焦点交还给原先可见的窗口。用户点击或触发应用内快捷键后调用以下入口。

```kotlin
import io.github.hshevin.pinleaf.CaptureResult
import io.github.hshevin.pinleaf.CaptureSession
import io.github.hshevin.pinleaf.captureRegion

val session: CaptureSession = captureRegion(confirmLabel = "做成卡片") { result ->
    when (result) {
        is CaptureResult.Confirmed -> result.image.use { image ->
            // 先核实宿主目标仍有效，再消费选区。image 是独立的物理像素位图。
            println("${image.width} × ${image.height}")
        }
        CaptureResult.Cancelled -> Unit
        is CaptureResult.PermissionDenied -> println(result.message)
        is CaptureResult.Unavailable -> println(result.message)
        is CaptureResult.Failed -> println(result.message)
    }
}
```

- 始终在宿主 UI 线程发起、取消和接收。宿主继续原来的 NSApplication、GTK 3 或 Win32 消息循环。Windows 需要 DispatchMessage 处理 MarkI 消息窗。无须运行另一个应用或自行泵送第二个事件循环。
- 窗口关闭、文档切换或请求过期时调用 `session.cancel()`，重复调用安全。取消立即关闭覆盖层和未交付的位图。原主循环继续运行时，清理后的下一轮 UI 消息仅交付一次结果。一个进程只允许一个活动覆盖层，重复请求收到 Unavailable。
- Confirmed.image 归接收方。即使目标已关闭也必须 close。若要移交其他线程，需串行使用并让最终所有者 close。原始冻结图、未完成标注、工具条和遮罩均不会交给宿主。
- 测试可传 `frozen = yourRasterImage`。调用时立即移交该图的所有权，取消、忙碌和失败时同样由 Core 关闭。合成入口不访问屏幕内容或请求权限。停用测试参数后，必须由用户主动触发系统截屏。
- 快捷键为 R 矩形、A 箭头、L 直线或折线、B 画笔、T 文字、M 马赛克、V 移动、I 样式、Z/Y 撤销重做、H 收起工具条。原生文字框中回车提交文字，Esc 放弃文字。选区回车或双击确认，Esc 取消。嵌入模式隐藏另存和贴图，快捷保存、中键贴图、复制色值与截图回放也不会触发操作。
- 框选前或拖动中可用 WASD 逐个原图像素微移准星。按住 Alt 或 Option 可手动查看放大镜，Shift 切换 RGB 与 HEX。选区内用 ⌘ 或 Ctrl 点选标注，或撤销再重做，随后拖动手柄修改。E 修改选中文字，四角缩放，圆点旋转，按住 Shift 拖角回正。右键可先结束当前图形。
- 区域窗标题为“Pinleaf · 截图”。系统取屏以指针所在屏幕为准，源图等比居中适应窗口。坐标原点在客户区左上。原图选区使用物理像素半开区间。指针拖到屏幕最右或最下时，边界会贴到图像的末端。方向键每次 1 像素，Shift 加速，主修饰键调整右下边，Alt 调整左上边。
- 宿主想用自己的操作条时，实现 [HostBar](src/commonMain/kotlin/io/github/hshevin/pinleaf/HostBar.kt) 并调用 `captureRegion(bar)`。Pinleaf 负责把条放在选区旁边、转发指针和按键、在 `Effect.Input` 时打开原生输入框。宿主负责画条、保存选择和配色（`Skin`）。标注工具在 `bar.tools` 为真时另起一行显示，不含确认和取消。确认后从条里读回选择。只复制图片时在 `confirmed` 里写剪贴板，这时覆盖层还拿着键盘，Wayland 只在这时接受。
- 带 `HostBar` 的截图是安静的。Mac 上不激活宿主，也不会把宿主的窗口带到前面，键盘离开覆盖层时取消。Windows 和 Linux 结束后把前台还给原来的窗口。
- `Confirmed.area` 是选区在桌面上的位置，单位与系统窗口坐标相同（Mac 的 y 为 AppKit 坐标取负），可用来判断截的是哪个窗口。
- 独立应用显式启用 `captureForDesktop` 与 `DesktopTools`，保存和复制由应用宿主处理。普通嵌入方直接使用 `captureRegion`。
- `DesktopTools` 可提供 `quickSave`、`copyColor` 和 `cancelOnBlur`。快捷保存失败时保留编辑状态。回放缓存默认为零，由独立应用在输出真正成功后调用 `replay.remember`，只接收已合成的选区副本，退出时由独立应用关闭。默认嵌入不创建回放缓存，AppKit / GTK / Win32 的控制权始终留在宿主。

## 独立复验

从 Pinleaf 仓库根目录运行。MARKI_SOURCE 指向宿主单独检出的锁定源码。下面采用根构建解析过的 MarkI，跨编译 Linux 时给 Gradle 附加 `-PlinuxSysroot=/path/to/sdk`。

```sh
./gradlew help
export MARKI_SOURCE="$PWD/.deps/marki-$(cat gradle/marki.lock)"
./gradlew -p examples/consumer -PmarkiSource="$MARKI_SOURCE" linkDebugExecutableMacosArm64
./gradlew -p core -PmarkiSource="$MARKI_SOURCE" linkDebugTestMacosArm64
mkdir -p tmp/checks
PINLEAF_CHECKS="$PWD/tmp/checks" core/build/bin/macosArm64/debugTest/test.kexe
```

Apple Silicon 环境可在仓库根目录设置好 `LINUX_SYSROOT` 后运行 `sh tools/verify-core.sh`。脚本只提取当前提交里的 Core、独立示例、Wrapper、构建属性与依赖锁，再单独提取 MarkI 的锁定提交。离线关闭构建缓存，链接三个目标并检查入口和桌面集成符号，临时副本用完即删除。若本项目私有依赖目录已缓存旧版，可运行 `sh tools/verify-core.sh bbdceca2ee95d00753bf287cab3460e228c4a0a3` 验证旧宿主兼容性。

[独立示例](../examples/consumer/) 只引用 Core。在隔离图形桌面中以 `--synthetic --twice` 启动，先在 1280 × 800 的合成图上从 (160, 96) 拖到 (1040, 624)，按 A 拖箭头、T 单击输入，回车两次，然后在第二次会话按 Esc。按等比缩放后的内容矩形换算位置，需加上左右或上下留白。可加 `--output=/path/to/test.png` 检查结果。仅示例在明确传入该参数且为合成模式时写文件。加 `--cancel` 可验证发起后立即取消。不加参数时点击“测试图”或由用户主动点击“区域截图”。

在 Apple Silicon 上运行根目录的 `python3 -B tools/check.py` 会在本项目独立临时目录里执行一轮 `-PverifyHiddenMac=true` 隐藏面板测试，将独立应用的调色面板仅加入测试副本。正常 Core 的构建目录不受此测试开关影响。这个选项仅在独立构建 Core 时生效。测试使用合成 RasterImage、内存 CGImage 和拒绝结果，禁用系统截图和前台显示。正常宿主、独立示例和正式应用均使用常规构建。

## 平台范围

- macOS 14+ 使用 ScreenCaptureKit 确认系统授权。权限属于当前宿主应用，不能由另一个应用的授权代替。宿主无需实现或替换 NSApplicationDelegate。
- Windows x64 使用显示器物理像素与 Win32 无边框窗口。建议宿主清单声明 PerMonitorV2，在创建任何窗口（包括消息窗）前完成 DPI 初始化。该库不更改进程级 DPI 感知模式，不安装消息钩子和全局快捷键。真实截屏要求调用线程处在可访问的当前交互桌面。传入 `frozen` 时使用本线程活动窗口所在显示器，找不到则使用主显示器，无需打开输入桌面、读取指针或取得全局前台焦点。合成测试可用窗口类 `io.github.hshevin.pinleaf.Region.v1` 和子控件 `EDIT` 定位本进程窗口。
- Linux x64 使用 GTK 3 与 GIO。X11 读取当前显示器。Wayland 与 XWayland 经 [Screenshot 门户](https://flatpak.github.io/xdg-desktop-portal/docs/doc-org.freedesktop.portal.Screenshot.html)交互请求，再按[请求响应](https://flatpak.github.io/xdg-desktop-portal/docs/doc-org.freedesktop.portal.Request.html)接收图像。门户可能自行生成文件，由桌面管理。取消时会关闭未结束的请求。缺门户时返回 Unavailable，不转向 X11 读取。
- 可接受的位图上限沿用 MarkI，单边 32,767 像素、总计 32,000,000 像素。多显示器不拼接，避免跨缩放比例重新采样。门户交付的图像以实际尺寸为准。

在隔离的 Debian 12 客机 Xvfb + Openbox 中，同一个独立宿主在 GTK 1×、2× 和 Wine 11 的 96、192 DPI 下，均确认了含箭头与文字的 880 × 528 合成选区，随后第二次会话按 Esc 取消。此检查未取用真实屏幕内容，不能证明目标系统已经授权截屏。
