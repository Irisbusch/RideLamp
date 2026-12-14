package com.ikari.ridelamp

import android.view.LayoutInflater
import android.view.ViewGroup
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView

class PoiAdapter(
    private val items: MutableList<PoiChoice>,
    private val onClick: (PoiChoice) -> Unit
) : RecyclerView.Adapter<PoiAdapter.Holder>() {

    class Holder(val root: ViewGroup) : RecyclerView.ViewHolder(root) {
        val title: TextView = root.findViewById(R.id.tv_poi_title)
        val address: TextView = root.findViewById(R.id.tv_poi_address)
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
        val view = LayoutInflater.from(parent.context)
            .inflate(R.layout.item_poi, parent, false) as ViewGroup
        return Holder(view)
    }

    override fun onBindViewHolder(holder: Holder, position: Int) {
        val item = items[position]
        holder.title.text = item.title
        holder.address.text = item.address
        holder.root.setOnClickListener { onClick(item) }
    }

    override fun getItemCount(): Int = items.size

    fun replaceAll(next: List<PoiChoice>) {
        items.clear()
        items.addAll(next)
        notifyDataSetChanged()
    }
}
