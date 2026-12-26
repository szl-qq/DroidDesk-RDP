package com.droiddesk.app.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.graphics.Bitmap
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.util.DisplayMetrics
import android.util.Log
import android.view.HapticFeedbackConstants
import android.view.KeyEvent
import android.view.View
import android.view.WindowManager
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.GridLayout
import android.widget.LinearLayout
import android.widget.PopupMenu
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.droiddesk.app.R
import com.droiddesk.app.databinding.ActivitySessionBinding
import com.droiddesk.app.model.PcProfile
import com.droiddesk.app.model.ProfileStore
import com.droiddesk.app.rdp.RdpArgs
import com.droiddesk.app.rdp.RdpErrors
import com.freerdp.freerdpcore.services.LibFreeRDP
import com.freerdp.freerdpcore.utils.KeyboardMapper
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import java.util.Locale
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * 远程桌面会话页：负责建立 RDP 连接、渲染来自 FreeRDP 的画面、发送鼠标/键盘/剪贴板事件。
 */
class SessionActivity : AppCompatActivity(),
    LibFreeRDP.EventListener,
    LibFreeRDP.UIEventListener,
    RdpSurfaceView.Callback,
    RemoteInputEditText.Listener,
    KeyboardMapper.KeyProcessingListener {

    companion object {
        private const val TAG = "RdpSession"
        private const val EXTRA_PROFILE_ID = "profile_id"
        private const val MAX_AUTO_RETRY = 2
        private const val AUTO_RETRY_DELAY_MS = 1500L

        fun intent(ctx: Context, profileId: String): Intent =
            Intent(ctx, SessionActivity::class.java).putExtra(EXTRA_PROFILE_ID, profileId)
    }

    private enum class Phase { CONNECTING, CONNECTED, DISCONNECTING, ENDED }

    private lateinit var binding: ActivitySessionBinding
    private lateinit var profile: PcProfile

    private val mainHandler = Handler(Looper.getMainLooper())
    private val kbMapper = KeyboardMapper()
    private val frameCounter = AtomicInteger(0)

    @Volatile
    private var phase = Phase.ENDED

    @Volatile
    private var instance = 0L

    /** 桌面位图：只由 RDP 线程创建/替换并写入像素，UI 线程只读绘制。 */
    @Volatile
    private var surfaceBitmap: Bitmap? = null

    private var mode = TouchMode.DIRECT
    private var rdpW = 0
    private var rdpH = 0
    private var lastRate = 0
    private var statsRunning = false
    private var disconnectRequested = false
    private var imeVisible = false
    private var barsVisible = true

    /** 最近一次向电脑申请（或电脑实际生效）的桌面分辨率，用于旋转时避免重复请求。 */
    private var requestedW = 0
    private var requestedH = 0

    /** 已连接起始时间（用于状态栏显示会话时长）。 */
    @Volatile
    private var connectedAt = 0L

    /** 断线自动重连：已尝试次数；每次连接成功清零。 */
    @Volatile
    private var autoRetryCount = 0

    /** 每次进入会话只主动建议一次“旧系统兼容”。 */
    private var legacyPrompted = false

    private val autoRetryRunnable = Runnable {
        if (isFinishing || isDestroyed) return@Runnable
        if (!disconnectRequested && phase == Phase.ENDED) reconnect()
    }

    // 证书确认（阻塞 RDP 线程，等待主线程对话框结果）
    @Volatile
    private var certLatch: CountDownLatch? = null
    @Volatile
    private var certAccepted = false

    // 底部按键条
    private val modifierButtons = HashMap<Int, TextView>()
    private var activeRepeat: Runnable? = null

    private val statsRunnable = object : Runnable {
        override fun run() {
            if (!statsRunning) return
            val n = frameCounter.getAndSet(0)
            lastRate = n
            updateStatsText()
            mainHandler.postDelayed(this, 1000)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivitySessionBinding.inflate(layoutInflater)
        setContentView(binding.root)

        val id = intent.getStringExtra(EXTRA_PROFILE_ID)
        val p = if (id != null) ProfileStore.getById(this, id) else null
        if (p == null) {
            Toast.makeText(this, "电脑配置不存在", Toast.LENGTH_SHORT).show()
            finish()
            return
        }
        profile = p
        // 恢复上次使用的触摸模式（直接触摸 / 触控板 / 鼠标加速）
        mode = when (ProfileStore.touchMode(this)) {
            "trackpad" -> TouchMode.TRACKPAD
            "pointer" -> TouchMode.POINTER
            else -> TouchMode.DIRECT
        }

        applySessionOrientation()
        setupWindow()
        setupUi()
        setupInsets()

        if (!LibFreeRDP.isLoaded()) {
            showErrorOverlay(RdpErrors.explain("", loadFailed = true, loadError = LibFreeRDP.getLoadError()), canRetry = false)
            return
        }

        kbMapper.init(this)
        kbMapper.reset(this)
        kbMapper.setPhysicalKeyboardDeviceLayout(ProfileStore.physicalDeviceLayout(this))

        binding.surface.callback = this
        binding.surface.invertScroll = ProfileStore.invertScroll(this)
        binding.surface.pointerSensitivity = ProfileStore.pointerSensitivity(this)
        binding.surface.axisLock = ProfileStore.axisLock(this)
        binding.surface.mode = mode
        binding.imeInput.listener = this

        LibFreeRDP.setEventListener(this)

        ensurePasswordThenConnect()
    }

    /** 会话屏幕方向：跟随系统（尊重手机旋转锁）/ 固定横屏 / 固定竖屏。 */
    private fun applySessionOrientation() {
        requestedOrientation = when (ProfileStore.sessionOrientation(this)) {
            ProfileStore.ORIENT_LANDSCAPE -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
            ProfileStore.ORIENT_PORTRAIT -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
            else -> ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        }
    }

    private fun setupWindow() {
        if (ProfileStore.keepAwake(this)) {
            window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
        window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_UNSPECIFIED or WindowManager.LayoutParams.SOFT_INPUT_ADJUST_NOTHING)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            window.attributes = window.attributes.apply {
                layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }
        WindowCompat.setDecorFitsSystemWindows(window, false)
        val controller = WindowInsetsControllerCompat(window, window.decorView)
        controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        controller.hide(WindowInsetsCompat.Type.systemBars())
    }

    private fun setupUi() {
        binding.tvTitle.text = profile.name.ifBlank { profile.host }
        binding.btnMode.text = mode.shortLabel
        binding.tvStats.visibility = if (ProfileStore.showStats(this)) View.VISIBLE else View.GONE

        binding.btnBack.setOnClickListener { disconnectAndFinish() }
        binding.btnMode.setOnClickListener { cycleMode() }
        binding.btnKeyboard.setOnClickListener { toggleIme() }
        binding.btnMore.setOnClickListener { showMoreMenu(it) }
        binding.btnRetry.setOnClickListener { reconnect() }
        binding.btnCancel.setOnClickListener { disconnectAndFinish() }

        buildKeyBar()

        // 顶部栏 / 底部按键条尺寸变化时，重新告诉画面可见区域，避免桌面被遮挡
        val layoutListener = View.OnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> updateSurfaceInsets() }
        binding.topBar.addOnLayoutChangeListener(layoutListener)
        binding.bottomPanel.addOnLayoutChangeListener(layoutListener)

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() { handleBack() }
        })
    }

    /** 把顶部工具栏、底部按键条实际占用的高度同步给自绘视图，桌面只在其间的可见区域完整显示。 */
    private fun updateSurfaceInsets() {
        val top = if (binding.topBar.visibility == View.VISIBLE) binding.topBar.height else 0
        val bottom = if (binding.bottomPanel.visibility == View.VISIBLE) binding.bottomPanel.height else 0
        binding.surface.setContentInsets(0, top, 0, bottom)
    }

    private fun setupInsets() {
        val baseTop = binding.topBar.paddingTop
        val baseBottom = binding.bottomPanel.paddingBottom
        ViewCompat.setOnApplyWindowInsetsListener(binding.root) { _, insets ->
            val cut = insets.getInsets(WindowInsetsCompat.Type.displayCutout())
            val ime = insets.getInsets(WindowInsetsCompat.Type.ime())
            val nav = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            val top = maxOf(cut.top, 0)
            val bottom = maxOf(cut.bottom, nav.bottom, ime.bottom)
            binding.topBar.setPadding(binding.topBar.paddingLeft, baseTop + top, binding.topBar.paddingRight, binding.topBar.paddingBottom)
            binding.bottomPanel.setPadding(binding.bottomPanel.paddingLeft, binding.bottomPanel.paddingTop, binding.bottomPanel.paddingRight, baseBottom + bottom)
            val nowIme = ime.bottom > 0
            if (nowIme != imeVisible) {
                imeVisible = nowIme
                binding.bottomPanel.visibility = if (imeVisible || !barsVisible) View.GONE else View.VISIBLE
            }
            binding.root.post { updateSurfaceInsets() }
            insets
        }
        ViewCompat.requestApplyInsets(binding.root)
    }

    // ---------------------------------------------------------------------------------------
    // 连接流程
    // ---------------------------------------------------------------------------------------

    private fun phoneSize(): Pair<Int, Int> {
        // 布局完成后以根视图尺寸为准（旋转后能立即拿到新方向的尺寸）
        val rw = binding.root.width
        val rh = binding.root.height
        if (rw > 0 && rh > 0) return rw to rh
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val b = windowManager.currentWindowMetrics.bounds
            b.width() to b.height()
        } else {
            val dm = DisplayMetrics()
            @Suppress("DEPRECATION")
            windowManager.defaultDisplay.getRealMetrics(dm)
            dm.widthPixels to dm.heightPixels
        }
    }

    private fun ensurePasswordThenConnect() {
        if (profile.password.isEmpty()) {
            val input = EditText(this).apply {
                inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
                hint = "Windows 登录密码"
                setSingleLine(true)
            }
            val wrap = LinearLayout(this).apply {
                setPadding(dp(24), dp(8), dp(24), 0)
                addView(input)
            }
            MaterialAlertDialogBuilder(this)
                .setTitle("输入密码")
                .setMessage("请输入电脑账户 ${profile.username} 的登录密码")
                .setView(wrap)
                .setCancelable(false)
                .setNegativeButton("取消") { _, _ -> finish() }
                .setPositiveButton("连接") { _, _ ->
                    profile.password = input.text?.toString().orEmpty()
                    ProfileStore.addOrUpdate(this, profile)
                    if (profile.password.isEmpty()) {
                        Toast.makeText(this, "密码不能为空", Toast.LENGTH_SHORT).show()
                        finish()
                    } else {
                        connectNow()
                    }
                }
                .show()
        } else {
            connectNow()
        }
    }

    private fun connectNow() {
        if (instance != 0L) return
        if (!LibFreeRDP.isLoaded()) {
            showErrorOverlay(RdpErrors.explain("", loadFailed = true, loadError = LibFreeRDP.getLoadError()), canRetry = false)
            return
        }
        phase = Phase.CONNECTING
        certAccepted = false
        lastCertFailed = false
        disconnectRequested = false
        requestedW = 0
        requestedH = 0
        showConnectingOverlay()

        val (sw, sh) = phoneSize()
        val args = RdpArgs.build(profile, sw, sh, ProfileStore.clipboardEnabled(this), ProfileStore.audioEnabled(this), profile.legacyCompat)
        Log.i(TAG, "connecting: " + RdpArgs.mask(args))

        val inst = LibFreeRDP.newInstance(applicationContext)
        if (inst == 0L) {
            phase = Phase.ENDED
            showErrorOverlay(RdpErrors.explain("", loadFailed = true, loadError = "native instance = 0"), canRetry = true)
            return
        }
        instance = inst
        LibFreeRDP.setUIEventListener(inst, this)
        if (!LibFreeRDP.parseArguments(inst, args)) {
            Log.e(TAG, "parseArguments failed: " + RdpArgs.mask(args))
            releaseInstance(inst)
            phase = Phase.ENDED
            showErrorOverlay(RdpErrors.Info("启动参数无效", "连接参数没有被远程桌面引擎接受，请检查用户名、地址和分辨率设置。"), canRetry = false)
            return
        }
        Thread({
            try {
                LibFreeRDP.connect(inst)
            } catch (t: Throwable) {
                Log.e(TAG, "connect thread crashed", t)
                if (inst == instance) {
                    phase = Phase.ENDED
                    mainHandler.post {
                        if (!isFinishing && !isDestroyed) {
                            if (disconnectRequested) finishQuietly() else showErrorOverlay(
                                RdpErrors.Info("连接失败", "远程桌面引擎异常：" + (t.message ?: t.javaClass.simpleName)),
                                canRetry = true
                            )
                        }
                    }
                }
            }
        }, "rdp-connect").start()
    }

    private fun reconnect() {
        mainHandler.removeCallbacks(autoRetryRunnable)
        val old = instance
        instance = 0L
        phase = Phase.ENDED
        if (old != 0L) {
            LibFreeRDP.setUIEventListener(old, null)
            releaseInstance(old)
        }
        surfaceBitmap = null
        connectNow()
    }

    private fun releaseInstance(inst: Long) {
        if (inst == 0L) return
        Thread({
            try {
                LibFreeRDP.freeInstance(inst)
            } catch (t: Throwable) {
                Log.w(TAG, "freeInstance failed", t)
            }
        }, "rdp-release").start()
    }

    private fun disconnectAndFinish() {
        disconnectRequested = true
        mainHandler.removeCallbacks(autoRetryRunnable)
        val inst = instance
        if (inst != 0L && (phase == Phase.CONNECTED || phase == Phase.CONNECTING)) {
            phase = Phase.DISCONNECTING
            binding.progress.visibility = View.VISIBLE
            binding.overlayButtons.visibility = View.GONE
            binding.overlay.visibility = View.VISIBLE
            binding.tvOverlayTitle.text = "正在断开…"
            binding.tvOverlayDetail.text = ""
            try {
                LibFreeRDP.disconnect(inst)
            } catch (t: Throwable) {
                Log.w(TAG, "disconnect failed", t)
            }
            mainHandler.postDelayed({ finishQuietly() }, 2500)
        } else {
            finishQuietly()
        }
    }

    private fun finishQuietly() {
        if (isFinishing || isDestroyed) return
        finish()
        @Suppress("DEPRECATION")
        overridePendingTransition(0, 0)
    }

    private fun handleBack() {
        if (imeVisible) {
            hideIme()
        } else if (binding.overlay.visibility == View.VISIBLE && phase == Phase.ENDED) {
            disconnectAndFinish()
        } else if (phase == Phase.CONNECTED && instance != 0L && ProfileStore.backAsEsc(this)) {
            // 参考 aRDP：连接后把系统返回键当作 Esc 发给电脑，减少找 Esc 的操作
            tapKey(0x1B)
            binding.surface.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
        } else {
            toggleBars()
        }
    }

    private fun toggleBars() {
        barsVisible = !barsVisible
        binding.topBar.visibility = if (barsVisible) View.VISIBLE else View.GONE
        binding.bottomPanel.visibility = if (barsVisible && !imeVisible) View.VISIBLE else View.GONE
        updateSurfaceInsets()
    }

    // ---------------------------------------------------------------------------------------
    // 遮罩 / 状态提示
    // ---------------------------------------------------------------------------------------

    private fun showConnectingOverlay() {
        binding.overlay.visibility = View.VISIBLE
        binding.progress.visibility = View.VISIBLE
        binding.overlayButtons.visibility = View.GONE
        binding.tvOverlayTitle.text = "正在连接…"
        binding.tvOverlayDetail.text = "${profile.host}:${profile.port}\n正在登录并协商远程桌面会话"
    }

    private fun showErrorOverlay(info: RdpErrors.Info, canRetry: Boolean) {
        binding.overlay.visibility = View.VISIBLE
        binding.progress.visibility = View.GONE
        binding.overlayButtons.visibility = View.VISIBLE
        binding.btnRetry.visibility = if (canRetry) View.VISIBLE else View.GONE
        binding.btnCancel.text = "返回"
        binding.tvOverlayTitle.text = info.title
        binding.tvOverlayDetail.text = info.detail
    }

    private fun showDisconnectedOverlay() {
        binding.overlay.visibility = View.VISIBLE
        binding.progress.visibility = View.GONE
        binding.overlayButtons.visibility = View.VISIBLE
        binding.btnRetry.visibility = View.VISIBLE
        binding.btnCancel.text = "返回"
        binding.tvOverlayTitle.text = "连接已断开"
        binding.tvOverlayDetail.text = "与 ${profile.name.ifBlank { profile.host }} 的远程桌面会话已结束。\n可能是网络中断，或电脑上的会话被注销/被其他设备接管。"
    }

    /** 断线后等待片刻自动重连（最多 MAX_AUTO_RETRY 次），期间显示遮罩，可点「取消」退出。 */
    private fun showAutoRetryOverlay(attempt: Int) {
        binding.overlay.visibility = View.VISIBLE
        binding.progress.visibility = View.VISIBLE
        binding.overlayButtons.visibility = View.VISIBLE
        binding.btnRetry.visibility = View.GONE
        binding.btnCancel.text = "取消"
        binding.tvOverlayTitle.text = "连接已断开"
        binding.tvOverlayDetail.text = "与 ${profile.name.ifBlank { profile.host }} 的连接中断了。\n正在自动重连（第 $attempt/$MAX_AUTO_RETRY 次）…"
    }

    /** 安全协商类失败且未开启旧系统兼容时，主动提示一键开启并重试（典型场景：连接 Windows 7）。 */
    private fun maybeSuggestLegacy(raw: String, certRejected: Boolean) {
        if (profile.legacyCompat || legacyPrompted || certRejected) return
        if (!RdpErrors.looksLikeLegacySecurityFailure(raw)) return
        legacyPrompted = true
        MaterialAlertDialogBuilder(this)
            .setTitle("可能是 Windows 7 / 旧系统")
            .setMessage("这台电脑的登录安全协商方式较旧（例如 Windows 7 默认只启用 TLS 1.0）。\n\n是否打开「旧系统兼容（Windows 7 / Server 2008 R2）」并立即重试？")
            .setNegativeButton("暂不", null)
            .setPositiveButton("开启兼容并重试") { _, _ ->
                profile.legacyCompat = true
                ProfileStore.addOrUpdate(this, profile)
                Toast.makeText(this, "已开启旧系统兼容，正在重连…", Toast.LENGTH_SHORT).show()
                reconnect()
            }
            .show()
    }

    private fun onConnectedUi() {
        binding.overlay.visibility = View.GONE
        if (ProfileStore.keepAwake(this)) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        statsRunning = true
        mainHandler.removeCallbacks(statsRunnable)
        mainHandler.post(statsRunnable)
        updateSurfaceInsets()
        // 连接过程中若手机方向变了，这里按当前方向补一次同步
        binding.root.postDelayed({ syncDesktopWithOrientation(force = false) }, 250)
    }

    // ---------------------------------------------------------------------------------------
    // 横竖屏自适应：跟随手机时，旋转后请求电脑把桌面改成与当前手机方向一致的分辨率
    // ---------------------------------------------------------------------------------------

    private fun syncDesktopWithOrientation(force: Boolean, notifyUser: Boolean = false) {
        if (phase != Phase.CONNECTED || instance == 0L) return
        if (profile.resolution != "fit") return
        // Windows 7（旧系统兼容模式）等旧服务端不支持 Display Control 动态改分辨率，跳过自动适配
        if (profile.legacyCompat) return
        val (sw, sh) = phoneSize()
        val (w, h) = RdpArgs.resolveDesktopSize(profile, sw, sh)
        if (!force) {
            // 已经按这个尺寸请求过或当前桌面就是这个尺寸：不重复发送
            if (w == requestedW && h == requestedH) return
            if (w == rdpW && h == rdpH) {
                requestedW = w
                requestedH = h
                return
            }
        } else if (w == rdpW && h == rdpH) {
            Toast.makeText(this, "当前桌面已是 ${w}×${h}，与屏幕方向一致", Toast.LENGTH_SHORT).show()
            return
        }
        requestRemoteResize(w, h, notifyUser)
    }

    private fun requestRemoteResize(w: Int, h: Int, notifyUser: Boolean) {
        val inst = instance
        if (inst == 0L || phase != Phase.CONNECTED) return
        requestedW = w
        requestedH = h
        Log.i(TAG, "request remote resize to ${w}x$h")
        Thread({
            var ok = false
            for (attempt in 0 until 6) {
                if (instance != inst || phase != Phase.CONNECTED) return@Thread
                try {
                    ok = LibFreeRDP.sendMonitorLayout(inst, w, h)
                } catch (t: Throwable) {
                    Log.w(TAG, "sendMonitorLayout crashed", t)
                }
                if (ok) break
                try {
                    Thread.sleep(350)
                } catch (e: InterruptedException) {
                    return@Thread
                }
            }
            Log.i(TAG, "remote resize ${w}x$h result=$ok")
            if (notifyUser || !ok) {
                mainHandler.post {
                    if (isFinishing || isDestroyed || instance != inst) return@post
                    if (ok) {
                        Toast.makeText(this, "已请求电脑把桌面切换为 ${w}×${h}", Toast.LENGTH_SHORT).show()
                    } else {
                        Toast.makeText(this, "电脑没有接受动态调整分辨率，可断开后重新连接，或改用固定分辨率", Toast.LENGTH_LONG).show()
                    }
                }
            }
        }, "rdp-resize").start()
    }

    private fun updateStatsText() {
        if (!ProfileStore.showStats(this)) {
            binding.tvStats.visibility = View.GONE
            return
        }
        binding.tvStats.visibility = View.VISIBLE
        val res = if (rdpW > 0) "${rdpW}×${rdpH}" else "--"
        val duration = if (connectedAt > 0) {
            val sec = ((System.currentTimeMillis() - connectedAt) / 1000).coerceAtLeast(0)
            String.format(Locale.US, " · 已连接 %02d:%02d", sec / 60, sec % 60)
        } else ""
        binding.tvStats.text = "$res · $lastRate 帧/秒$duration · RDP"
    }

    // ---------------------------------------------------------------------------------------
    // LibFreeRDP.EventListener（RDP 线程回调）
    // ---------------------------------------------------------------------------------------

    override fun OnPreConnect(inst: Long) {
        if (inst != instance) return
        mainHandler.post { if (phase == Phase.CONNECTING) binding.tvOverlayDetail.text = "${profile.host}:${profile.port}\n已连上网络，正在验证身份…" }
    }

    override fun OnConnectionSuccess(inst: Long) {
        if (inst != instance) return
        phase = Phase.CONNECTED
        autoRetryCount = 0
        connectedAt = System.currentTimeMillis()
        mainHandler.removeCallbacks(autoRetryRunnable)
        profile.lastConnected = System.currentTimeMillis()
        ProfileStore.addOrUpdate(this, profile)
        mainHandler.post {
            if (inst == instance && !isFinishing && !isDestroyed) {
                onConnectedUi()
                Toast.makeText(this, "已连接到 ${profile.name.ifBlank { profile.host }}", Toast.LENGTH_SHORT).show()
            }
        }
    }

    override fun OnConnectionFailure(inst: Long) {
        if (inst != instance) return
        phase = Phase.ENDED
        val raw = try { LibFreeRDP.getLastErrorString(inst) } catch (t: Throwable) { "" }
        val rejected = certAccepted.not() && lastCertFailed
        Log.w(TAG, "connection failure: raw=$raw certRejected=$rejected")
        mainHandler.post {
            if (inst != instance || isFinishing || isDestroyed) return@post
            statsRunning = false
            if (disconnectRequested) {
                finishQuietly()
            } else {
                showErrorOverlay(RdpErrors.explain(raw, certRejected = rejected), canRetry = true)
                maybeSuggestLegacy(raw, rejected)
            }
        }
    }

    @Volatile
    private var lastCertFailed = false

    override fun OnDisconnecting(inst: Long) {
        // no-op
    }

    override fun OnDisconnected(inst: Long) {
        if (inst != instance) return
        val wasConnected = phase == Phase.CONNECTED
        phase = Phase.ENDED
        mainHandler.post {
            if (inst != instance || isFinishing || isDestroyed) return@post
            statsRunning = false
            if (disconnectRequested) {
                finishQuietly()
            } else if (wasConnected) {
                if (ProfileStore.autoReconnect(this) && autoRetryCount < MAX_AUTO_RETRY) {
                    autoRetryCount++
                    showAutoRetryOverlay(autoRetryCount)
                    mainHandler.removeCallbacks(autoRetryRunnable)
                    mainHandler.postDelayed(autoRetryRunnable, AUTO_RETRY_DELAY_MS)
                } else {
                    showDisconnectedOverlay()
                }
            }
        }
    }

    // ---------------------------------------------------------------------------------------
    // LibFreeRDP.UIEventListener（RDP 线程回调）
    // ---------------------------------------------------------------------------------------

    private fun replaceSurface(width: Int, height: Int) {
        if (width <= 0 || height <= 0) return
        val bmp = try {
            Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        } catch (t: Throwable) {
            Log.e(TAG, "createBitmap failed ${width}x$height", t)
            null
        } ?: return
        val first = surfaceBitmap == null
        surfaceBitmap = bmp
        mainHandler.post {
            if (!isFinishing && !isDestroyed) {
                rdpW = width
                rdpH = height
                requestedW = width
                requestedH = height
                binding.surface.setSurface(bmp, resetZoom = first)
                updateStatsText()
            }
        }
    }

    override fun OnSettingsChanged(width: Int, height: Int, bpp: Int) {
        replaceSurface(width, height)
    }

    override fun OnGraphicsResize(width: Int, height: Int, bpp: Int) {
        replaceSurface(width, height)
    }

    override fun OnGraphicsUpdate(x: Int, y: Int, width: Int, height: Int) {
        val inst = instance
        val bmp = surfaceBitmap ?: return
        if (inst == 0L || width <= 0 || height <= 0) return
        try {
            LibFreeRDP.updateGraphics(inst, bmp, x, y, width, height)
        } catch (t: Throwable) {
            Log.w(TAG, "updateGraphics failed", t)
            return
        }
        frameCounter.incrementAndGet()
        binding.surface.notifyContentUpdated()
    }

    override fun OnAuthenticate(username: StringBuilder, domain: StringBuilder, password: StringBuilder): Boolean {
        if (profile.password.isEmpty()) return false
        username.setLength(0); username.append(profile.username)
        domain.setLength(0); domain.append(profile.domain)
        password.setLength(0); password.append(profile.password)
        return true
    }

    override fun OnGatewayAuthenticate(username: StringBuilder, domain: StringBuilder, password: StringBuilder): Boolean =
        OnAuthenticate(username, domain, password)

    override fun OnVerifyCertificateEx(host: String, port: Long, commonName: String, subject: String, issuer: String, fingerprint: String, flags: Long): Int {
        return if (askCertificateTrust(host, port, commonName, subject, issuer, fingerprint, null)) 1 else 0
    }

    override fun OnVerifyChangedCertificateEx(
        host: String, port: Long, commonName: String, subject: String, issuer: String, fingerprint: String,
        oldSubject: String, oldIssuer: String, oldFingerprint: String, flags: Long
    ): Int {
        return if (askCertificateTrust(host, port, commonName, subject, issuer, fingerprint, oldFingerprint)) 1 else 0
    }

    private fun normalizeFp(s: String): String {
        val hex = s.lowercase().filter { it in '0'..'9' || it in 'a'..'f' }
        return if (hex.length >= 32) hex else s.trim().lowercase()
    }

    private fun prettyFp(hex: String): String {
        val h = normalizeFp(hex)
        return if (h.length % 2 == 0 && h.all { it in '0'..'9' || it in 'a'..'f' }) h.chunked(2).joinToString(":") { it.uppercase() } else hex
    }

    private fun askCertificateTrust(host: String, port: Long, commonName: String, subject: String, issuer: String, fingerprint: String, oldFingerprint: String?): Boolean {
        val fp = normalizeFp(fingerprint)
        val pinned = normalizeFp(profile.fingerprint)
        if (pinned.isNotEmpty() && pinned == fp) return true
        if (isFinishing || isDestroyed) return false
        lastCertFailed = false
        val latch = CountDownLatch(1)
        certLatch = latch
        certAccepted = false
        val changed = pinned.isNotEmpty() || !oldFingerprint.isNullOrBlank()
        val title = if (changed) "服务器证书已变化" else "首次连接：确认服务器证书"
        val msg = buildString {
            if (changed) append("这台电脑返回的证书与上次记录的不一致。如果不是您更换了系统或证书，请选择“不信任并断开”。\n\n")
            append("电脑：").append(host).append(":").append(port).append("\n")
            if (commonName.isNotBlank()) append("证书名称：").append(commonName).append("\n")
            if (issuer.isNotBlank()) append("颁发者：").append(issuer).append("\n")
            append("SHA-256 指纹：\n").append(prettyFp(fp)).append("\n\n")
            if (changed && pinned.isNotEmpty()) append("上次记录的指纹：\n").append(prettyFp(pinned)).append("\n\n")
            append("信任后将记住此指纹，下次自动校验。")
        }
        mainHandler.post {
            if (isFinishing || isDestroyed) {
                latch.countDown()
                return@post
            }
            MaterialAlertDialogBuilder(this)
                .setTitle(title)
                .setMessage(msg)
                .setCancelable(false)
                .setNegativeButton("不信任并断开") { _, _ ->
                    certAccepted = false
                    lastCertFailed = true
                    latch.countDown()
                }
                .setPositiveButton("信任并继续") { _, _ ->
                    certAccepted = true
                    profile.fingerprint = fp
                    ProfileStore.addOrUpdate(this, profile)
                    latch.countDown()
                }
                .show()
        }
        return try {
            if (!latch.await(180, TimeUnit.SECONDS)) {
                lastCertFailed = true
                false
            } else certAccepted
        } catch (e: InterruptedException) {
            Thread.currentThread().interrupt()
            lastCertFailed = true
            false
        } finally {
            certLatch = null
        }
    }

    override fun OnExperimentalFeature(feature: Int): Boolean = feature != LibFreeRDP.EXPERIMENTAL_REMOTEAPP

    override fun OnReconnecting() {
        mainHandler.post {
            if (!isFinishing && !isDestroyed) Toast.makeText(this, "正在重新连接…", Toast.LENGTH_SHORT).show()
        }
    }

    override fun OnRemoteClipboardChanged(data: String?) {
        if (data.isNullOrEmpty() || !ProfileStore.clipboardEnabled(this)) return
        mainHandler.post {
            if (isFinishing || isDestroyed) return@post
            try {
                val cm = getSystemService(ClipboardManager::class.java)
                cm.setPrimaryClip(ClipData.newPlainText("远程桌面", data))
                Toast.makeText(this, "已同步电脑剪贴板内容（${data.length} 字）", Toast.LENGTH_SHORT).show()
            } catch (t: Throwable) {
                Log.w(TAG, "clipboard sync failed", t)
            }
        }
    }

    override fun OnRemoteClipboardHtmlChanged(text: String?, html: String?) { /* 仅处理纯文本 */ }

    override fun OnRemoteClipboardImageChanged(data: ByteArray?) { /* 暂不同步图片 */ }

    override fun OnPointerSet(pixels: IntArray?, width: Int, height: Int, hotX: Int, hotY: Int) { /* 使用本地绘制指针 */ }

    override fun OnPointerSetNull() {}

    override fun OnPointerSetDefault() {}

    // ---------------------------------------------------------------------------------------
    // RdpSurfaceView.Callback（UI 线程）
    // ---------------------------------------------------------------------------------------

    override fun onPointer(x: Int, y: Int, flags: Int) {
        val inst = instance
        if (inst == 0L || phase != Phase.CONNECTED) return
        LibFreeRDP.sendCursorEvent(inst, x, y, flags)
    }

    override fun onWheel(amount: Int, horizontal: Boolean, x: Int, y: Int) {
        val inst = instance
        if (inst == 0L || phase != Phase.CONNECTED) return
        var f = (if (horizontal) RdpSurfaceView.PTR_HWHEEL else RdpSurfaceView.PTR_WHEEL) or (amount and 0xFF)
        if (amount < 0) f = f or RdpSurfaceView.PTR_WHEEL_NEG
        LibFreeRDP.sendCursorEvent(inst, x, y, f)
    }

    override fun onThreeFingerTap() {
        toggleBars()
    }

    // ---------------------------------------------------------------------------------------
    // 模式 / 输入法 / 菜单
    // ---------------------------------------------------------------------------------------

    private fun cycleMode() {
        mode = when (mode) {
            TouchMode.DIRECT -> TouchMode.TRACKPAD
            TouchMode.TRACKPAD -> TouchMode.POINTER
            TouchMode.POINTER -> TouchMode.DIRECT
        }
        binding.surface.mode = mode
        binding.btnMode.text = mode.shortLabel
        ProfileStore.setTouchMode(
            this,
            when (mode) {
                TouchMode.TRACKPAD -> "trackpad"
                TouchMode.POINTER -> "pointer"
                TouchMode.DIRECT -> "direct"
            }
        )
        val hint = when (mode) {
            TouchMode.DIRECT -> "直接触摸：点哪点哪；双指轻点=右键；长按后拖动=拖拽"
            TouchMode.TRACKPAD -> "触控板：滑动移动指针；轻点=左键；双指轻点=右键；双击后拖动=拖拽"
            TouchMode.POINTER -> "鼠标指针（加速）：快滑加速移动，慢滑精准微调"
        }
        Toast.makeText(this, hint, Toast.LENGTH_SHORT).show()
        updateStatsText()
    }

    private fun hasIme(): Boolean = imeVisible

    private fun showIme() {
        binding.imeInput.requestFocus()
        val imm = getSystemService(InputMethodManager::class.java)
        imm?.showSoftInput(binding.imeInput, InputMethodManager.SHOW_IMPLICIT)
        binding.imeInput.postDelayed({
            if (!imeVisible && binding.imeInput.hasFocus()) {
                imm?.showSoftInput(binding.imeInput, InputMethodManager.SHOW_IMPLICIT)
            }
        }, 120)
    }

    private fun hideIme() {
        val imm = getSystemService(InputMethodManager::class.java)
        imm?.hideSoftInputFromWindow(binding.imeInput.windowToken, 0)
        binding.imeInput.clearFocus()
    }

    private fun toggleIme() {
        if (imeVisible) hideIme() else showIme()
    }

    private fun showMoreMenu(anchor: View) {
        val popup = PopupMenu(this, anchor)
        popup.menu.add(0, 1, 0, "发送手机剪贴板")
        popup.menu.add(0, 2, 1, "适应屏幕")
        if (profile.resolution == "fit" && !profile.legacyCompat) popup.menu.add(0, 6, 2, "按当前屏幕方向适配桌面")
        popup.menu.add(0, 3, 3, if (barsVisible) "隐藏工具栏和按键栏" else "显示工具栏和按键栏")
        popup.menu.add(0, 4, 4, "使用帮助")
        popup.menu.add(0, 5, 5, "断开连接")
        popup.setOnMenuItemClickListener { item ->
            when (item.itemId) {
                1 -> sendLocalClipboard()
                2 -> binding.surface.resetZoom()
                6 -> syncDesktopWithOrientation(force = true, notifyUser = true)
                3 -> toggleBars()
                4 -> HelpDialog.show(this)
                5 -> disconnectAndFinish()
            }
            true
        }
        popup.show()
    }

    private fun sendLocalClipboard() {
        val inst = instance
        if (inst == 0L || phase != Phase.CONNECTED) {
            Toast.makeText(this, "尚未连接", Toast.LENGTH_SHORT).show()
            return
        }
        val text = try {
            val cm = getSystemService(ClipboardManager::class.java)
            val clip = cm.primaryClip
            if (clip != null && clip.itemCount > 0) clip.getItemAt(0).coerceToText(this)?.toString() else null
        } catch (t: Throwable) {
            null
        }
        if (text.isNullOrEmpty()) {
            Toast.makeText(this, "手机剪贴板为空", Toast.LENGTH_SHORT).show()
            return
        }
        val ok = LibFreeRDP.sendClipboardData(inst, text)
        Toast.makeText(this, if (ok) "已发送到电脑，在电脑上按 Ctrl+V 粘贴" else "发送失败", Toast.LENGTH_SHORT).show()
    }

    // ---------------------------------------------------------------------------------------
    // 底部按键条
    // ---------------------------------------------------------------------------------------

    private data class KeyItem(val label: String, val code: Int, val repeat: Boolean, val toggle: Boolean, val combo: Boolean = false)

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density + 0.5f).toInt()

    private fun buildKeyBar() {
        binding.modKeys.removeAllViews()
        modifierButtons.clear()
        val items = listOf(
            KeyItem("Esc", R.integer.keycode_esc, false, false),
            KeyItem("Tab", R.integer.keycode_tab, false, false),
            KeyItem("Ctrl", R.integer.keycode_toggle_ctrl, false, true),
            KeyItem("Alt", R.integer.keycode_toggle_alt, false, true),
            KeyItem("Shift", R.integer.keycode_toggle_shift, false, true),
            KeyItem("Win", R.integer.keycode_toggle_win, false, true),
            KeyItem("←", R.integer.keycode_left, true, false),
            KeyItem("↑", R.integer.keycode_up, true, false),
            KeyItem("↓", R.integer.keycode_down, true, false),
            KeyItem("→", R.integer.keycode_right, true, false),
            KeyItem("⌫", R.integer.keycode_backspace, true, false),
            KeyItem("Del", R.integer.keycode_delete, true, false),
            KeyItem("Enter", R.integer.keycode_enter, false, false),
            KeyItem("组合键", -1, false, false, combo = true)
        )
        for (item in items) {
            val code = item.code
            val tv = TextView(this).apply {
                text = item.label
                textSize = 13f
                gravity = android.view.Gravity.CENTER
                setTextColor(getColor(R.color.white))
                setBackgroundResource(R.drawable.bg_key)
                isClickable = true
                isFocusable = true
                minWidth = dp(44)
                val lp = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(38))
                lp.setMargins(dp(3), dp(2), dp(3), dp(2))
                layoutParams = lp
                setPadding(dp(10), 0, dp(10), 0)
            }
            when {
                item.combo -> tv.setOnClickListener { showComboDialog() }
                item.toggle -> {
                    modifierButtons[code] = tv
                    tv.setOnClickListener { kbMapper.processCustomKeyEvent(code) }
                    tv.setOnLongClickListener { v ->
                        kbMapper.processCustomKeyLock(code)
                        v.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                        true
                    }
                }
                item.repeat -> attachRepeat(tv, code)
                else -> tv.setOnClickListener { kbMapper.processCustomKeyEvent(code) }
            }
            binding.modKeys.addView(tv)
        }
    }

    private fun attachRepeat(view: View, code: Int) {
        view.setOnTouchListener { v, e ->
            when (e.actionMasked) {
                android.view.MotionEvent.ACTION_DOWN -> {
                    v.isPressed = true
                    kbMapper.processCustomKeyEvent(code)
                    activeRepeat?.let { mainHandler.removeCallbacks(it) }
                    val r = object : Runnable {
                        override fun run() {
                            kbMapper.processCustomKeyEvent(code)
                            mainHandler.postDelayed(this, 70)
                        }
                    }
                    activeRepeat = r
                    mainHandler.postDelayed(r, 420)
                    true
                }
                android.view.MotionEvent.ACTION_UP, android.view.MotionEvent.ACTION_CANCEL -> {
                    v.isPressed = false
                    activeRepeat?.let { mainHandler.removeCallbacks(it) }
                    activeRepeat = null
                    true
                }
                else -> true
            }
        }
    }

    private fun refreshModifierKeys() {
        for ((code, view) in modifierButtons) {
            view.isSelected = kbMapper.getModifierState(code) != KeyboardMapper.KEYSTATE_OFF
        }
    }

    // ---- 组合键面板 ----

    private data class Combo(val label: String, val mods: List<Int>, val vk: Int)

    private fun showComboDialog() {
        val ctrl = 0xA2
        val shift = 0xA0
        val alt = 0xA4
        val win = 0x5B or 0x100
        val combos = listOf(
            Combo("Ctrl+C 复制", listOf(ctrl), 0x43),
            Combo("Ctrl+V 粘贴", listOf(ctrl), 0x56),
            Combo("Ctrl+X 剪切", listOf(ctrl), 0x58),
            Combo("Ctrl+Z 撤销", listOf(ctrl), 0x5A),
            Combo("Ctrl+Y 重做", listOf(ctrl), 0x59),
            Combo("Ctrl+A 全选", listOf(ctrl), 0x41),
            Combo("Ctrl+S 保存", listOf(ctrl), 0x53),
            Combo("Ctrl+F 查找", listOf(ctrl), 0x46),
            Combo("Ctrl+P 打印", listOf(ctrl), 0x50),
            Combo("Ctrl+W 关闭", listOf(ctrl), 0x57),
            Combo("Ctrl+T 新标签", listOf(ctrl), 0x54),
            Combo("Ctrl+N 新建", listOf(ctrl), 0x4E),
            Combo("Alt+Tab 切换窗口", listOf(alt), 0x09),
            Combo("Alt+F4 关闭窗口", listOf(alt), 0x73),
            Combo("Alt+← 后退", listOf(alt), 0x25 or 0x100),
            Combo("Alt+→ 前进", listOf(alt), 0x27 or 0x100),
            Combo("Win+D 显示桌面", listOf(win), 0x44),
            Combo("Win+E 资源管理器", listOf(win), 0x45),
            Combo("Win+R 运行", listOf(win), 0x52),
            Combo("Win+L 锁屏", listOf(win), 0x4C),
            Combo("Win+Tab 任务视图", listOf(win), 0x09),
            Combo("Ctrl+Shift+Esc 任务管理器", listOf(ctrl, shift), 0x1B),
            Combo("Ctrl+Shift+N 新建文件夹", listOf(ctrl, shift), 0x4E),
            Combo("PrintScreen 截屏", emptyList(), 0x2C or 0x100),
            Combo("F5 刷新", emptyList(), 0x74),
            Combo("F11 全屏", emptyList(), 0x7A),
            Combo("Esc 取消", emptyList(), 0x1B)
        )
        val cols = 3
        val grid = GridLayout(this).apply {
            columnCount = cols
            setPadding(dp(16), dp(8), dp(16), dp(4))
        }
        var dialog: androidx.appcompat.app.AlertDialog? = null
        for (c in combos) {
            val tv = TextView(this).apply {
                text = c.label
                textSize = 12f
                gravity = android.view.Gravity.CENTER
                setTextColor(getColor(R.color.white))
                setBackgroundResource(R.drawable.bg_key)
                isClickable = true
                minHeight = dp(40)
                setPadding(dp(4), dp(6), dp(4), dp(6))
            }
            val lp = GridLayout.LayoutParams().apply {
                width = 0
                columnSpec = GridLayout.spec(GridLayout.UNDEFINED, 1f)
                setMargins(dp(3), dp(3), dp(3), dp(3))
            }
            tv.layoutParams = lp
            tv.setOnClickListener {
                sendCombo(c.mods, c.vk)
                dialog?.dismiss()
            }
            grid.addView(tv)
        }
        dialog = MaterialAlertDialogBuilder(this)
            .setTitle("组合键")
            .setView(grid)
            .setNegativeButton("关闭", null)
            .create()
        // 深色背景更贴合会话页
        dialog.show()
    }

    private fun sendCombo(mods: List<Int>, vk: Int) {
        val inst = instance
        if (inst == 0L || phase != Phase.CONNECTED) return
        for (m in mods) LibFreeRDP.sendKeyEvent(inst, m, true)
        LibFreeRDP.sendKeyEvent(inst, vk, true)
        LibFreeRDP.sendKeyEvent(inst, vk, false)
        for (m in mods.reversed()) LibFreeRDP.sendKeyEvent(inst, m, false)
    }

    // ---------------------------------------------------------------------------------------
    // RemoteInputEditText.Listener —— 输入法上屏与编辑键
    // ---------------------------------------------------------------------------------------

    private fun tapKey(vk: Int) {
        val inst = instance
        if (inst == 0L || phase != Phase.CONNECTED) return
        LibFreeRDP.sendKeyEvent(inst, vk, true)
        LibFreeRDP.sendKeyEvent(inst, vk, false)
    }

    override fun onCommitText(text: String) {
        val inst = instance
        if (inst == 0L || phase != Phase.CONNECTED) return
        for (ch in text) {
            when (ch) {
                '\n' -> tapKey(0x0D)
                '\t' -> tapKey(0x09)
                else -> {
                    val code = ch.code
                    if (!LibFreeRDP.isUnicodeInputSupported(inst)) {
                        kbMapper.processUnicodeFallback(code)
                    } else {
                        LibFreeRDP.sendUnicodeKeyEvent(inst, code, true)
                        LibFreeRDP.sendUnicodeKeyEvent(inst, code, false)
                    }
                }
            }
        }
    }

    override fun onBackspace() {
        val inst = instance
        if (inst == 0L || phase != Phase.CONNECTED) return
        LibFreeRDP.sendKeyEvent(inst, 0x08, true)
        LibFreeRDP.sendKeyEvent(inst, 0x08, false)
    }

    override fun onDeleteForward() = tapKey(0x2E or 0x100)
    override fun onEnter() = tapKey(0x0D)
    override fun onEscape() = tapKey(0x1B)
    override fun onTab() = tapKey(0x09)
    override fun onArrow(direction: Int) {
        when (direction) {
            -1 -> tapKey(0x25 or 0x100)
            -2 -> tapKey(0x26 or 0x100)
            -3 -> tapKey(0x27 or 0x100)
            -4 -> tapKey(0x28 or 0x100)
        }
    }

    // ---------------------------------------------------------------------------------------
    // KeyboardMapper.KeyProcessingListener（外接物理键盘 + 粘滞修饰键）
    // ---------------------------------------------------------------------------------------

    override fun processVirtualKey(virtualKeyCode: Int, down: Boolean) {
        val inst = instance
        if (inst != 0L) LibFreeRDP.sendKeyEvent(inst, virtualKeyCode, down)
    }

    override fun processUnicodeKey(unicodeKey: Int) {
        val inst = instance
        if (inst == 0L) return
        if (LibFreeRDP.isUnicodeInputSupported(inst)) {
            LibFreeRDP.sendUnicodeKeyEvent(inst, unicodeKey, true)
            LibFreeRDP.sendUnicodeKeyEvent(inst, unicodeKey, false)
        } else {
            kbMapper.processUnicodeFallback(unicodeKey)
        }
    }

    override fun isUnicodeInputSupported(): Boolean {
        val inst = instance
        return inst != 0L && LibFreeRDP.isUnicodeInputSupported(inst)
    }

    override fun processKeyAsUnicode(virtualKeyCode: Int, unicodeKey: Int, modmask: Int) {
        val inst = instance
        if (inst == 0L) return
        LibFreeRDP.sendKeyAsUnicodeEvent(inst, virtualKeyCode, unicodeKey, modmask, true)
        LibFreeRDP.sendKeyAsUnicodeEvent(inst, virtualKeyCode, unicodeKey, modmask, false)
    }

    override fun switchKeyboard(keyboardType: Int) {
        // 本客户端只使用屏幕按键条，不切换键盘页
    }

    override fun modifiersChanged() {
        mainHandler.post { refreshModifierKeys() }
    }

    // ---------------------------------------------------------------------------------------
    // 物理键盘事件
    // ---------------------------------------------------------------------------------------

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        val kc = event.keyCode
        if (kc == KeyEvent.KEYCODE_BACK) {
            if (event.action == KeyEvent.ACTION_UP && !event.isCanceled) handleBack()
            return true
        }
        if (kc == KeyEvent.KEYCODE_VOLUME_UP || kc == KeyEvent.KEYCODE_VOLUME_DOWN || kc == KeyEvent.KEYCODE_VOLUME_MUTE) {
            return super.dispatchKeyEvent(event)
        }
        if (phase == Phase.CONNECTED && instance != 0L) {
            kbMapper.setPhysicalKeyboardDeviceLayout(ProfileStore.physicalDeviceLayout(this))
            try {
                if (kbMapper.processAndroidKeyEvent(event)) return true
            } catch (t: Throwable) {
                Log.w(TAG, "key mapping failed", t)
            }
        }
        return super.dispatchKeyEvent(event)
    }

    // ---------------------------------------------------------------------------------------
    // 生命周期
    // ---------------------------------------------------------------------------------------

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        val inst = instance
        if (inst != 0L) LibFreeRDP.setForeground(inst, hasFocus)
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        // 会话页处理横竖屏切换不重建；布局尺寸变化后按新方向适配桌面，并在工具栏/按键条高度变化后刷新可见区域
        binding.root.post { updateSurfaceInsets() }
        binding.root.postDelayed({ updateSurfaceInsets() }, 200)
        if (profile.resolution == "fit") {
            // 等窗口度量更新到新方向后再请求电脑改分辨率
            binding.root.postDelayed({ syncDesktopWithOrientation(force = false) }, 350)
        }
    }

    override fun onDestroy() {
        statsRunning = false
        connectedAt = 0L
        mainHandler.removeCallbacksAndMessages(null)
        certLatch?.let { latch ->
            certAccepted = false
            lastCertFailed = true
            latch.countDown()
        }
        certLatch = null
        val inst = instance
        instance = 0L
        phase = Phase.ENDED
        LibFreeRDP.setEventListener(null)
        if (inst != 0L) {
            LibFreeRDP.setUIEventListener(inst, null)
            releaseInstance(inst)
        }
        surfaceBitmap = null
        super.onDestroy()
    }
}