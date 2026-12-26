package com.droiddesk.app.ui

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Toast
import androidx.fragment.app.Fragment
import com.droiddesk.app.BuildConfig
import com.droiddesk.app.databinding.FragmentAboutBinding
import com.freerdp.freerdpcore.services.LibFreeRDP

/** 底部导航第 3 页：使用帮助 + 版本信息。 */
class AboutFragment : Fragment() {
    private var _binding: FragmentAboutBinding? = null
    private val binding get() = _binding!!

    private companion object {
        const val REPO_URL = "https://github.com/szl-qq/DroidDesk-RDP"
    }

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        _binding = FragmentAboutBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        binding.tvHelp.text = HelpDialog.TEXT

        val about = buildString {
            append("远程桌面（DroidDesk RDP）v").append(BuildConfig.VERSION_NAME).append("\n")
            val engine = if (LibFreeRDP.isLoaded() && LibFreeRDP.getVersion().isNotBlank()) LibFreeRDP.getVersion() else "3.35.0"
            append("远程桌面协议引擎：FreeRDP ").append(engine).append("\n")
            append("原生引擎状态：").append(if (LibFreeRDP.isLoaded()) "已加载" else "未加载").append("\n")
            append("声音播放：OpenSL ES（内置于 FreeRDP 引擎）\n")
            append("界面：Material 3 · 底部导航（电脑 / 设置 / 帮助）\n")
            append("权限：仅网络访问（INTERNET、ACCESS_NETWORK_STATE）\n")
            append("开源许可：Apache-2.0（部分 FreeRDP 衍生文件为 MPL-2.0）")
            if (!LibFreeRDP.isLoaded() && !LibFreeRDP.getLoadError().isNullOrBlank()) {
                append("\n").append(LibFreeRDP.getLoadError())
            }
        }
        binding.tvAbout.text = about

        binding.btnRepo.setOnClickListener {
            try {
                startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(REPO_URL)))
            } catch (t: Throwable) {
                Toast.makeText(requireContext(), "没有可用的浏览器，项目地址：$REPO_URL", Toast.LENGTH_LONG).show()
            }
        }
    }

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }
}
