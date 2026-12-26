package com.droiddesk.app.rdp

/** 把 FreeRDP 的错误标识（如 ERRCONNECT_LOGON_FAILURE）翻译成用户看得懂的中文提示。 */
object RdpErrors {
    data class Info(val title: String, val detail: String)

    /** 失败原因是否像“旧系统安全协商不兼容”（Windows 7 只开 TLS 1.0、旧版 CredSSP/NLA 等），用于主动建议打开旧系统兼容。 */
    fun looksLikeLegacySecurityFailure(rawError: String?): Boolean {
        val e = (rawError ?: "").uppercase()
        if (e.isBlank()) return false
        val keys = arrayOf(
            "SECURITY_NEGO", "TLS", "SSL", "CREDSSP", "PROTOCOL_NEGOTIATION", "NEGO_FAILED",
            "HYBRID_REQUIRED", "NTLM", "NLA", "X224", "MCS_CONNECT_INITIAL", "FAILED_TO_NEGOTIATE"
        )
        return keys.any { e.contains(it) }
    }

    fun explain(rawError: String?, certRejected: Boolean = false, loadFailed: Boolean = false, loadError: String? = null): Info {
        if (loadFailed) {
            return Info(
                "远程桌面引擎未加载",
                "APK 中的原生库与当前手机处理器架构不匹配或安装包不完整。" +
                    (if (!loadError.isNullOrBlank()) "\n详细信息：$loadError" else "")
            )
        }
        if (certRejected) {
            return Info("已取消连接", "服务器证书未通过验证，连接已中止。")
        }
        val e = (rawError ?: "").trim().uppercase()
        return when {
            e.contains("LOGON_FAILURE") || e.contains("WRONG_PASSWORD") || e.contains("NO_OR_MISSING_CREDENTIALS") ->
                Info("登录失败", "用户名或密码不正确。\n请检查电脑上的账户名和密码（注意区分大小写），以及是否需要填写域。")
            e.contains("ACCOUNT_LOCKED_OUT") ->
                Info("账户已被锁定", "该账户因多次登录失败被锁定，请稍后再试或到电脑上解锁。")
            e.contains("ACCOUNT_DISABLED") ->
                Info("账户已禁用", "该 Windows 账户处于禁用状态，无法远程登录。")
            e.contains("ACCOUNT_EXPIRED") || e.contains("PASSWORD_EXPIRED") || e.contains("PASSWORD_MUST_CHANGE") || e.contains("PASSWORD_CERTAINLY_EXPIRED") ->
                Info("密码已过期", "该账户的密码已过期，需要先在电脑本地修改密码后再连接。")
            e.contains("ACCOUNT_RESTRICTION") || e.contains("LOGON_TYPE_NOT_GRANTED") || e.contains("INSUFFICIENT_PRIVILEGES") || e.contains("ACCESS_DENIED") ->
                Info("没有远程登录权限", "该账户不允许通过远程桌面登录。\n可在电脑上打开「系统属性 → 远程」确认允许的用户，或检查账户密码是否为空（空密码账户默认不能远程登录）。")
            e.contains("CLIENT_REVOKED") || e.contains("KDC_UNREACHABLE") ->
                Info("身份验证失败", "域账户的凭据校验失败，请检查域填写是否正确，或改用本机账户连接。")
            e.contains("DNS") ->
                Info("找不到这台电脑", "主机名无法解析。\n请直接填写电脑的 IP 地址（可在电脑上运行 ipconfig 查看 IPv4 地址）。")
            e.contains("CONNECT_TRANSPORT_FAILED") || e.contains("CONNECT_FAILED") || e.contains("TLS_CONNECT_FAILED") || e.contains("MCS_CONNECT_INITIAL_ERROR") || e.contains("PRE_CONNECT_FAILED") || e.contains("POST_CONNECT_FAILED") ->
                Info("无法连接到这台电脑", "请依次检查：\n1. 手机和电脑是否连接在同一个局域网（或已通过 VPN 互通）；\n2. 电脑地址和端口（默认 3389）是否正确；\n3. 电脑是否已开启「远程桌面」，防火墙是否放行远程桌面；\n4. 电脑是否已锁屏但仍在运行。\n5. 如果这台电脑是 Windows 7 / Server 2008 R2，请回到编辑页打开「旧系统兼容」。\n\n原始错误：${rawError.orEmpty().ifBlank { "连接失败" }}")
            e.contains("ACTIVATION_TIMEOUT") ->
                Info("连接超时", "电脑没有及时响应。请检查网络状况和电脑是否休眠。")
            e.contains("CONNECT_CANCELLED") ->
                Info("已取消连接", "连接在完成前被取消。")
            e.contains("HYBRID_REQUIRED_BY_SERVER") || e.contains("NTLM_BLOCKED") ->
                Info("身份验证方式不被支持", "电脑要求登录方式与本客户端不兼容。\n原始错误：$rawError")
            e.contains("SECURITY_NEGO_CONNECT_FAILED") || e.contains("TLS") || e.contains("PROTOCOL_NEGOTIATION") ->
                Info("安全协商失败", "电脑的远程桌面安全设置与本客户端不兼容。\n· Windows 10/11：请确认电脑已开启网络级别身份验证（NLA）；\n· Windows 7 / Server 2008 R2：Win7 默认只启用 TLS 1.0，请回到编辑页打开「旧系统兼容（Windows 7 / Server 2008 R2）」，保存后重连。\n原始错误：$rawError")
            else ->
                Info("连接失败", if (rawError.isNullOrBlank()) "无法连接到这台电脑，请检查网络和电脑设置。" else "原始错误：$rawError")
        }
    }
}