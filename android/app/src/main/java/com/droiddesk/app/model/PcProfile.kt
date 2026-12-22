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
    var orientation: String = "auto",
    /** hd（高清/局域网）| balanced（均衡）| saver（省流） */
    var quality: String = "balanced",
    /** 首次连接时固定下来的服务器证书 SHA-256 指纹（十六进制，小写，无冒号）。 */
    var fingerprint: String = "",
    var lastConnected: Long = 0L,
    /** 是否将远程电脑声音播放到手机，默认开启。 */
    var audioEnabled: Boolean = false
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
        put("orientation", orientation)
        put("quality", quality)
        put("fingerprint", fingerprint)
        put("lastConnected", lastConnected)
        put("audioEnabled", audioEnabled)
    }

    companion object {
        val RESOLUTIONS = listOf("fit", "1280x720", "1600x900", "1920x1080")
        val ORIENTATIONS = listOf("auto", "portrait", "landscape")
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
            orientation = o.optString("orientation", "auto").let { if (it in ORIENTATIONS) it else "auto" },
            quality = o.optString("quality", "balanced").let { if (it in QUALITIES) it else "balanced" },
            fingerprint = o.optString("fingerprint"),
            lastConnected = o.optLong("lastConnected", 0L),
            audioEnabled = o.optBoolean("audioEnabled", false)
        )
    }
}