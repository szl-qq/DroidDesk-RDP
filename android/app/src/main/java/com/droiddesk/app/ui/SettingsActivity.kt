package com.droiddesk.app.ui

import android.os.Bundle
import android.widget.SeekBar
import androidx.appcompat.app.AppCompatActivity
import com.droiddesk.app.BuildConfig
import com.droiddesk.app.R
import com.droiddesk.app.databinding.ActivitySettingsBinding
import com.droiddesk.app.model.ProfileStore
import com.freerdp.freerdpcore.services.LibFreeRDP
import java.util.Locale
import kotlin.math.roundToInt

class SettingsActivity : AppCompatActivity() {
    private lateinit var binding: ActivitySettingsBinding
    private var suppressOrientation = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivitySettingsBinding.inflate(layoutInflater)
        setContentView(binding.root)
        binding.toolbar.setNavigationOnClickListener { finish() }

        setupOrientation()
        setupSensitivity()

        binding.swClipboard.isChecked = ProfileStore.clipboardEnabled(this)
        binding.swKeepAwake.isChecked = ProfileStore.keepAwake(this)
        binding.swShowStats.isChecked = ProfileStore.showStats(this)

        binding.swInvertScroll.isChecked = ProfileStore.invertScroll(this)
        binding.swPhysLayout.isChecked = ProfileStore.physicalDeviceLayout(this)
        binding.swAxisLock.isChecked = ProfileStore.axisLock(this)
        binding.swBackEsc.isChecked = ProfileStore.backAsEsc(this)

        binding.swClipboard.setOnCheckedChangeListener { _, v -> ProfileStore.setClipboardEnabled(this, v) }
        binding.swKeepAwake.setOnCheckedChangeListener { _, v -> ProfileStore.setKeepAwake(this, v) }
        binding.swShowStats.setOnCheckedChangeListener { _, v -> ProfileStore.setShowStats(this, v) }
        binding.swInvertScroll.setOnCheckedChangeListener { _, v -> ProfileStore.setInvertScroll(this, v) }
        binding.swPhysLayout.setOnCheckedChangeListener { _, v -> ProfileStore.setPhysicalDeviceLayout(this, v) }
        binding.swAxisLock.setOnCheckedChangeListener { _, v -> ProfileStore.setAxisLock(this, v) }
        binding.swBackEsc.setOnCheckedChangeListener { _, v -> ProfileStore.setBackAsEsc(this, v) }

        var about = "远程桌面（DroidDesk RDP）v${BuildConfig.VERSION_NAME}\n"
        about += "远程桌面协议引擎：FreeRDP " + (if (LibFreeRDP.isLoaded() && LibFreeRDP.getVersion().isNotBlank()) LibFreeRDP.getVersion() else "3.35") + "\n"
        about += "原生引擎状态：" + if (LibFreeRDP.isLoaded()) "已加载" else "未加载"
        if (!LibFreeRDP.isLoaded() && !LibFreeRDP.getLoadError().isNullOrBlank()) {
            about += "\n" + LibFreeRDP.getLoadError()
        }
        binding.tvAbout.text = about
    }

    /** 会话屏幕方向三选一：跟随系统 / 横屏 / 竖屏。 */
    private fun setupOrientation() {
        val checked = when (ProfileStore.sessionOrientation(this)) {
            ProfileStore.ORIENT_LANDSCAPE -> R.id.btnOrientLandscape
            ProfileStore.ORIENT_PORTRAIT -> R.id.btnOrientPortrait
            else -> R.id.btnOrientAuto
        }
        suppressOrientation = true
        binding.toggleOrientation.check(checked)
        suppressOrientation = false
        binding.toggleOrientation.addOnButtonCheckedListener { _, id, isChecked ->
            if (!isChecked || suppressOrientation) return@addOnButtonCheckedListener
            val mode = when (id) {
                R.id.btnOrientLandscape -> ProfileStore.ORIENT_LANDSCAPE
                R.id.btnOrientPortrait -> ProfileStore.ORIENT_PORTRAIT
                else -> ProfileStore.ORIENT_AUTO
            }
            ProfileStore.setSessionOrientation(this, mode)
        }
    }

    /** 指针灵敏度：0.5× ~ 2.5×，步进 0.1×。 */
    private fun setupSensitivity() {
        val cur = ProfileStore.pointerSensitivity(this)
        val initProgress = ((cur - 0.5f) / 0.1f).roundToInt().coerceIn(0, 20)
        binding.sbSensitivity.progress = initProgress
        binding.tvSensitivityValue.text = formatGain(fromProgress(initProgress))
        binding.sbSensitivity.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                val v = fromProgress(progress.coerceIn(0, 20))
                binding.tvSensitivityValue.text = formatGain(v)
                if (fromUser) ProfileStore.setPointerSensitivity(this@SettingsActivity, v)
            }

            override fun onStartTrackingTouch(seekBar: SeekBar?) {}
            override fun onStopTrackingTouch(seekBar: SeekBar?) {}
        })
    }

    private fun fromProgress(p: Int): Float = 0.5f + p * 0.1f

    private fun formatGain(v: Float): String = String.format(Locale.US, "%.1f×", v)
}
