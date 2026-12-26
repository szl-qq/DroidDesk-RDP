package com.droiddesk.app.model

import org.json.JSONObject

/** 一台可通过 Windows 自带远程桌面（RDP）连接的电脑配置。 */
data class PcProfile(
    var id: String = "",
    var name: String = "",
    var host: String = "",
    var port: Int = 3389,
    var username: String = "",
    var password: String = "",
    var domain: String = "",
    /** fit（跟随手机屏幕）| 1280x720 | 1600x900 | 1920x1080 */
    var resolution: String = "fit",
    /** hd（高清/局域网）| balanced（均衡）| saver（省流） */
    var quality: String = "balanced",
    /** 旧系统兼容（Windows 7 / Server 2008 R2）：TLS 1.0 + 低安全级别 + 关闭 RemoteFX。 */
    var legacyCompat: Boolean = false,
    /** 首次连接时固定下来的服务器证书 SHA-256 指纹（十六进制，小写，无冒号）。 */
    var fingerprint: String = "",
    var lastConnected: Long = 0L
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("name", name)
        put("host", host)
        put("port", port)
        put("username", username)
        put("password", password)
        put("domain", domain)
        put("resolution", resolution)
        put("quality", quality)
        put("legacy_compat", legacyCompat)
        put("fingerprint", fingerprint)
        put("lastConnected", lastConnected)
    }

    companion object {
        val RESOLUTIONS = listOf("fit", "1280x720", "1600x900", "1920x1080")
        val QUALITIES = listOf("saver", "balanced", "hd")

        fun fromJson(o: JSONObject): PcProfile = PcProfile(
            id = o.optString("id"),
            name = o.optString("name"),
            host = o.optString("host"),
            port = o.optInt("port", 3389).let { if (it in 1..65535) it else 3389 },
            username = o.optString("username"),
            password = o.optString("password"),
            domain = o.optString("domain"),
            resolution = o.optString("resolution", "fit").let { if (it in RESOLUTIONS) it else "fit" },
            quality = o.optString("quality", "balanced").let { if (it in QUALITIES) it else "balanced" },
            legacyCompat = o.optBoolean("legacy_compat", false),
            fingerprint = o.optString("fingerprint"),
            lastConnected = o.optLong("lastConnected", 0L)
        )
    }
}