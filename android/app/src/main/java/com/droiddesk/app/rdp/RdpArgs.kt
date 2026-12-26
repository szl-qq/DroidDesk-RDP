package com.droiddesk.app.rdp

import com.droiddesk.app.model.PcProfile
import java.util.Locale
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** 把一台电脑的配置翻译成 FreeRDP 的命令行参数数组。 */
object RdpArgs {
    private const val TAG = "DroidDesk-RDP"

    /** 解析最终的桌面分辨率（宽、高）。"fit" 时按手机屏幕比例折算，长边不超过 1920。 */
    fun resolveDesktopSize(profile: PcProfile, phoneW: Int, phoneH: Int): Pair<Int, Int> {
        val fixed = Regex("^(\\d{3,4})x(\\d{3,4})$").matchEntire(profile.resolution)
        if (fixed != null) {
            val w = fixed.groupValues[1].toIntOrNull() ?: 1280
            val h = fixed.groupValues[2].toIntOrNull() ?: 720
            return w to h
        }
        val sw = max(phoneW, 1)
        val sh = max(phoneH, 1)
        val longSide = max(sw, sh)
        val scale = if (longSide > 1920) 1920f / longSide else 1f
        var w = (sw * scale).roundToInt() / 2 * 2
        var h = (sh * scale).roundToInt() / 2 * 2
        // Windows 桌面最小 800x600；极端窄屏时按比例补足短边
        if (min(w, h) < 600) {
            val k = 600f / min(w, h)
            w = ((w * k).roundToInt() / 2 * 2).coerceAtMost(2560)
            h = ((h * k).roundToInt() / 2 * 2).coerceAtMost(2560)
        }
        return w.coerceAtLeast(800) to h.coerceAtLeast(600)
    }

    fun build(
        profile: PcProfile,
        phoneW: Int,
        phoneH: Int,
        clipboard: Boolean,
        audio: Boolean = true,
        legacyCompat: Boolean = profile.legacyCompat,
        logLevel: String = "WARN"
    ): Array<String> {
        val (w, h) = resolveDesktopSize(profile, phoneW, phoneH)
        val args = ArrayList<String>(32)
        args.add(TAG) // argv[0]
        args.add("/gdi:sw")
        args.add("/v:" + profile.host.trim())
        args.add("/port:" + profile.port)
        if (profile.username.isNotEmpty()) args.add("/u:" + profile.username)
        if (profile.domain.isNotEmpty()) args.add("/d:" + profile.domain.trim())
        if (profile.password.isNotEmpty()) args.add("/p:" + profile.password)
        args.add(String.format(Locale.US, "/size:%dx%d", w, h))
        args.add("/bpp:32")
        if (legacyCompat) {
            // 旧系统兼容（Windows 7 / Server 2008 R2，RDP 7.1）：
            //  · FreeRDP 3.27+（本机 3.35）默认安全级别 2 且最低 TLS 1.2，而 Windows 7 默认只开 TLS 1.0
            //    → 强制 TLS 1.0 并把 OpenSSL 安全级别降到 0（允许旧版自签证书/弱一点的密钥）
            //  · 同时提供 NLA / TLS，并允许回退到传统 RDP 安全层（服务器设为“低/客户端兼容”时仍可连）
            //  · Win7 不支持 RemoteFX，画面走基础位图
            args.add("/sec:nla,tls,rdp")
            args.add("/tls:enforce:1.0")
            args.add("/tls:seclevel:0")
        } else {
            // 同时提供 NLA（CredSSP）与 TLS：电脑开启“仅允许使用网络级别身份验证”时走 NLA，关闭时自动退回 TLS
            args.add("/sec:nla,tls")
        }
        args.add("/network:auto")

        // 画质档位说明：本版本不含 H.264 硬件/软件解码器，因此不使用 /gfx（GFX 管线主要面向 H.264 视频流），
        // 统一走传统位图与 RemoteFX（软件解码，兼容性最好）两条路径：
        //   hd（高清）   = RemoteFX + 保留壁纸/主题/动画
        //   balanced     = RemoteFX + 关闭壁纸/动画（默认）
        //   saver（省流）= 纯位图 + 关闭全部特效，最省流量、兼容性最高
        val allowRfx = !legacyCompat
        when (profile.quality) {
            "hd" -> {
                if (allowRfx) args.add("/rfx")
                args.add("+wallpaper")
                args.add("+themes")
                args.add("+aero")
                args.add("+window-drag")
                args.add("+menu-anims")
                args.add("+fonts")
            }
            "saver" -> {
                args.add("-wallpaper")
                args.add("-themes")
                args.add("-aero")
                args.add("-window-drag")
                args.add("-menu-anims")
                args.add("-fonts")
            }
            else -> {
                if (allowRfx) args.add("/rfx")
                args.add("-wallpaper")
                args.add("+themes")
                args.add("-aero")
                args.add("-window-drag")
                args.add("-menu-anims")
                args.add("+fonts")
            }
        }

        if (clipboard) args.add("+clipboard")
        // 音频：原生库 libfreerdp-client3.so 已内置 OpenSL ES 播放后端（rdpsnd-client-opensles），
        // 无需额外 .so 或 Android 权限。/sound 注册 rdpsnd 静态+动态通道（自动选中 opensles），
        // /audio-mode:0 表示“重定向到本地”（手机扬声器/耳机播放）。
        if (audio) {
            args.add("/sound")
            args.add("/audio-mode:0")
        }
        args.add("/disp")
        args.add("/kbd:unicode:on")
        args.add("/log-level:" + logLevel)
        return args.toTypedArray()
    }

    /** 用于日志：隐藏密码。 */
    fun mask(args: Array<String>): String = args.joinToString(" ") { a ->
        if (a.startsWith("/p:")) "/p:***" else a
    }
}