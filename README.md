# DroidDesk RDP · 远程桌面（安卓）

> 仿微软「远程桌面」的安卓客户端：**电脑端不装任何程序**，直接连接 Windows 10/11 专业版自带的远程桌面服务（RDP，TCP 3389），v2.1.1 起兼容 Windows 7 / Server 2008 R2（旧系统兼容模式）。
> 内置开源 [FreeRDP](https://github.com/FreeRDP/FreeRDP) 引擎，Material 3 中文界面，手机触控 + 外接键鼠全支持。

[![Platform](https://img.shields.io/badge/Android-7.0%2B%20(arm64--v8)-3DDC84?logo=android&logoColor=white)](#系统要求)
[![Engine](https://img.shields.io/badge/FreeRDP-3.35.0-blue)](#技术栈)
[![Version](https://img.shields.io/badge/version-v2.2.0-orange)](CHANGELOG.md)
[![License](https://img.shields.io/badge/license-Apache--2.0%20%2F%20MPL--2.0-lightgrey)](LICENSE)

---

## 特性

- **零电脑端**：直接连接 Windows 自带的远程桌面（`TermService` / 3389），无需安装被控端；兼容 NLA（CredSSP）与 TLS，开启“仅允许使用网络级别身份验证”的电脑也能连。
- **安全与省心（v2.2.0）**：保存的密码改用 Android 系统密钥库（Keystore）AES-256-GCM 加密存储；连接旧系统因安全协商失败时自动弹窗建议「开启兼容并重试」；断线自动重连 2 次（可关）；记住上次触摸模式；支持自定义分辨率（如 1366x768）；状态栏显示会话时长。
- **Windows 7 兼容（v2.1.1）**：编辑电脑打开「旧系统兼容（Windows 7 / Server 2008 R2）」开关后，强制 TLS 1.0、降低 OpenSSL 安全级别、允许回退 RDP 安全层并关闭 RemoteFX，可连接只开 TLS 1.0 的 Win7 / Server 2008 R2 远程桌面。
- **电脑声音播放（v2.1.0）**：内置 FreeRDP 的 OpenSL ES 音频后端，通过 RDP 音频重定向（`/sound` + `/audio-mode:0`）把 Windows 上播放的音乐、视频、系统提示音实时送到手机扬声器/耳机；可在「设置 → 会话 → 播放电脑声音」关闭。
- **底部导航三页（v2.1.0）**：首页改为底部导航——「电脑」「设置」「帮助」，一个页签一个独立界面（Fragment 切换、保留各自状态），在非“电脑”页按返回键先回到电脑页。
- **证书指纹固定**：首次连接弹窗展示主机、端口、证书 CN / 颁发者 / SHA-256 指纹，确认后固定在配置里；指纹变化会重新告警。
- **三种触摸模式**（顶栏一键切换）
  - **直接触摸**：点哪点哪；轻点=左键，长按 0.4s 后拖动=按住左键拖拽，双指轻点=右键，双指长按=中键，双指滑动=滚轮，双指捏合=缩放（1–5×），放大后单指拖动或三指拖动=平移。
  - **触控板**：单指滑动移指针，轻点=左键，快速轻点两下并按住=拖拽，双指点按=右键，双指滑动=滚轮。
  - **鼠标指针（加速）**：在触控板基础上按速度自动加速（0.9–2.8×），慢滑精准、快滑跨屏。
- **屏幕按键条 + 组合键面板**：`Esc Tab Ctrl Alt Shift Win ← ↑ ↓ → ⌫ Del Enter`；Ctrl/Alt/Shift/Win 支持“点一下按一次”和“长按锁定”；27 个常用组合键（`Ctrl+C/V/X/Z/Y/A/S/F/P/W/T/N`、`Alt+Tab`、`Alt+F4`、`Alt+←/→`、`Win+D/E/R/L/Tab`、`Ctrl+Shift+Esc`、`Ctrl+Shift+N`、`PrintScreen`、`F5`、`F11` 等）；方向键/退格/删除支持长按连发。
- **输入法直通**：点键盘按钮呼出手机输入法，中文/英文直接上屏到电脑（退格、回车、方向键同样生效）。
- **外接键鼠**：蓝牙 / USB 键盘鼠标即插即用（左/中/右键、滚轮、悬停）。
- **剪贴板双向**：手机复制 → 电脑 `Ctrl+V`；电脑复制文字 → 自动同步到手机剪贴板（可关闭）。
- **横竖屏自适应（v2.0.1）**：分辨率设为“跟随手机”时，旋转屏幕会自动请求电脑把桌面改成与新方向一致的分辨率，不再出现竖屏桌面嵌在横屏里的两侧大黑边；电脑不支持动态调整时也有提示。
- **画面不被遮挡（v2.0.1）**：桌面自动避开顶部工具栏与底部按键条；三指轻点或「⋮ → 隐藏工具栏和按键栏」可进入全屏沉浸。
- **指针手感可调（v2.0.2，参考 aRDP / Vento）**：设置里可调「指针灵敏度」0.5×–2.5×（步进 0.1×）；默认开启「单指方向锁定」，滑动时锁定主方向、次方向只保留 20% 位移，减少斜向误触，手指微抖也不容易跑偏。
- **会话屏幕方向可选（v2.0.2，参考 aRDP「强制横屏」）**：设置里可选 跟随系统 / 横屏 / 竖屏；「跟随系统」会尊重手机本身的旋转锁定（旧版强制 fullSensor 会无视旋转锁，已修），躺卧玩手机可固定横屏防误转。
- **返回键发送 Esc（v2.0.2，参考 aRDP）**：可选开启，连接后按系统返回键直接向电脑发 Esc；隐藏/显示工具栏改用三指轻点。
- **画质三档**：高清（RemoteFX + 壁纸/主题/动画）/ 均衡（RemoteFX + 精简特效）/ 省流（纯位图 + 关闭特效）。
- **多台电脑管理**：配置保存在本机，支持多套配置、分辨率（跟随手机 / 1280×720 / 1600×900 / 1920×1080）、默认画质等设置。

## 实测截图

真机连接真实 Windows 10 专业版的会话截图（v2.0.0；当时竖屏桌面旋转到横屏后的黑边问题，已在 v2.0.1 中修复）：

![实测截图](docs/screenshots/实测连接截图-v2.0.0.jpg)

## 下载安装

- 最新安装包：[`release/DroidDesk-RDP-v2.2.0.apk`](release/DroidDesk-RDP-v2.2.0.apk)（17,220,414 字节 ≈ 16.4 MB，v2.2.0，可直接覆盖旧版本安装，配置保留）
  - SHA-256：`b60f10baef109611de63ade15772c0258a2c797d91df2f7a23b16718696a1735`
  - 签名：Android 调试签名（v2 方案），APK Signature Scheme v2；证书 SHA-256 `136c02fe…cf96f91`
  - 可从 GitHub Releases 下载同一文件
- 也可以自行构建，见下方「构建」。

## 系统要求

| 端 | 要求 |
|---|---|
| 手机 | Android 7.0（API 24）及以上，**arm64-v8a**（2016 年以后的 64 位手机），约 40 MB 存储 |
| 电脑 | Windows 10 / 11 **专业版 / 企业版 / 教育版**（家庭版不带远程桌面服务端），已启用“远程桌面”，登录账户设置了密码；Windows 7 SP1 / Server 2008 R2 专业版及以上需在编辑电脑时打开「旧系统兼容」 |
| 网络 | 手机与电脑在同一局域网（或经 VPN / 端口映射互通）；电脑防火墙放行远程桌面 |

## 使用步骤

1. 电脑：`设置 → 系统 → 远程桌面 → 启用远程桌面`；`cmd → ipconfig` 记下 IPv4 地址（如 `192.168.1.9`）；`whoami` 查看用户名。
2. 手机安装 APK，打开后点 `+ 添加电脑`：地址、用户名、密码（电脑登录密码）、分辨率（可选预设或自定义 宽x高）、画质 → `保存并连接`。连接 Windows 7 时打开「旧系统兼容（Windows 7 / Server 2008 R2）」并选固定分辨率（连接失败时应用也会弹窗提示一键开启）。
3. 首次连接核对证书弹窗 → `信任并继续`。
4. 连上后就是电脑桌面。顶部有返回、模式切换、键盘、更多；底部是按键条。电脑上的声音会从手机播放。
5. 首页底部是导航栏：「电脑」（已保存的电脑列表）/「设置」/「帮助」（使用帮助与版本信息），左右滑动点按即可切换页面。
6. 更详细的图文步骤、手势表、常见问题见 [`docs/使用说明.txt`](docs/使用说明.txt)。

> 注意：Windows 客户端版同一时间只允许一个交互会话，手机连接后电脑本机会锁屏（Windows 机制）；断开后在电脑输入密码解锁即可。
> 合法提示：请只连接你本人拥有或已获得明确授权的电脑与账户。

## 技术栈

| 组件 | 说明 |
|---|---|
| 协议引擎 | FreeRDP 3.35.0（`stable-3.0` 分支，commit `61927fa`）官方 Android JNI 层，NDK r26b 交叉编译为 `arm64-v8a` 动态库后内置进 APK |
| 加密 | OpenSSL 4.0.1（静态/动态交叉编译）；禁用 FFmpeg / OpenH264 / MediaCodec / Opus / WebP / JPEG / PNG / cJSON，画面走 RDP 传统位图与 RemoteFX（纯软件解码） |
| URI 解析 | uriparser 1.0.2 |
| UI | Kotlin 1.9.24 + AndroidX + Material 3，ViewBinding；主界面为底部导航（BottomNavigationView）+ 三个 Fragment（`PcListFragment` / `SettingsFragment` / `AboutFragment`）；自绘桌面视图 `RdpSurfaceView` 处理位图绘制、缩放平移、指针绘制与全部手势 |
| 构建 | AGP 8.5.2 / Gradle 8.7 / JDK 17 / compileSdk 34 / minSdk 24 |

### 仓库结构

```
DroidDesk-RDP/
├── android/                 安卓 Gradle 工程（可直接用 Android Studio 打开）
│   └── app/src/main/
│       ├── java/com/droiddesk/app/           自研 UI 与业务（Kotlin）
│       │   ├── model/        电脑配置模型与本地存储
│       │   ├── rdp/          RDP 参数拼装、错误码中文化
│       │   └── ui/           主界面 / 编辑 / 设置 / 帮助 / 会话 / 自绘桌面视图 / 输入法桥
│       ├── java/com/freerdp/freerdpcore/     JNI 封装 LibFreeRDP.java（重写精简版）与 KeyboardMapper.java
│       ├── jniLibs/arm64-v8a/                预编译 FreeRDP 原生库（7 个 .so）
│       └── res/                              布局、主题、图标
├── native/                  原生库构建补丁（OpenSSL 并行度）+ FreeRDP 官方 Android JNI C 源码存档
├── docs/                    使用说明、构建说明、测试与缺陷报告、设计方案、截图
├── release/                 发行物（APK、发布说明）
├── scripts/                 构建脚本、一键发布到 GitHub 脚本
└── .github/workflows/       GitHub Actions 自动构建 APK
```

## 构建

### 仅重新打 APK（不需重编原生库）

环境：JDK 17、Android SDK（platform 34、build-tools 34）。仓库已带 `.so`，直接：

```bash
cd android
./gradlew :app:assembleDebug
# 产物：android/app/build/outputs/apk/debug/app-debug.apk
```

或安装 Android Studio 打开 `android/` 目录即可。

Windows 一键构建：`powershell -ExecutionPolicy Bypass -File scripts/build-apk.ps1`
Linux/macOS：`bash scripts/build-apk.sh`

### 重新编译 FreeRDP 原生库

需要 Linux x86_64 构建机 + Android NDK r26b + CMake ≥ 3.22 + Ninja + Perl。要点（完整命令与坑位见 [`docs/构建说明.md`](docs/构建说明.md)）：

1. `git clone --depth 1 -b stable-3.0 https://github.com/FreeRDP/FreeRDP.git`
2. 打补丁 `native/ExternalOpenSSL.cmake.patch`（官方脚本 `make -j` 不限并行，在 2 核 4 GB 机器上会 fork 上千个 clang 把机器打死，改为 `-j2`）
3. CMake 配置 `client/Android/Studio/freeRDPCore/src/main/cpp`，关闭 FFmpeg/OpenH264/Opus/WebP/JPEG/PNG/cJSON/MediaCodec，开启 OpenSSL
4. **构建时限定 `PKG_CONFIG_LIBDIR=<安卓前缀>/lib/pkgconfig`、清空 `PKG_CONFIG_PATH`**，否则内层 CMake 会误用宿主机 pkg-config 找到 x86_64 的 json-c 而链接失败
5. 把 `jniLibs/arm64-v8a/lib/` 与 `build-arm64/libfreerdp-android.so` 中的 7 个运行时 `.so` 拷入 `android/app/src/main/jniLibs/arm64-v8a/`

脚本：`bash scripts/build-native.sh`（需按本机改路径变量）。

## 发布到 GitHub

仓库已初始化好本地 Git 提交，并附带一键发布脚本（会创建公开仓库并推送 `main` 分支，同时打 `v2.2.0` 标签）：

- Windows：`powershell -ExecutionPolicy Bypass -File scripts/publish-to-github.ps1 -RepoName DroidDesk-RDP`
- Linux/macOS：`bash scripts/publish-to-github.sh DroidDesk-RDP`

脚本使用 `gh` CLI（未登录会先走浏览器设备码登录）或你自己已登录的 git 凭据。

## 已知限制

1. 仅支持 `arm64-v8a`（未编译 `armeabi-v7a`）；APK 为调试签名。
2. 不含 H.264 硬/软解码，复杂视频、3D 游戏帧率有限；局域网办公、网页、文档类足够。
3. 不支持发送 `Ctrl+Alt+Del`（RDP 协议不允许远程注入安全注意序列），可用组合键面板里的 `Ctrl+Shift+Esc` 打开任务管理器。
4. 电脑地址/用户名保存在应用私有 SharedPreferences；密码自 v2.2.0 起用 Android Keystore AES-256-GCM 加密后存放（旧版明文密码首次读取时自动迁移加密）。换机恢复备份后因密钥不同会要求重新输入密码；请仍给手机设置锁屏密码。
5. 动态改分辨率依赖电脑的“显示控制”通道（Windows 10/11 专业版支持）；不支持的电脑会在旋转时提示，可断开重连或用固定分辨率。
6. 当前版本尚未在多种机型/系统版本上做兼容性测试。
7. 会话屏幕方向、指针灵敏度、方向锁定、声音开关等设置修改后，对下一次进入的会话生效（已连接的会话重新进入即可）。
8. Windows 7 兼容模式：需 Win7 SP1，且只支持基础位图（关闭 RemoteFX）、不支持动态改分辨率（屏幕方向变化后不会自动重设桌面大小）；Win7 若关闭了 NLA 仍可经 RDP 安全层回退连接，但建议开启 NLA + 账户密码；家庭版/家庭普通版仍无远程桌面服务端。
9. 暂不支持“麦克风重定向”（手机麦克风送到电脑）；声音播放走 RDP 标准 PCM 重定向，局域网流畅，低带宽网络下约占用 1–1.5 Mbps（可在设置里关闭声音）。

## 贡献

欢迎 Issue / PR：手势体验、平板与折叠屏适配、H.264 解码加速（MediaCodec）、armeabi-v7a、更多系统残留问题反馈都可以。
提交前请先跑一次 `./gradlew :app:assembleDebug` 确认可编译。

## 免责声明

- 本项目为非官方第三方开源客户端，与 Microsoft 无关联；「Windows」「Microsoft」「Remote Desktop」是 Microsoft Corporation 的商标。
- 本项目仅实现公开的 RDP 协议客户端，不包含、不提供任何绕过身份认证、破解或其他非法功能。
- 请仅在遵守当地法律法规及微软软件许可协议的前提下，连接你本人拥有或已获得明确授权的设备与账户；使用者自行承担因使用或误用造成的一切后果。

## 许可

- 项目整体：**Apache License 2.0**，见 [`LICENSE`](LICENSE)。
- 文件级例外：`android/app/src/main/java/com/freerdp/freerdpcore/services/LibFreeRDP.java`（基于 aFreeRDP 的同名文件重写）、`KeyboardMapper.java` 等 FreeRDP 衍生文件保留各自原始许可（MPL 2.0 / Apache 2.0），文件头已注明。
- 第三方组件许可与链接方式见 [`THIRD-PARTY-NOTICES.md`](THIRD-PARTY-NOTICES.md)。