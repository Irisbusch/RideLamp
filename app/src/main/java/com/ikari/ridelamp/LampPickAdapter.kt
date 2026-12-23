package com.ikari.ridelamp

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView

class LampPickAdapter(
    private val onClick: (LampScanItem) -> Unit
) : RecyclerView.Adapter<LampPickAdapter.Holder>() {

    private val items = mutableListOf<LampScanItem>()
    private var connectedAddress: String? = null

    class Holder(val root: ViewGroup) : RecyclerView.ViewHolder(root) {
        val name: TextView = root.findViewById(R.id.tv_lamp_pick_name)
        val mark: TextView = root.findViewById(R.id.tv_lamp_pick_mark)
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
        val view = LayoutInflater.from(parent.context)
            .inflate(R.layout.item_lamp_pick, parent, false) as ViewGroup
        return Holder(view)
    }

    override fun onBindViewHolder(holder: Holder, position: Int) {
        val item = items[position]
        holder.name.text = item.displayLabel(items)
        holder.mark.visibility =
            if (item.address == connectedAddress) View.VISIBLE else View.GONE
        holder.root.setOnClickListener { onClick(item) }
    }

    override fun getItemCount(): Int = items.size

    fun replaceAll(next: List<LampScanItem>, connectedAddress: String?) {
        if (!LampPickList.shouldRefresh(items, next, this.connectedAddress, connectedAddress)) {
            return
        }
        this.connectedAddress = connectedAddress
        items.clear()
        items.addAll(next)
        notifyDataSetChanged()
    }
}
