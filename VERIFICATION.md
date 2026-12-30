# Pinleaf 0.4.1 macOS 专项验收

2026 年 12 月 30 日。本次只更新 macOS 截图窗口。应用提交为 `581973298fadeb7ae4f866802ebe93771313ae54`。MarkI 版本和嵌入接口 `captureRegion` 保持不变。Windows、Linux 沿用下方的 0.4.0 成品和验收记录。

## 框选前按 Esc

[macOS 窗口适配](core/src/nativeInterop/cinterop/macos.m)直接把按键送到 Pinleaf 的编辑器。旧版仅从截图视图接收普通按键。当 AppKit 的第一响应者是面板本身时，向面板派发 Esc 没有产生取消事件。用只链接系统框架的隐藏面板复现了差异。旧的验证直接调用视图，还紧接着主动取消会话，无法可靠发现这个问题。

修复版先设置键盘响应视图，再显示窗口并请求激活。后台菜单栏应用在用户主动截图并取得冻结画面后请求前台焦点。激活延后时进行一次焦点检查。面板自身接到按键和 AppKit 的取消命令时，交回截图编辑器处理。没有注册全局 Esc，没有增加键盘监听或权限。

- [面板回归测试](core/src/hiddenMacTest/kotlin/io/github/hshevin/pinleaf/HiddenOverlayTest.kt)经过 `NSPanel.sendEvent`。旧代码在未点击且第一响应者为面板时未关闭覆盖层。修复后，首次点击前、拖动中、选区确定后均能单独取消。清理覆盖层后只交付一次取消结果，复制与保存均不得发生。
- [调色测试](src/hiddenMacTest/kotlin/pinleaf/InkOverlayTest.kt)验证第一次 Esc 只放弃调色草稿，再按 P 可正常贴图。另以模拟前台激活的应用和隐藏窗口检查延迟激活，不在隐藏或已关闭状态重新请求焦点。
- `python3 -B tools/check.py --offline` 在 Apple Silicon 上运行 Core 32 项、应用 21 项和隐藏面板 6 项，全部通过。没有使用私人桌面、共享剪贴板或真实的全局热键。用户前台应用与菜单栏之间的实际焦点切换仍待实机确认。
- `sh tools/verify-core.sh bbdceca2ee95d00753bf287cab3460e228c4a0a3` 用旧框架无缓存链接独立的三端最小宿主并核对入口。没有操作 Rhenium 工程。

0.4.1 已使用项目指定的 Apple Development 证书签名，独立应用位于 `dist/0.4.1/development/Pinleaf.app`。解压后的应用通过严格验签和 `--help` 检查。0.4.0 与 0.4.1 的证书指纹和指定要求一致，两版均通过对方的要求校验。原有 `dist/development/` 目录中的 26 个文件逐一核对 SHA-256，均未改变。

`Pinleaf-0.4.1-macos-arm64-development.zip` 的 SHA-256 为 `111223ef115ffb31354f567299108f1cfe293199f0948efa306f5b375dd90644`。

---

# Pinleaf 0.4.0 本地验收

2026 年 12 月 29 日。应用提交为 `3919c0be0a8fe60503e2cc3744f2a635639d18df`，验证脚本更新至 `77b28e7`。构建使用 Kotlin/Native 2.2.21 和 MarkI `603f613ceeae1ae4c8ca74d34e86965fd6654539`。本版完成[操作核对表](docs/FEATURES.md)中的拖边缩放和鼠标穿透。上版的用例、交付文件和签名记录见 [0.3.0 验收](docs/VERIFICATION-0.3.0.md)。

## 本版怎么测

- **八个方向和原图像素**。在[共享测试](src/commonTest/kotlin/pinleaf/PinResizeTest.kt)中，从负坐标起始框分别拖动四边或四角。对照原图检查导出，检查旋转后的取色位置、非等比例窗口的留白、3 × 420 的细长贴图，以及从缩略图拖动再取消的结果。
- **拖动和回退**。[双窗口测试](tools/isolated/pin-edges.sh)在本项目隔离的 X11 桌面上实际截取 400 × 240 的测试图，按 P 贴出。拖动右下角放到 500 × 300。左上角拖到 600 × 360 后按 Esc，检查窗口回到原位和 500 × 300。再拖左边，右边的中点固定。按 0 恢复原始尺寸。
- **穿透与找回**。在 X11 和 Wine 中分别打开两张重叠贴图。给上层按 X，拖动重叠区，仅下层移动。恢复上层焦点按 Esc，再拖动时只有上层移动。另测隐藏重显后可以点击，以及通过常驻菜单恢复之后可以拖动。[状态提示](docs/through.png)和[恢复菜单](docs/restore-input.png)来自本次归档中的 Linux 可执行程序，底图为[合成测试卡](core/src/nativeTest/kotlin/io/github/hshevin/pinleaf/RenderTest.kt)。
- **Wayland**。[独立下层窗口](tools/isolated/weston-pins.sh)在嵌套 Weston 里接收点击。原生 Wayland 贴图经合成器接管拖角后，可见图案宽度由 646 像素变为 534 像素。同一位置在开启穿透前由贴图接收，开启后由下层窗口收到。位置、实际窗框大小与取消行为由合成器决定，贴图按比例居中。

## 实际像素

[像素比对](tools/isolated/compare.py)使用另一客户端取回的 PNG 和合成图案。下列结果均来自 Linux 及 Windows 归档的实际程序。

| 操作 | 两端结果 |
| --- | --- |
| 贴图等比例缩放 | 从 400 × 240 放到 600 × 360 后复制，仍然是 400 × 240。全部 96,000 个像素与原始截图一致。 |
| 2 倍显示缩放 | GTK 2× 和 Wine 192 DPI 下，将 752 × 518 的贴图拖到 940 × 648，复制结果与原始选区的 389,536 个像素完全一致。 |
| 开启鼠标穿透 | 提示只影响底部 40 像素内的区域。1.9 秒的提示自动消失后，在点击下层前比对整张贴图，全部像素与原图一致。 |
| 极窄贴图 | 4 × 4 和 3 × 420 两张图片均能移动，输出没有额外边距。 |
| 自定义半透明色 | 620 × 500 的选区中，2,024 个边框像素符合预期混色，单通道容差为 2。其余像素不变。撤销、重做、放弃第二次调色均有效。 |

## 运行环境

- **Apple Silicon 实机**运行 Core 32 项、应用 21 项、隐藏 AppKit 覆盖窗 5 项，全部通过。[原生适配测试](src/nativeInterop/cinterop/macos-test.h)向隐藏的 NSPanel 投递合成事件，验证宽高变化、取消恢复、重置、穿透标志、恢复菜单、重建及临时粘贴板。覆盖窗只使用预制图像。没有对私人桌面取屏或发送输入，没有读写共享剪贴板。
- **虚拟环境**使用 Pinleaf 专用的一次性 Debian 客机。所有交互运行在独立的 Xvfb、嵌套 Weston 或 Wine 前缀里。测试脚本校验归档 SHA-256 后提取 Linux 和 Windows 程序，置入客机，程序只接触客机中的测试图、剪贴板、门户和配置。Debian 和 Wine 11 各运行 32 项 Core 和 20 项应用测试，全部通过。

两个批次覆盖了[隔离运行器](tools/isolated/run.py)的全部 19 个场景。补充穿透提示消失的像素检查后，重复执行了一次双窗口场景。最终全量像素比对通过。

- X11 验证托盘入口、无托盘时的小窗口、热键冲突回退、原点为 (640, 0) 的显示器以及布局变化自动取消。客机锁屏信号分别在请求前、等待中与编辑期间触发。
- 测试门户验证成功、取消、拒绝、无效 URI 和服务不可用。嵌套 Weston 还验证标注后贴图、Esc 关闭及另一客户端取回 PNG。
- X11 和 Wine 检查截图、文字与折线编辑、取色、旋转镜像、快存、回放、找回及可选的重启恢复。另存 PNG 只有 2,248 个矩形边框像素发生改变，未混入控件。

## 嵌入宿主

[独立构建检查](tools/verify-core.sh)从提交归档中仅提取 Core 和最小消费工程，再分别解出当前 MarkI 和原有的 `bbdceca2ee95d00753bf287cab3460e228c4a0a3`。两次无构建缓存的离线构建都链接了 macOS ARM64、Linux x64 和 Windows x64。检查确认每个二进制只有一个程序主入口和一个区域截图入口，未引入独立应用的全局热键或托盘代码。

首次运行时，临时消费工程没有继承顶层 Gradle 的堆内存配置，发生 Java 堆内存不足。验收脚本已在临时目录内复制项目的 Gradle 配置，改成逐个目标编译后复验通过。未修改用户的 Gradle 设置或其他项目。

[GTK](tools/isolated/consumer.sh) 1×、2× 和 [Wine](tools/isolated/win-consumer.sh) 96、192 DPI 下，最小宿主第一次调用得到 880 × 528 的合成选区，第二次返回取消。立即取消两次、关闭窗口、剪贴板保持不变和取消不生成文件均已验证。

本版未改动 `core/`、`captureRegion` 契约或最小宿主源码。没有构建或操作 Rhenium。

## 交付与签名

macOS 开发签名应用位于 `dist/development/Pinleaf.app`。使用当前项目指定的 Xcode Apple Development 证书。0.3.0 与 0.4.0 的证书指纹和指定要求一致，两版都通过了对方的要求校验。测试未更改开发者账户、钥匙串访问设置或录屏权限。macOS 开发签名未公证，Windows 未签名。没有安装或推送。

归档检查核对了解压后每个文件、架构、MarkI 锁、许可及说明。macOS ZIP 解压后再次验签并运行 `--help`，在桌面功能启动前返回。Linux 检查 ELF 和执行权限，Windows 检查 x64 GUI、版本及 PerMonitorV2 清单。旧开发签名应用备份在 `dist/0.3.0/development/Pinleaf.app`，旧压缩包保留在原位。按备份位置复核，升级前记录的 172 个文件 SHA-256 全部一致。

| 本地文件（相对于 dist） | SHA-256 |
| --- | --- |
| development/Pinleaf-0.4.0-macos-arm64-development.zip | `47db01a94936dc59acf0a728706c6330ab8ac74aa37a417c3429ebfdca72a0e0` |
| 0.4.0/Pinleaf-0.4.0-windows-x64.zip | `eb41084f3817d7c31439130313f64383d8c3c24277bf05081a569cbeb31d453a` |
| 0.4.0/Pinleaf-0.4.0-linux-x64.tar.gz | `7a168453116b2a07c133209db8925da34446d82a55f1d867fb146de25e96122d` |

## 复验

按[构建说明](README.md)准备 JDK、Gradle、Kotlin/Native 和项目专用 sysroot。独立宿主检查读取当前提交，需要在项目私有的 `.deps/marki-<SHA>` 中已有相应的框架检出。

```sh
export JAVA_HOME=/opt/homebrew/opt/openjdk@21
export LINUX_SYSROOT="$PWD/tmp/linux-sdk"
python3 -B tools/check.py --all --offline
sh tools/verify-core.sh
sh tools/verify-core.sh bbdceca2ee95d00753bf287cab3460e228c4a0a3
python3 -B tools/check.py --all --archives-only
```

[隔离运行器](tools/isolated/run.py)需要本项目的 [Debian 客机夹具](docs/VERIFICATION-0.2.0.md#可复验步骤)，会重写客机共享测试目录中的脚本和证据文件。不要在日常桌面直接运行客机脚本。仅复验本版新增的两项可在运行器后追加 `pin-edges weston-pins`。完整像素比对依赖全部场景的输出。

```sh
python3 -B tools/isolated/run.py
uv run --offline --no-project --with 'pillow>=12.1' python -B tools/isolated/compare.py
```

## 尚未验证

macOS 的录屏授权沿用、前台菜单栏、真实窗口之间的点击穿透、系统保存窗口和全局热键尚未在用户桌面操作。Windows 使用 Wine，未在原生 Windows 登录会话验证。Wayland 使用测试门户，未测试实际发行版授权流程。物理多屏混合缩放、HDR 和不同输入法仍需在对应环境确认。
