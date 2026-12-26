# 更新日志（CHANGELOG）

格式参考 [Keep a Changelog](https://keepachangelog.com/zh-CN/1.1.0/)，版本号遵循语义化版本。

## [v2.1.1] - 2026-12-26

### 新增
- **Windows 7 / Server 2008 R2 兼容模式**：编辑电脑页新增「旧系统兼容（Windows 7 / Server 2008 R2）」开关（`PcProfile.legacyCompat`，默认关，按电脑单独保存）。开启后 `RdpArgs.build()`：
  - 追加 `/tls:enforce:1.0` 与 `/tls:seclevel:0`：FreeRDP 3.27+（本机 3.35）默认要求 TLS 1.2 且安全级别 2，而 Windows 7 默认只启用 TLS 1.0，这是 Win7 打不开的根因；降到 TLS 1.0 + 安全级别 0 后允许握手与旧证书。
  - 安全协商改为 `/sec:nla,tls,rdp`：NLA 不可用时可回退到 TLS 或传统 RDP 安全层（服务器设成“客户端兼容/低”时仍可连接）。
  - 关闭 RemoteFX（不传 `/rfx`）：Win7 未装 RDP 8.x 更新时不支持，画面改走基础位图。
- **会话页适配**：旧系统兼容模式下，分辨率选“跟随手机”时跳过自动/手动动态改分辨率（Win7 不支持 Display Control 通道），不再弹失败提示；更多菜单隐藏“按当前屏幕方向适配桌面”。
- 编辑页开关带说明文案；使用帮助与 `docs/使用说明.txt` 增加 Windows 7 连接说明。

### 说明
- 版本号升至 2.1.1（versionCode 6）；签名与 v2.0.x / v2.1.0 相同，可直接覆盖安装，配置保留（旧配置 `legacy_compat` 缺省为 false）。
- 以上为编译通过 + 源码走查，尚未在真实 Windows 7 机器上实测。

## [v2.1.0] - 2026-12-26

### 新增
- **电脑声音播放（RDP 音频重定向）**：
  - 原生层无需重编：FreeRDP 3.35 Android 客户端库 `libfreerdp-client3.so` 在编译时已启用 `WITH_OPENSLES=ON`（`rdpsnd-client-opensles` 后端 + `libOpenSLES.so` 系统库，无需随 APK 打包或申请权限）。
  - `RdpArgs.build()` 新增 `audio` 参数，开启时追加 `/sound`（注册 rdpsnd 静态 + 动态通道，自动选中 OpenSL ES 后端）与 `/audio-mode:0`（重定向到本地播放）；`ProfileStore` 新增 `audioEnabled`（默认开启）。
- **主界面重构为底部导航三页**（参考主流安卓应用“一个页面一个界面、底部切换”）：
  - `MainActivity` 改为 `BottomNavigationView` + 内容容器，三个独立页面：**电脑**（`PcListFragment`：已保存电脑列表 + 添加按钮）、**设置**（`SettingsFragment`：会话 / 输入 / 声音）、**帮助**（`AboutFragment`：使用帮助 + 版本信息 + GitHub 仓库入口）。
  - Fragment 采用 show/hide 保留各自状态；在“设置”“帮助”页按返回键先回到“电脑”页，再按一次退出。
  - 移除旧的右上角设置/帮助按钮与独立 `SettingsActivity`；设置内容原样迁入 `SettingsFragment`（含 v2.0.2 的指针灵敏度、单指方向锁定、会话屏幕方向、返回键 Esc），并新增「播放电脑声音」开关。
  - 新增资源：`res/menu/bottom_nav.xml`、`res/color/nav_item_color.xml`、`fragment_pc_list.xml`、`fragment_settings.xml`、`fragment_about.xml`。

### 说明
- 版本号升至 2.1.0（versionCode 5）；签名与 v2.0.x 相同，可直接覆盖安装。
- 帮助文案与使用说明补充了声音播放与底部导航的说明。
- 以上改动为编译通过 + 源码走查（已核对 APK 内 `libfreerdp-client3.so` 含 `rdpsnd_opensles` 符号与 `slCreateEngine` 依赖、`libOpenSLES.so` 为 Android 系统库），尚未真机二次实测。

## [v2.0.2] - 2026-12-26

参考 GitHub 上同类开源客户端（aRDP / aFreeRDP、Vento、RustDesk、微软远程桌面）的交互做的体验优化；**原生库未变，纯 Java/Kotlin、布局与文档修改**。

### 新增
- **指针灵敏度可调**（参考 aRDP 的指针速度 / Vento 的精度辅助）：设置 → 输入 → 「指针灵敏度」滑块 0.5×–2.5×（步进 0.1×，默认 1.0×），对「触控板」与「鼠标指针（加速）」两种模式都生效，实时显示倍率。
- **单指方向锁定**（参考 Vento 的 axis locking）：默认开启；单指滑动位移超过阈值后判定主方向（横/纵），把次方向位移压低到 20%，减少斜向误触，仍保留斜向移动能力；设置里可关闭。
- **会话屏幕方向三选一**（参考 aRDP 的 Force Landscape）：设置 → 会话 → 「跟随系统 / 横屏 / 竖屏」。
- **返回键发送 Esc**（参考 aRDP）：默认关闭；开启后连接状态下按系统返回键向电脑发送 Esc，方便退出全屏、关闭对话框；隐藏/显示工具栏仍可用三指轻点。
- 使用帮助新增上述设置与新手指势的说明。

### 修复
- **旧版无视手机旋转锁**：`SessionActivity` 原先在 Manifest 里写死 `screenOrientation="fullSensor"`，用户开了系统“方向锁定”仍会被强制旋转；现改为按设置动态设置 `requestedOrientation`，「跟随系统」走 `UNSPECIFIED`，尊重系统旋转锁；选择「横屏 / 竖屏」时使用 `SENSOR_LANDSCAPE / SENSOR_PORTRAIT`（允许 180° 翻转）。
- 会话中方向、灵敏度设置变更会在下次进入会话时生效，避免中途旋转打断连接。

### 说明
- 版本号升至 2.0.2（versionCode 4）；签名与 v2.0.1 相同，可直接覆盖安装，电脑配置保留。
- 以上改动为编译通过 + 代码走查，尚未在真机上二次实测。

## [v2.0.1] - 2026-12-20

真机实测（v2.0.0 连接真实 Windows 10 成功）后的体验优化；**原生库未变，纯 Java/Kotlin 与界面修改**。

### 新增
- **横竖屏自适应**：「跟随手机」分辨率下，手机旋转后自动通过 RDP 显示控制通道（`/disp` → `SendMonitorLayout`）请求电脑把桌面切换为与新方向匹配的分辨率（如 1080×2400 → 864×1920，2400×1080 → 1920×864），解决“竖屏桌面嵌在横屏里、两侧大黑边”的问题；失败自动重试，电脑不支持时给出中文提示。
- 更多菜单新增「按当前屏幕方向适配桌面」手动触发项（仅「跟随手机」时显示）。
- 连接完成后自动校对一次方向（连接过程中若旋转过手机也会被纠正）。

### 修复 / 优化
- **画面不再被工具栏与按键条遮挡**：`RdpSurfaceView` 新增 `setContentInsets()`，桌面只在顶部工具栏、底部按键条之间的可见区域完整居中显示；隐藏栏位（三指轻点或菜单）后立即恢复全屏显示。
- 桌面分辨率变化（如旋转后电脑改分辨率）时自动复位缩放与平移，避免沿用旧方向的缩放状态。
- 顶部栏 / 按键条尺寸变化（旋转、输入法弹出/收起、系统栏变化）时自动刷新可见区域。
- 修复 `RdpSurfaceView` 可见区域计算中的整数/浮点类型错误（编译问题）。
- 版本号升至 2.0.1（versionCode 3）。

### 已知未验证
- v2.0.1 的旋转自适应在真实 Windows 电脑上的显示效果尚未再次真机验证（逻辑基于 FreeRDP 官方 `android_disp.c` 的 `SendMonitorLayout` 实现与 Windows 10 显示控制通道行为）。

## [v2.0.0] - 2026-12-20

- **完全重写为 RDP 客户端**：移除自研被控端（v1.x），电脑端零安装，直连 Windows 10/11 专业版自带的远程桌面（3389 / NLA / TLS）。
- 首次引入 FreeRDP 3.35.0 原生库（arm64-v8a）+ 全新 Kotlin Material 3 中文界面。
- 三种触摸模式、屏幕按键条与 27 个组合键、输入法直通、外接键鼠、剪贴板双向、证书 SHA-256 指纹固定、画质三档、多电脑配置。
- 首次真机连接真实 Windows 10 专业版成功（见 `docs/screenshots/`）。

## [v1.0.1] / [v1.0.0] - 2026-12-20（已废弃）

- 自研协议方案：Windows Go 被控端（DXGI 截屏推 JPEG）+ Android 客户端。后按要求改为直接使用 Windows 自带远程桌面（RDP）而废弃，代码不再维护。
