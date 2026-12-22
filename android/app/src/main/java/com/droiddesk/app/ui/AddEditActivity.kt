package com.droiddesk.app.ui

import android.os.Bundle
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import com.droiddesk.app.R
import com.droiddesk.app.databinding.ActivityEditBinding
import com.droiddesk.app.model.PcProfile
import com.droiddesk.app.model.ProfileStore

class AddEditActivity : AppCompatActivity() {

    companion object {
        const val EXTRA_PROFILE_ID = "profile_id"
    }

    private lateinit var binding: ActivityEditBinding
    private var existing: PcProfile? = null
    private var resValue = "fit"
    private var orientationValue = "auto"
    private var qualityValue = "balanced"
    private var audioEnabled = false
    private var suppressToggle = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityEditBinding.inflate(layoutInflater)
        setContentView(binding.root)

        binding.toolbar.setNavigationOnClickListener { finish() }

        val id = intent.getStringExtra(EXTRA_PROFILE_ID)
        existing = if (id != null) ProfileStore.getById(this, id) else null
        val p = existing
        if (p != null) {
            binding.toolbar.title = getString(R.string.edit_pc)
            binding.etName.setText(p.name)
            binding.etHost.setText(p.host)
            binding.etPort.setText(p.port.toString())
            binding.etUser.setText(p.username)
            binding.etPass.setText(p.password)
            binding.etDomain.setText(p.domain)
            resValue = p.resolution
            orientationValue = p.orientation
            qualityValue = p.quality
            audioEnabled = p.audioEnabled
            binding.btnDelete.visibility = android.view.View.VISIBLE
        } else {
            binding.toolbar.title = getString(R.string.add_pc)
            qualityValue = ProfileStore.defaultQuality(this)
            binding.etPort.setText("3389")
        }

        binding.btnDelete.setOnClickListener { confirmDelete() }
        binding.btnSaveConnect.setOnClickListener { saveAndConnect() }

        suppressToggle = true
        applyResSelection(resValue)
        applyOrientationSelection(orientationValue)
        applyQualitySelection(qualityValue)
        applyAudioSelection(audioEnabled)
        suppressToggle = false

        binding.toggleRes.addOnButtonCheckedListener { _, checkedId, isChecked ->
            if (suppressToggle || !isChecked) return@addOnButtonCheckedListener
            resValue = when (checkedId) {
                R.id.btnResFit -> "fit"
                R.id.btnRes720 -> "1280x720"
                else -> resValue
            }
            suppressToggle = true
            binding.toggleRes2.clearChecked()
            suppressToggle = false
        }
        binding.toggleRes2.addOnButtonCheckedListener { _, checkedId, isChecked ->
            if (suppressToggle || !isChecked) return@addOnButtonCheckedListener
            resValue = when (checkedId) {
                R.id.btnRes900 -> "1600x900"
                R.id.btnRes1080 -> "1920x1080"
                else -> resValue
            }
            suppressToggle = true
            binding.toggleRes.clearChecked()
            suppressToggle = false
        }
        binding.toggleOrientation.addOnButtonCheckedListener { _, checkedId, isChecked ->
            if (!isChecked) return@addOnButtonCheckedListener
            orientationValue = when (checkedId) {
                R.id.btnOrientationPortrait -> "portrait"
                R.id.btnOrientationLandscape -> "landscape"
                else -> "auto"
            }
            updateResolutionLabels()
        }
        binding.toggleAudio.addOnButtonCheckedListener { _, checkedId, isChecked ->
            if (!isChecked) return@addOnButtonCheckedListener
            audioEnabled = checkedId == R.id.btnAudioOn
        }
        binding.toggleQuality.addOnButtonCheckedListener { _, checkedId, isChecked ->
            if (!isChecked) return@addOnButtonCheckedListener
            qualityValue = when (checkedId) {
                R.id.btnQSaver -> "saver"
                R.id.btnQHd -> "hd"
                else -> "balanced"
            }
        }
    }

    private fun applyResSelection(res: String) {
        updateResolutionLabels()
        when (res) {
            "1280x720" -> binding.toggleRes.check(R.id.btnRes720)
            "1600x900" -> binding.toggleRes2.check(R.id.btnRes900)
            "1920x1080" -> binding.toggleRes2.check(R.id.btnRes1080)
            else -> binding.toggleRes.check(R.id.btnResFit)
        }
    }

    private fun applyOrientationSelection(value: String) {
        binding.toggleOrientation.check(when (value) {
            "portrait" -> R.id.btnOrientationPortrait
            "landscape" -> R.id.btnOrientationLandscape
            else -> R.id.btnOrientationAuto
        })
    }

    /**
     * 固定分辨率选项按当前方向显示最终宽高，避免竖屏仍显示横屏尺寸。
     * 实际连接参数仍由 RdpArgs.resolveDesktopSize 统一计算。
     */
    private fun updateResolutionLabels() {
        val portrait = orientationValue == "portrait"
        binding.btnRes720.text = if (portrait) "720×1280" else "1280×720"
        binding.btnRes900.text = if (portrait) "900×1600" else "1600×900"
        binding.btnRes1080.text = if (portrait) "1080×1920" else "1920×1080"
    }

    private fun applyAudioSelection(enabled: Boolean) {
        binding.toggleAudio.check(
            if (enabled) R.id.btnAudioOn else R.id.btnAudioOff
        )
    }

    private fun applyQualitySelection(q: String) {
        when (q) {
            "saver" -> binding.toggleQuality.check(R.id.btnQSaver)
            "hd" -> binding.toggleQuality.check(R.id.btnQHd)
            else -> binding.toggleQuality.check(R.id.btnQBalanced)
        }
    }

    private fun cleanHost(raw: String): String {
        var h = raw.trim()
        h = h.removePrefix("rdp://").removePrefix("RDP://")
        h = h.removePrefix("http://").removePrefix("https://")
        h = h.trimEnd('/')
        // 若粘贴了 "IP:端口" 形式，拆出端口
        return h
    }

    private fun saveAndConnect() {
        val rawHost = binding.etHost.text?.toString().orEmpty()
        var host = cleanHost(rawHost)
        var portStr = binding.etPort.text?.toString().orEmpty().trim()
        // 支持在地址里直接写 192.168.1.9:3389
        val colon = host.lastIndexOf(':')
        if (colon > 0 && host.indexOf(':') == colon) {
            val portPart = host.substring(colon + 1)
            val hostPart = host.substring(0, colon)
            if (portPart.toIntOrNull() != null && hostPart.isNotEmpty()) {
                host = hostPart
                if (portStr.isEmpty() || portStr == "3389") portStr = portPart
            }
        }
        val port = portStr.toIntOrNull()
        val user = binding.etUser.text?.toString().orEmpty().trim()
        val pass = binding.etPass.text?.toString().orEmpty()
        val domain = binding.etDomain.text?.toString().orEmpty().trim()
        val name = binding.etName.text?.toString().orEmpty().trim()

        if (host.isEmpty() || host.any { it.isWhitespace() }) {
            binding.tilHost.error = "请输入电脑的 IP 地址或主机名"
            binding.tilHost.requestFocus()
            return
        }
        binding.tilHost.error = null
        if (port == null || port !in 1..65535) {
            binding.tilPort.error = "端口范围 1-65535"
            binding.tilPort.requestFocus()
            return
        }
        binding.tilPort.error = null
        if (user.isEmpty()) {
            binding.tilUser.error = "请输入电脑的用户名"
            binding.tilUser.requestFocus()
            return
        }
        binding.tilUser.error = null
        if (pass.isEmpty()) {
            Toast.makeText(this, "提示：密码为空，Windows 默认不允许空密码账户远程登录", Toast.LENGTH_LONG).show()
        }

        val old = existing
        val profile = PcProfile(
            id = old?.id ?: ProfileStore.newId(),
            name = name.ifEmpty { host },
            host = host,
            port = port,
            username = user,
            password = pass,
            domain = domain,
            resolution = resValue,
            orientation = orientationValue,
            quality = qualityValue,
            audioEnabled = audioEnabled,
            fingerprint = old?.fingerprint ?: "",
            lastConnected = old?.lastConnected ?: 0L
        )
        ProfileStore.addOrUpdate(this, profile)
        startActivity(SessionActivity.intent(this, profile.id))
        finish()
    }

    private fun confirmDelete() {
        val p = existing ?: return
        AlertDialog.Builder(this)
            .setTitle("删除电脑")
            .setMessage("确定删除“${p.name.ifBlank { p.host }}”吗？")
            .setNegativeButton(R.string.cancel, null)
            .setPositiveButton(R.string.delete) { _, _ ->
                ProfileStore.delete(this, p.id)
                finish()
            }
            .show()
    }
}