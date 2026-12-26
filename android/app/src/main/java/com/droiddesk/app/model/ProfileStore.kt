package com.droiddesk.app.model

import android.content.Context
import com.droiddesk.app.util.SecretVault
import org.json.JSONArray
import java.util.UUID

/** 使用 SharedPreferences 持久化电脑列表和全局设置。 */
object ProfileStore {
    private const val PREFS = "droiddesk_rdp_prefs"
    private const val KEY_PCS = "pcs"
    private const val KEY_DEFAULT_QUALITY = "default_quality"
    private const val KEY_SHOW_STATS = "show_stats"
    private const val KEY_KEEP_AWAKE = "keep_awake"
    private const val KEY_CLIPBOARD = "clipboard"
    private const val KEY_INVERT_SCROLL = "invert_scroll"
    private const val KEY_PHYSICAL_DEVICE_LAYOUT = "physical_device_layout"
    private const val KEY_POINTER_SENSITIVITY = "pointer_sensitivity"
    private const val KEY_AXIS_LOCK = "axis_lock"
    private const val KEY_SESSION_ORIENTATION = "session_orientation"
    private const val KEY_BACK_AS_ESC = "back_as_esc"
    private const val KEY_AUDIO_ENABLED = "audio_enabled"
    private const val KEY_TOUCH_MODE = "touch_mode"
    private const val KEY_AUTO_RECONNECT = "auto_reconnect"
    private const val KEY_PASS_ENC = "pass_enc"

    const val ORIENT_AUTO = "auto"
    const val ORIENT_LANDSCAPE = "landscape"
    const val ORIENT_PORTRAIT = "portrait"

    private fun prefs(ctx: Context) =
        ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun loadProfiles(ctx: Context): MutableList<PcProfile> {
        val out = mutableListOf<PcProfile>()
        val raw = prefs(ctx).getString(KEY_PCS, null) ?: return out
        var migratedPlaintext = false
        try {
            val arr = JSONArray(raw)
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val p = PcProfile.fromJson(o)
                val enc = o.optString(KEY_PASS_ENC, "")
                if (enc.isNotEmpty()) {
                    // 密文解不开（例如换机恢复备份）时留空，进入会话会提示重新输入密码
                    p.password = SecretVault.decrypt(enc) ?: ""
                } else if (p.password.isNotEmpty()) {
                    // 旧版本明文密码：读取后立即触发一次加密迁移
                    migratedPlaintext = true
                }
                if (p.host.isNotBlank() && p.id.isNotBlank()) out.add(p)
            }
        } catch (_: Exception) {
            // 数据损坏时忽略，避免启动闪退
        }
        if (migratedPlaintext) {
            try {
                saveProfiles(ctx, out)
            } catch (_: Exception) {
            }
        }
        return out
    }

    fun saveProfiles(ctx: Context, list: List<PcProfile>) {
        val arr = JSONArray()
        for (p in list) {
            val o = p.toJson()
            if (p.password.isNotEmpty()) {
                val enc = SecretVault.encrypt(p.password)
                if (enc.isNotEmpty()) {
                    o.put("password", "")
                    o.put(KEY_PASS_ENC, enc)
                }
            }
            arr.put(o)
        }
        prefs(ctx).edit().putString(KEY_PCS, arr.toString()).apply()
    }

    fun addOrUpdate(ctx: Context, profile: PcProfile) {
        val list = loadProfiles(ctx)
        val idx = list.indexOfFirst { it.id == profile.id }
        if (idx >= 0) list[idx] = profile else list.add(profile)
        saveProfiles(ctx, list)
    }

    fun delete(ctx: Context, id: String) {
        val list = loadProfiles(ctx)
        list.removeAll { it.id == id }
        saveProfiles(ctx, list)
    }

    fun getById(ctx: Context, id: String): PcProfile? = loadProfiles(ctx).firstOrNull { it.id == id }

    fun newId(): String = UUID.randomUUID().toString()

    // ---- 全局设置 ----
    fun defaultQuality(ctx: Context): String {
        val v = prefs(ctx).getString(KEY_DEFAULT_QUALITY, "balanced") ?: "balanced"
        return if (v in PcProfile.QUALITIES) v else "balanced"
    }

    fun setDefaultQuality(ctx: Context, v: String) {
        prefs(ctx).edit().putString(KEY_DEFAULT_QUALITY, if (v in PcProfile.QUALITIES) v else "balanced").apply()
    }

    fun showStats(ctx: Context): Boolean = prefs(ctx).getBoolean(KEY_SHOW_STATS, false)

    fun setShowStats(ctx: Context, v: Boolean) {
        prefs(ctx).edit().putBoolean(KEY_SHOW_STATS, v).apply()
    }

    fun keepAwake(ctx: Context): Boolean = prefs(ctx).getBoolean(KEY_KEEP_AWAKE, true)

    fun setKeepAwake(ctx: Context, v: Boolean) {
        prefs(ctx).edit().putBoolean(KEY_KEEP_AWAKE, v).apply()
    }

    fun clipboardEnabled(ctx: Context): Boolean = prefs(ctx).getBoolean(KEY_CLIPBOARD, true)

    fun setClipboardEnabled(ctx: Context, v: Boolean) {
        prefs(ctx).edit().putBoolean(KEY_CLIPBOARD, v).apply()
    }

    fun invertScroll(ctx: Context): Boolean = prefs(ctx).getBoolean(KEY_INVERT_SCROLL, false)

    fun setInvertScroll(ctx: Context, v: Boolean) {
        prefs(ctx).edit().putBoolean(KEY_INVERT_SCROLL, v).apply()
    }

    fun physicalDeviceLayout(ctx: Context): Boolean =
        prefs(ctx).getBoolean(KEY_PHYSICAL_DEVICE_LAYOUT, false)

    fun setPhysicalDeviceLayout(ctx: Context, v: Boolean) {
        prefs(ctx).edit().putBoolean(KEY_PHYSICAL_DEVICE_LAYOUT, v).apply()
    }

    // ---- v2.0.2 体验优化（参考 aRDP / Vento 等开源客户端）----

    /** 指针灵敏度倍率，0.5x ~ 2.5x，默认 1.0x。 */
    fun pointerSensitivity(ctx: Context): Float =
        prefs(ctx).getFloat(KEY_POINTER_SENSITIVITY, 1.0f).coerceIn(0.5f, 2.5f)

    fun setPointerSensitivity(ctx: Context, v: Float) {
        prefs(ctx).edit().putFloat(KEY_POINTER_SENSITIVITY, v.coerceIn(0.5f, 2.5f)).apply()
    }

    /** 单指滑动方向锁定（减少斜向误触），默认开启。 */
    fun axisLock(ctx: Context): Boolean = prefs(ctx).getBoolean(KEY_AXIS_LOCK, true)

    fun setAxisLock(ctx: Context, v: Boolean) {
        prefs(ctx).edit().putBoolean(KEY_AXIS_LOCK, v).apply()
    }

    /** 会话屏幕方向：auto / landscape / portrait。 */
    fun sessionOrientation(ctx: Context): String {
        val v = prefs(ctx).getString(KEY_SESSION_ORIENTATION, ORIENT_AUTO) ?: ORIENT_AUTO
        return if (v == ORIENT_LANDSCAPE || v == ORIENT_PORTRAIT) v else ORIENT_AUTO
    }

    fun setSessionOrientation(ctx: Context, v: String) {
        val safe = if (v == ORIENT_LANDSCAPE || v == ORIENT_PORTRAIT) v else ORIENT_AUTO
        prefs(ctx).edit().putString(KEY_SESSION_ORIENTATION, safe).apply()
    }

    /** 连接后按系统返回键改为向电脑发送 Esc，默认关闭。 */
    fun backAsEsc(ctx: Context): Boolean = prefs(ctx).getBoolean(KEY_BACK_AS_ESC, false)

    fun setBackAsEsc(ctx: Context, v: Boolean) {
        prefs(ctx).edit().putBoolean(KEY_BACK_AS_ESC, v).apply()
    }

    /** 播放电脑声音（RDP 音频重定向到手机），默认开启。 */
    fun audioEnabled(ctx: Context): Boolean = prefs(ctx).getBoolean(KEY_AUDIO_ENABLED, true)

    fun setAudioEnabled(ctx: Context, v: Boolean) {
        prefs(ctx).edit().putBoolean(KEY_AUDIO_ENABLED, v).apply()
    }

    /** 上次使用的触摸模式（direct / trackpad / pointer），进入会话时恢复。 */
    fun touchMode(ctx: Context): String {
        val v = prefs(ctx).getString(KEY_TOUCH_MODE, "direct") ?: "direct"
        return if (v == "trackpad" || v == "pointer") v else "direct"
    }

    fun setTouchMode(ctx: Context, v: String) {
        val safe = if (v == "trackpad" || v == "pointer") v else "direct"
        prefs(ctx).edit().putString(KEY_TOUCH_MODE, safe).apply()
    }

    /** 连接中断线后自动重连（最多 2 次），默认开启。 */
    fun autoReconnect(ctx: Context): Boolean = prefs(ctx).getBoolean(KEY_AUTO_RECONNECT, true)

    fun setAutoReconnect(ctx: Context, v: Boolean) {
        prefs(ctx).edit().putBoolean(KEY_AUTO_RECONNECT, v).apply()
    }
}
