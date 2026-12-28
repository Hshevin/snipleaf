# Pinleaf Core 0.1.0

一次性的区域截图与标注会话。嵌入方保留自己的主窗口、主循环和应用委托。Core 没有 main、托盘、全局快捷键、桌面贴图服务、剪贴板或历史存储。主机需要 Kotlin/Native 2.2.21 与同一个 MarkI 检出，联调基线见仓库的 `gradle/marki.lock`。

## 接入现有应用

在宿主的 settings 中加入 `includeBuild(file("…/pinleaf/core"))`。宿主只提供一次 MarkI composite。不要同时 include Pinleaf 根项目。将以下依赖放进宿主的 `commonMain.dependencies`。

```kotlin
implementation("io.github.hshevin:pinleaf-core:0.1.0")
```

在 UI 线程初始化 `io.github.hshevin.marki.MainLoop.start()`。宿主自行决定是否暂隐入口、何时恢复目标文档。在用户点击或触发应用内快捷键后调用下列入口。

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
- 快捷键为 R 矩形、A 箭头、B 画笔、T 文字、M 马赛克、V 移动、I 样式、Z/Y 撤销重做、H 收起工具条。原生文字框中回车提交文字，Esc 放弃文字。选区回车或双击确认，Esc 取消。嵌入模式隐藏另存和贴图，快捷键也不触发它们。
- 区域窗标题为“Pinleaf · 截图”。以指针所在屏幕为准，源图等比居中适应窗口。坐标原点在客户区左上。原图选区使用物理像素半开区间。方向键每次 1 像素，Shift 加速，主修饰键调整右下边，Alt 调整左上边。
- 独立应用显式启用 `captureForDesktop` 与 `DesktopTools`，保存和复制由应用宿主处理。普通嵌入方直接使用 `captureRegion`。

## 独立复验

从 Pinleaf 仓库根目录运行。MARKI_SOURCE 指向单独检出的锁定源码，跨编译 Linux 时给 Gradle 附加 `-PlinuxSysroot=/path/to/sdk`。

```sh
./gradlew -p examples/consumer -PmarkiSource="$MARKI_SOURCE" linkDebugExecutableMacosArm64
./gradlew -p core -PmarkiSource="$MARKI_SOURCE" linkDebugTestMacosArm64
mkdir -p tmp/checks
PINLEAF_CHECKS="$PWD/tmp/checks" core/build/bin/macosArm64/debugTest/test.kexe
```

[独立示例](../examples/consumer/) 只引用 Core。在隔离图形桌面中以 `--synthetic --twice` 启动，先在窗口的 15%、15% 至 80%、75% 拖选，按 A 拖箭头、T 单击输入，回车两次，然后在第二次会话按 Esc。可加 `--output=/path/to/test.png` 检查结果。仅示例在明确传入该参数且为合成模式时写文件。加 `--cancel` 可验证发起后立即取消。不加参数时点击“测试图”或由用户主动点击“区域截图”。

## 平台范围

- macOS 14+ 使用 ScreenCaptureKit 确认系统授权。权限属于当前宿主应用，不能由另一个应用的授权代替。宿主无需实现或替换 NSApplicationDelegate。
- Windows x64 使用显示器物理像素与 Win32 无边框窗口。建议宿主清单声明 PerMonitorV2。该库不更改进程级 DPI 感知模式，不安装消息钩子和全局快捷键。
- Linux x64 使用 GTK 3 与 GIO。X11 读取当前显示器。Wayland 与 XWayland 经 [Screenshot 门户](https://flatpak.github.io/xdg-desktop-portal/docs/doc-org.freedesktop.portal.Screenshot.html)交互请求，再按[请求响应](https://flatpak.github.io/xdg-desktop-portal/docs/doc-org.freedesktop.portal.Request.html)接收图像。门户可能自行生成文件，由桌面管理。取消时会关闭未结束的请求。缺门户时返回 Unavailable，不转向 X11 读取。
- 可接受的位图上限沿用 MarkI，单边 32,767 像素、总计 32,000,000 像素。多显示器不拼接，避免跨缩放比例重新采样。门户交付的图像以实际尺寸为准。

在隔离的 Debian 12 客机 Xvfb + Openbox 中，同一个独立宿主在 GTK 1×、2× 和 Wine 11 的 96、192 DPI 下，均确认了含箭头与文字的 880 × 528 合成选区，随后第二次会话按 Esc 取消。此检查未取用真实屏幕内容，不能证明目标系统已经授权截屏。
