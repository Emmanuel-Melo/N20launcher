package com.tvbox.launcher

import android.content.ComponentName
import android.graphics.drawable.Drawable
import android.view.KeyEvent
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.core.view.isVisible
import androidx.recyclerview.widget.RecyclerView

data class AppEntry(
    val label: String,
    val packageName: String,
    val activityName: String,
    val icon: Drawable
) {
    val component: ComponentName get() = ComponentName(packageName, activityName)
    val key: String get() = "$packageName/$activityName"
}

/** Seção da grade em que um app está sendo exibido. */
enum class Section { FAVORITE, ALL, HIDDEN }

sealed class GridItem {
    abstract val id: String
    abstract val signature: String

    data class Header(val title: String, val subtitle: String?) : GridItem() {
        override val id: String get() = "header:$title"
        override val signature: String get() = "$id|${subtitle.orEmpty()}"
    }

    data class App(val entry: AppEntry, val section: Section) : GridItem() {
        override val id: String get() = "${section.name}:${entry.key}"
        override val signature: String get() = "$id|${entry.label}"
    }
}

class AppListAdapter(
    private val onClick: (AppEntry, Section) -> Unit,
    private val onLongClick: (AppEntry, Section, Int) -> Unit
) : RecyclerView.Adapter<RecyclerView.ViewHolder>() {

    companion object {
        private const val TYPE_HEADER = 0
        private const val TYPE_APP = 1
        private const val FOCUS_SCALE = 1.15f
    }

    private val items = mutableListOf<GridItem>()

    init {
        setHasStableIds(true)
    }

    /** Atualiza a grade somente se algo mudou (preserva o foco do D-Pad). */
    fun submit(list: List<GridItem>): Boolean {
        val oldSig = items.map { it.signature }
        val newSig = list.map { it.signature }
        if (oldSig == newSig) return false
        items.clear()
        items.addAll(list)
        notifyDataSetChanged()
        return true
    }

    fun isHeader(position: Int): Boolean = items.getOrNull(position) is GridItem.Header

    fun positionOf(key: String, section: Section): Int = items.indexOfFirst {
        it is GridItem.App && it.entry.key == key && it.section == section
    }

    fun firstAppPosition(section: Section? = null): Int = items.indexOfFirst {
        it is GridItem.App && (section == null || it.section == section)
    }

    /** Posição de app mais próxima de [position] (usada após ocultar/desafixar). */
    fun nearestAppPosition(position: Int): Int {
        if (items.isEmpty()) return -1
        val start = position.coerceIn(0, items.size - 1)
        for (offset in 0 until items.size) {
            val down = start + offset
            if (down < items.size && items[down] is GridItem.App) return down
            val up = start - offset
            if (up >= 0 && items[up] is GridItem.App) return up
        }
        return -1
    }

    override fun getItemId(position: Int): Long = items[position].id.hashCode().toLong()

    override fun getItemCount(): Int = items.size

    override fun getItemViewType(position: Int): Int =
        if (items[position] is GridItem.Header) TYPE_HEADER else TYPE_APP

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
        val inflater = LayoutInflater.from(parent.context)
        return if (viewType == TYPE_HEADER) {
            HeaderHolder(inflater.inflate(R.layout.item_section_header, parent, false))
        } else {
            AppHolder(inflater.inflate(R.layout.item_app, parent, false))
        }
    }

    override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
        when (val item = items[position]) {
            is GridItem.Header -> (holder as HeaderHolder).bind(item)
            is GridItem.App -> (holder as AppHolder).bind(item)
        }
    }

    class HeaderHolder(view: View) : RecyclerView.ViewHolder(view) {
        private val title: TextView = view.findViewById(R.id.sectionTitle)
        private val subtitle: TextView = view.findViewById(R.id.sectionSubtitle)

        fun bind(header: GridItem.Header) {
            title.text = header.title
            subtitle.text = header.subtitle.orEmpty()
            subtitle.isVisible = !header.subtitle.isNullOrEmpty()
        }
    }

    inner class AppHolder(view: View) : RecyclerView.ViewHolder(view) {
        private val icon: ImageView = view.findViewById(R.id.appIcon)
        private val label: TextView = view.findViewById(R.id.appLabel)
        private val badge: TextView = view.findViewById(R.id.appBadge)

        fun bind(item: GridItem.App) {
            val entry = item.entry
            icon.setImageDrawable(entry.icon)
            label.text = entry.label
            badge.isVisible = item.section == Section.FAVORITE
            itemView.alpha = if (item.section == Section.HIDDEN) 0.45f else 1f
            itemView.contentDescription = entry.label

            itemView.setOnClickListener { onClick(entry, item.section) }
            // Toque longo na tela ou "segurar OK" no controle remoto.
            itemView.setOnLongClickListener {
                onLongClick(entry, item.section, bindingAdapterPosition)
                true
            }
            // Tecla MENU do controle remoto também abre o menu do app.
            itemView.setOnKeyListener { _, keyCode, event ->
                if (keyCode == KeyEvent.KEYCODE_MENU && event.action == KeyEvent.ACTION_UP) {
                    onLongClick(entry, item.section, bindingAdapterPosition)
                    true
                } else {
                    false
                }
            }
            itemView.setOnFocusChangeListener { v, hasFocus ->
                val scale = if (hasFocus) FOCUS_SCALE else 1f
                v.animate().scaleX(scale).scaleY(scale)
                    .translationZ(if (hasFocus) 12f else 0f)
                    .setDuration(150).start()
                label.isSelected = hasFocus
            }
            val scale = if (itemView.isFocused) FOCUS_SCALE else 1f
            itemView.scaleX = scale
            itemView.scaleY = scale
        }
    }
}
