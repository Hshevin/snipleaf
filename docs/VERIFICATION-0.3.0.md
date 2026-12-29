# Pinleaf 0.3.0 本地验收

2026 年 12 月 29 日。应用、Core、打包脚本与测试代码对应本地提交 `6503af92f2a391abb501cdedf8b9b571a83a8d7b`。独立应用使用 Kotlin/Native 2.2.21 和 MarkI `bfb22eea851f46af36fb4b34d5a818e0074b68ca`。本次构建输出位于 `dist/0.3.0/`。开工前的 77 个成品文件逐一核对 SHA-256，内容均未改变。[0.2.0 的验收和校验值](VERIFICATION-0.2.0.md)另行保留。

## 测试范围

- macOS 使用合成像素和隐藏 AppKit 面板。独立应用的菜单、贴图和剪贴板使用带测试标记的原生适配器，测试只使用 `NSPasteboard.pasteboardWithUniqueName` 创建的临时粘贴板。区域窗口测试从源码构建独立副本，强制禁止取屏、请求授权和显示面板。
- Linux 和 Windows 的图形操作只发生在本项目的一次性 Debian 虚拟机中。Xvfb 在 1280 × 800 的独立显示器上全屏显示[测试卡](../core/src/nativeTest/kotlin/io/github/hshevin/pinleaf/RenderTest.kt)。交互脚本从校验过的压缩包提取可执行文件，使用客机自己的显示、剪贴板、配置和 Wine 前缀。
- 不读取开发机个人桌面和共享剪贴板，不设置系统权限、开机启动或用户签名。没有安装、推送或发布。macOS 本地包使用临时签名，未经公证，Windows 包未签名。

## 已验证的行为

- **Apple Silicon 开发机**运行 Core 32 项、应用 18 项和隐藏面板 5 项。新增的[隐藏 AppKit 用例](../src/hiddenMacTest/kotlin/pinleaf/InkOverlayTest.kt)通过区域窗口实际的键盘、鼠标和 NSTextField 回调，在输入色值后直接单击确认。再次打开面板，用 Esc 取消后按 P，得到 556 × 576 的选区。抽样验证背景、标注混色及宿主焦点不变。这个测试使用预制 CGImage。
- **私有粘贴板**包含逐像素图片回读、混合文本与 HTML、带空格的文件 URL。贴图前后检查 changeCount 不变，主动选择复制原文后再核对还原内容。
- **Debian 12 与 Wine 11**分别运行 32 项 Core 和 17 项应用原生测试，均通过。Wine 运行 Windows x64 二进制，Debian 使用独立 Xvfb、Openbox 和一次性用户配置。与 macOS 相比，这两端不运行 AppKit 专用测试。
- **隔离 X11**验证左键截图、中键贴图、右键菜单、托盘缺失时的小入口、快捷键冲突回退、另存与快捷保存、失焦选项、锁屏信号及显示变化取消。1×、2× 下验证非零显示器原点。回放、找回和重启恢复用一次性客机配置。
- **测试门户**在 XWayland 分支验证成功、取消、拒绝、无效 URI 和服务不可用，也通过显式 `--paste` 请求复验 XWayland 下的文字贴图。嵌套 Weston 以原生 Wayland 客户端验证贴图、关闭、焦点确认以及另一客户端取回 PNG。所有图片由[测试门户](../tools/isolated/portal.c)提供。

## 新功能的检查方法

1. 按 G 或使用样式菜单的彩色加号打开选色器。Enter 和 Esc 先处理已打开的字段、手势或颜色面板。无效输入不能提交。改变颜色不触发截图输出，不读写剪贴板。用不同尺寸的画布核对小屏面板、透明文字、矩形转角和箭头交界的混色。
2. [隔离测试](../tools/isolated/upgrade.sh)在测试卡上选择 (160, 110) 到 (780, 610)。选中矩形，将 HEX 字段改成 `802052a4`。确认、撤销、重做，再次拖动颜色滑杆后按 Esc。撤销时检查恢复珊瑚红，最终输出检查半透明蓝色。颜色面板、手柄和选区边框不进入图片。
3. 贴出带换行的中英文，核对剪贴板内容未被改写。普通复制应输出两倍分辨率的图片，右键“复制原文”则还原文字。多格式同时存在时，自动模式依次优先使用图片、文件路径、文本和 HTML，指定格式只请求该项。HTML 保持原始标签，文件列表使用不存在的测试路径，绝不读取文件正文。
4. [共享用例](../src/commonTest/kotlin/pinleaf/ClipboardPinTest.kt)检查换行、组合符号、过长内容拒绝、旋转和关闭找回。[会话用例](../src/nativeTest/kotlin/pinleaf/SessionFilesTest.kt)确认即使开启恢复也只恢复图像和显示状态，原文不持久化。图片本身可见文字，敏感内容应保持重启恢复关闭。

## 隔离桌面输出

两个批次覆盖了[隔离运行器](../tools/isolated/run.py)的全部 17 个场景。Windows 首帧修正后，使用最终 Windows 包重新执行了所有涉及独立应用的 Wine 场景。使用[像素比对脚本](../tools/isolated/compare.py)读取受控图案和独立客户端导出的图片，测试结果可与[操作核对表](FEATURES.md)逐项对照。

- 选区 620 × 500。X11 和 Wine 输出逐像素一致。边框上 2,024 个像素都符合 `#802052A4` 与背景的预期混色，通道舍入容差为 2。其余像素没有变化。覆盖窗内的[预览](ink-picker.png)与[最终成图](ink-result.png)单独保存。
- 初次验证时，Wine 的半透明矩形在转角处出现重复叠色，另一次在新贴图打开后观察到白色首帧。修订版改为一次填充半透明边框和箭头，Windows 在完成首次绘制后恢复窗口不透明度。新包打开后首次采样与复制后的第二次采样均和 PNG 的 310,000 个像素完全相同。此项检查无法覆盖两次取样之间的每一个显示帧。
- X11 用 UTF8_STRING、text/html 和 text/uri-list。Wine 中用中文文本、独立 Win32 程序提供的 HTML Format 与 CF_HDROP。逐行确认文字可见，保留了 HTML 标签、中文文件名和空格。原文复制和多格式优先级另由 macOS 私有粘贴板与共享测试覆盖。
- X11 和 Wine 分别核对了 1,024,000 个桌面像素和 389,536 个选区像素，双倍缩放与单倍缩放的选区字节相同。极小贴图保留操作边距，导出严格为 4 × 4 与 3 × 420 像素。两端另存 PNG 各有 2,248 个矩形边框像素变化，选区外控件没有写入。

## 宿主兼容性

[独立构建脚本](../tools/verify-core.sh)从本地提交提取 Core、最小宿主和构建文件，另在私有目录解出一份指定 SHA 的 MarkI，禁用构建缓存。原宿主版本 `bbdceca2ee95d00753bf287cab3460e228c4a0a3` 与 0.3.0 版本均成功离线链接 macOS ARM64、Linux x64 和 Windows x64。三个二进制均只含一个应用入口和一个区域截图入口，未混入独立应用的托盘、全局热键和测试取屏入口。

最小宿主在 GTK 1×、2× 和 Wine 96、192 DPI 下均以一张合成图完成两次连续调用。第一次确认 880 × 528 的选区，第二次取消。另检查立即取消、关闭覆盖窗、剪贴板不变与取消不产生文件。

此处检查的是 Pinleaf 的最小消费工程，没有改动或编译 Rhenium。嵌入入口 `captureRegion`、六色预设、输出图片所有权、清理覆盖层后的一次终态回调保持原约定。

## 复验

在 Apple Silicon 开发机按[构建说明](../README.md)配好 JDK、Kotlin/Native、Gradle 离线缓存和项目专用的 Linux sysroot。旧框架复验需要本项目的 `.deps/marki-<SHA>` 已有对应检出。

```sh
export JAVA_HOME=/opt/homebrew/opt/openjdk@21
export LINUX_SYSROOT="$PWD/tmp/linux-sdk"
python3 -B tools/check.py --all --offline
sh tools/verify-core.sh
sh tools/verify-core.sh bbdceca2ee95d00753bf287cab3460e228c4a0a3
python3 -B tools/package.py all --offline --ad-hoc
python3 -B tools/check.py --all --archives-only --ad-hoc
(cd dist/0.3.0 && shasum -a 256 -c *.sha256)
```

独立客机需要本项目的 `tmp/guest/` 夹具和 `share/` 目录，所需工具和文件见[旧版夹具说明](VERIFICATION-0.2.0.md#可复验步骤)。以下命令会重写该测试目录里的脚本和证据文件。不要在已有的桌面会话中直接运行其中的 shell 脚本。

```sh
python3 -B tools/isolated/run.py
uv run --offline --no-project --with 'pillow>=12.1' python -B tools/isolated/compare.py
```

## 交付文件校验

归档与同目录的解压成品逐文件比对，核对架构、MarkI 锁、许可、使用说明及 SHA-256。macOS ZIP 另行解压后执行严格签名校验和 `--help`，后者在初始化 AppKit、热键或剪贴板之前返回。Windows 检查 x64 GUI、版本及 PerMonitorV2 清单。Linux 检查 ELF、执行权限和归档所有者。

| 文件 | SHA-256 |
| --- | --- |
| Pinleaf-0.3.0-macos-arm64.zip | `3ca10baaa332d5b9f4a51b364cae37d31e6004d51bcc8496ce175c8f499c71ce` |
| Pinleaf-0.3.0-windows-x64.zip | `784e6e8becfa78906a81c08ccda1ea1408ca000c5306db019b1f817a94c8e8de` |
| Pinleaf-0.3.0-linux-x64.tar.gz | `f77f2ec31908072d9b96b99fef1af77cb6daa21484a68a8a8f1f2d6aa23dd0b5` |

## macOS 开发签名版

在同一台 Apple Silicon Mac 上，使用 Xcode 工具链和钥匙串中已有的 Apple Development 证书单独打包到 `dist/development/Pinleaf.app`。从两张同名、同团队证书中选取有效期更长者。签名检查核对 Apple 证书链、开发身份、团队标识和应用标识。本机默认指纹保存在 Git 忽略的 `local.properties` 中，未写入版本库。

两个资源内容不同的 Pinleaf 0.3.0 副本签名后具有不同的 CDHash。两者的指定要求（designated requirement）一致，并且相互通过对方的要求校验。旧临时签名版不匹配该要求。另测了同名证书选择、无效指纹拒绝、解压后的严格验签、启动参数 `--help` 和原成品 150 个文件的完整性。未调用实际取屏或验证系统授权迁移。

`Pinleaf-0.3.0-macos-arm64-development.zip` 的 SHA-256 为 `bd97591be4af06efb1479254982a889ee707706ccf9743546a67a335ba839a0f`。复验命令见[开发签名说明](../README.md#用-xcode-的开发证书签名)。

## 尚未验证

macOS 的真实屏幕录制授权、升级后授权是否沿用、可见菜单栏、全局热键、系统保存对话框和个人桌面取屏均未进行实机交互。权限提示提供当前版本、访达定位和重试入口。Windows 未使用实体机或原生登录桌面。Wayland 仅使用嵌套合成器和测试门户，发行版门户授权、真实混合 DPI 多屏、HDR 和不同输入法仍需在相应环境确认。鼠标穿透和拖边缩放尚未接入。
