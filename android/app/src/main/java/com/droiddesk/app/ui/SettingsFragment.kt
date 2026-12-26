package com.droiddesk.app.ui

import android.content.Context
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.SeekBar
import androidx.fragment.app.Fragment
import com.droiddesk.app.R
import com.droiddesk.app.databinding.FragmentSettingsBinding
import com.droiddesk.app.model.ProfileStore
import java.util.Locale
import kotlin.math.roundToInt

/** 底部导航第 2 页：设置（会话 / 声音 / 输入）。 */
class SettingsFragment : Fragment() {
    private var _binding: FragmentSettingsBinding? = null
    private val binding get() = _binding!!
    private var suppressOrientation = false

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        _binding = FragmentSettingsBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        val ctx = requireContext().applicationContext

        setupOrientation(ctx)
        setupSensitivity(ctx)

        binding.swAudio.isChecked = ProfileStore.audioEnabled(ctx)
        binding.swClipboard.isChecked = ProfileStore.clipboardEnabled(ctx)
        binding.swKeepAwake.isChecked = ProfileStore.keepAwake(ctx)
        binding.swShowStats.isChecked = ProfileStore.showStats(ctx)
        binding.swInvertScroll.isChecked = ProfileStore.invertScroll(ctx)
        binding.swPhysLayout.isChecked = ProfileStore.physicalDeviceLayout(ctx)
        binding.swAxisLock.isChecked = ProfileStore.axisLock(ctx)
        binding.swBackEsc.isChecked = ProfileStore.backAsEsc(ctx)
        binding.swAutoReconnect.isChecked = ProfileStore.autoReconnect(ctx)

        binding.swAudio.setOnCheckedChangeListener { _, v -> ProfileStore.setAudioEnabled(ctx, v) }
        binding.swClipboard.setOnCheckedChangeListener { _, v -> ProfileStore.setClipboardEnabled(ctx, v) }
        binding.swKeepAwake.setOnCheckedChangeListener { _, v -> ProfileStore.setKeepAwake(ctx, v) }
        binding.swShowStats.setOnCheckedChangeListener { _, v -> ProfileStore.setShowStats(ctx, v) }
        binding.swInvertScroll.setOnCheckedChangeListener { _, v -> ProfileStore.setInvertScroll(ctx, v) }
        binding.swPhysLayout.setOnCheckedChangeListener { _, v -> ProfileStore.setPhysicalDeviceLayout(ctx, v) }
        binding.swAxisLock.setOnCheckedChangeListener { _, v -> ProfileStore.setAxisLock(ctx, v) }
        binding.swBackEsc.setOnCheckedChangeListener { _, v -> ProfileStore.setBackAsEsc(ctx, v) }
        binding.swAutoReconnect.setOnCheckedChangeListener { _, v -> ProfileStore.setAutoReconnect(ctx, v) }
    }

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }

    /** 会话屏幕方向三选一：跟随系统 / 横屏 / 竖屏。 */
    private fun setupOrientation(ctx: Context) {
        val checked = when (ProfileStore.sessionOrientation(ctx)) {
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
            ProfileStore.setSessionOrientation(ctx, mode)
        }
    }

    /** 指针灵敏度：0.5× ~ 2.5×，步进 0.1×。 */
    private fun setupSensitivity(ctx: Context) {
        val cur = ProfileStore.pointerSensitivity(ctx)
        val initProgress = ((cur - 0.5f) / 0.1f).roundToInt().coerceIn(0, 20)
        binding.sbSensitivity.progress = initProgress
        binding.tvSensitivityValue.text = formatGain(fromProgress(initProgress))
        binding.sbSensitivity.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                val v = fromProgress(progress.coerceIn(0, 20))
                binding.tvSensitivityValue.text = formatGain(v)
                if (fromUser) ProfileStore.setPointerSensitivity(ctx, v)
            }

            override fun onStartTrackingTouch(seekBar: SeekBar?) {}
            override fun onStopTrackingTouch(seekBar: SeekBar?) {}
        })
    }

    private fun fromProgress(p: Int): Float = 0.5f + p * 0.1f

    private fun formatGain(v: Float): String = String.format(Locale.US, "%.1f×", v)
}
