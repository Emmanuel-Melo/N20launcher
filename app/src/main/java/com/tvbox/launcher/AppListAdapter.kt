package com.tvbox.launcher

import android.graphics.drawable.Drawable
import android.view.KeyEvent
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.animation.DecelerateInterpolator
import android.widget.ImageView
import android.widget.TextView
import androidx.core.view.isVisible
import androidx.recyclerview.widget.RecyclerView

data class AppEntry(
    val label: String,
    val packageName: String,
    val icon: Drawable,
    val banner: Drawable?
)

/** Itens da grade: os apps escolhidos e, por último, o cartão "+ Adicionar App". */
sealed class HomeItem {
    abstract val stableId: Long
    abstract val signature: String

    data class App(val entry: AppEntry) : HomeItem() {
        override val stableId: Long get() = entry.packageName.hashCode().toLong()
        override val signature: String get() = "${entry.packageName}|${entry.label}"
    }

    object Add : HomeItem() {
        override val stableId: Long get() = Long.MAX_VALUE
        override val signature: String get() = "+add"
    }
}

class HomeGridAdapter(
    private val onAppClick: (AppEntry) -> Unit,
    private val onAppLongClick: (AppEntry, Int) -> Unit,
    private val onAddClick: () -> Unit
) : RecyclerView.Adapter<RecyclerView.ViewHolder>() {

    companion object {
        private const val TYPE_APP = 0
        private const val TYPE_ADD = 1
        const val FOCUS_SCALE = 1.12f
        const val FOCUS_DURATION_MS = 150L
        private const val FOCUS_ELEVATION_DP = 16f
    }

    private val items = mutableListOf<HomeItem>()
    private val interpolator = DecelerateInterpolator()

    init {
        setHasStableIds(true)
    }

    /** Atualiza a grade somente se algo mudou (preserva o foco do D-Pad). */
    fun submit(list: List<HomeItem>): Boolean {
        if (items.map { it.signature } == list.map { it.signature }) return false
        items.clear()
        items.addAll(list)
        notifyDataSetChanged()
        return true
    }

    fun positionOf(packageName: String): Int = items.indexOfFirst {
        it is HomeItem.App && it.entry.packageName == packageName
    }

    fun addCardPosition(): Int = items.indexOfFirst { it is HomeItem.Add }

    fun nearestPosition(position: Int): Int =
        if (items.isEmpty()) -1 else position.coerceIn(0, items.size - 1)

    override fun getItemId(position: Int): Long = items[position].stableId

    override fun getItemCount(): Int = items.size

    override fun getItemViewType(position: Int): Int =
        if (items[position] is HomeItem.Add) TYPE_ADD else TYPE_APP

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
        val inflater = LayoutInflater.from(parent.context)
        return if (viewType == TYPE_ADD) {
            AddHolder(inflater.inflate(R.layout.item_add_card, parent, false))
        } else {
            AppHolder(inflater.inflate(R.layout.item_app, parent, false))
        }
    }

    override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
        when (val item = items[position]) {
            is HomeItem.App -> (holder as AppHolder).bind(item.entry)
            HomeItem.Add -> (holder as AddHolder).bind()
        }
    }

    /**
     * Foco estilo tvOS: o cartão cresce (1.12x em 150 ms), ganha sombra elevada e borda
     * branca sutil (estado "activated"), e o nome aparece abaixo dele.
     */
    private fun applyFocus(
        card: View,
        label: TextView,
        focused: Boolean,
        animate: Boolean,
        restLabelAlpha: Float
    ) {
        val scale = if (focused) FOCUS_SCALE else 1f
        val z = if (focused) FOCUS_ELEVATION_DP * card.resources.displayMetrics.density else 0f
        val labelAlpha = if (focused) 1f else restLabelAlpha
        card.isActivated = focused
        label.isSelected = focused
        if (animate) {
            card.animate().scaleX(scale).scaleY(scale).translationZ(z)
                .setDuration(FOCUS_DURATION_MS).setInterpolator(interpolator).start()
            label.animate().alpha(labelAlpha).setDuration(FOCUS_DURATION_MS).start()
        } else {
            card.animate().cancel()
            card.scaleX = scale
            card.scaleY = scale
            card.translationZ = z
            label.alpha = labelAlpha
        }
    }

    inner class AppHolder(view: View) : RecyclerView.ViewHolder(view) {
        private val card: View = view.findViewById(R.id.card)
        private val banner: ImageView = view.findViewById(R.id.appBanner)
        private val icon: ImageView = view.findViewById(R.id.appIcon)
        private val label: TextView = view.findViewById(R.id.appLabel)

        init {
            card.clipToOutline = true
        }

        /** Sem controle remoto (modo toque), os nomes ficam sempre visíveis, mais discretos. */
        private fun restAlpha(): Float = if (itemView.isInTouchMode) 0.75f else 0f

        fun bind(entry: AppEntry) {
            val hasBanner = entry.banner != null
            banner.isVisible = hasBanner
            icon.isVisible = !hasBanner
            if (hasBanner) banner.setImageDrawable(entry.banner) else icon.setImageDrawable(entry.icon)
            label.text = entry.label
            itemView.contentDescription = entry.label

            itemView.setOnClickListener { onAppClick(entry) }
            // Segurar OK/Enter no controle (ou toque longo) → menu com "Remover da tela inicial".
            itemView.setOnLongClickListener {
                onAppLongClick(entry, bindingAdapterPosition)
                true
            }
            itemView.setOnKeyListener { _, keyCode, event ->
                if (keyCode == KeyEvent.KEYCODE_MENU && event.action == KeyEvent.ACTION_UP) {
                    onAppLongClick(entry, bindingAdapterPosition)
                    true
                } else {
                    false
                }
            }
            itemView.setOnFocusChangeListener { _, hasFocus ->
                applyFocus(card, label, hasFocus, animate = true, restLabelAlpha = restAlpha())
            }
            applyFocus(card, label, itemView.isFocused, animate = false, restLabelAlpha = restAlpha())
        }
    }

    inner class AddHolder(view: View) : RecyclerView.ViewHolder(view) {
        private val card: View = view.findViewById(R.id.card)
        private val label: TextView = view.findViewById(R.id.appLabel)

        fun bind() {
            itemView.setOnClickListener { onAddClick() }
            itemView.setOnFocusChangeListener { _, hasFocus ->
                applyFocus(card, label, hasFocus, animate = true, restLabelAlpha = 0.6f)
            }
            applyFocus(card, label, itemView.isFocused, animate = false, restLabelAlpha = 0.6f)
        }
    }
}
