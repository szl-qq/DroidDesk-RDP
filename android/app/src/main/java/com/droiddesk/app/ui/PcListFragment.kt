package com.droiddesk.app.ui

import android.content.Intent
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.PopupMenu
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.fragment.app.Fragment
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.droiddesk.app.R
import com.droiddesk.app.databinding.FragmentPcListBinding
import com.droiddesk.app.databinding.ItemPcBinding
import com.droiddesk.app.model.PcProfile
import com.droiddesk.app.model.ProfileStore
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** 底部导航第 1 页：已保存的电脑列表 + 添加电脑。 */
class PcListFragment : Fragment() {

    private var _binding: FragmentPcListBinding? = null
    private val binding get() = _binding!!
    private lateinit var adapter: PcAdapter

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        _binding = FragmentPcListBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        adapter = PcAdapter(
            onClick = { p -> startActivity(SessionActivity.intent(requireContext(), p.id)) },
            onMore = { anchor, p -> showItemMenu(anchor, p) }
        )
        binding.recycler.layoutManager = LinearLayoutManager(requireContext())
        binding.recycler.adapter = adapter
        binding.fabAdd.setOnClickListener { startActivity(Intent(requireContext(), AddEditActivity::class.java)) }
    }

    override fun onResume() {
        super.onResume()
        if (_binding != null) reload()
    }

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }

    private fun reload() {
        val list = ProfileStore.loadProfiles(requireContext()).sortedByDescending { it.lastConnected }
        adapter.submit(list)
        binding.emptyState.visibility = if (list.isEmpty()) View.VISIBLE else View.GONE
        binding.recycler.visibility = if (list.isEmpty()) View.GONE else View.VISIBLE
    }

    private fun showItemMenu(anchor: View, p: PcProfile) {
        val popup = PopupMenu(requireContext(), anchor)
        popup.menu.add(0, 1, 0, "连接")
        popup.menu.add(0, 2, 1, "编辑")
        popup.menu.add(0, 3, 2, "复制一份")
        popup.menu.add(0, 4, 3, "删除")
        popup.setOnMenuItemClickListener { item ->
            when (item.itemId) {
                1 -> startActivity(SessionActivity.intent(requireContext(), p.id))
                2 -> {
                    val i = Intent(requireContext(), AddEditActivity::class.java)
                    i.putExtra(AddEditActivity.EXTRA_PROFILE_ID, p.id)
                    startActivity(i)
                }
                3 -> {
                    val copy = p.copy(id = ProfileStore.newId(), name = (p.name.ifBlank { p.host }) + " 副本", lastConnected = 0L)
                    ProfileStore.addOrUpdate(requireContext(), copy)
                    reload()
                    Toast.makeText(requireContext(), "已复制", Toast.LENGTH_SHORT).show()
                }
                4 -> confirmDelete(p)
            }
            true
        }
        popup.show()
    }

    private fun confirmDelete(p: PcProfile) {
        AlertDialog.Builder(requireContext())
            .setTitle("删除电脑")
            .setMessage("确定删除“${p.name.ifBlank { p.host }}”吗？保存的密码也会一并删除。")
            .setNegativeButton(R.string.cancel, null)
            .setPositiveButton(R.string.delete) { _, _ ->
                ProfileStore.delete(requireContext(), p.id)
                reload()
            }
            .show()
    }

    private class PcAdapter(
        private val onClick: (PcProfile) -> Unit,
        private val onMore: (View, PcProfile) -> Unit
    ) : RecyclerView.Adapter<PcAdapter.VH>() {

        private val items = mutableListOf<PcProfile>()
        private val fmt = SimpleDateFormat("M月d日 HH:mm", Locale.CHINA)

        fun submit(list: List<PcProfile>) {
            items.clear()
            items.addAll(list)
            notifyDataSetChanged()
        }

        class VH(val b: ItemPcBinding) : RecyclerView.ViewHolder(b.root)

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
            val b = ItemPcBinding.inflate(LayoutInflater.from(parent.context), parent, false)
            return VH(b)
        }

        override fun getItemCount(): Int = items.size

        override fun onBindViewHolder(holder: VH, position: Int) {
            val p = items[position]
            val b = holder.b
            b.tvName.text = p.name.ifBlank { p.host }
            val user = if (p.username.isNotBlank()) " · ${p.username}" else ""
            val legacy = if (p.legacyCompat) " · Win7 兼容" else ""
            val last = if (p.lastConnected > 0) " · 上次 ${fmt.format(Date(p.lastConnected))}" else ""
            b.tvAddress.text = "${p.host}:${p.port}$user$legacy$last"
            b.root.setOnClickListener { onClick(p) }
            b.root.setOnLongClickListener { onMore(it, p); true }
            b.btnMore.setOnClickListener { onMore(it, p) }
        }
    }
}
