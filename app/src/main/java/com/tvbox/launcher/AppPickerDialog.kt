package com.tvbox.launcher

import android.app.Activity
import android.content.DialogInterface
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.CheckBox
import android.widget.EditText
import android.widget.ImageView
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.core.view.isVisible
import androidx.core.widget.doAfterTextChanged
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView

/**
 * Modal "+ Adicionar App": todos os apps que podem ser abertos, com pesquisa e caixas de
 * seleção. Navegável por D-Pad (OK marca/desmarca) e por toque.
 *
 * A ordem salva mantém os apps já escolhidos na posição atual e acrescenta os novos no fim,
 * na ordem em que foram marcados.
 */
class AppPickerDialog(
    private val activity: Activity,
    private val apps: List<AppEntry>,
    currentSelection: List<String>,
    private val onSave: (List<String>) -> Unit
) {

    private val selected = LinkedHashSet(currentSelection)
    private var shown: List<AppEntry> = apps
    private var dialog: AlertDialog? = null

    private lateinit var countView: TextView
    private lateinit var emptyView: TextView
    private lateinit var list: RecyclerView
    private val adapter = PickerAdapter()

    fun show() {
        val view = LayoutInflater.from(activity).inflate(R.layout.dialog_app_picker, null)
        val search: EditText = view.findViewById(R.id.pickerSearch)
        countView = view.findViewById(R.id.pickerCount)
        emptyView = view.findViewById(R.id.pickerEmpty)
        list = view.findViewById(R.id.pickerList)

        // Altura da lista proporcional à tela (cabe em paisagem 1080p e na tela do celular).
        val container: View = view.findViewById(R.id.pickerListContainer)
        container.layoutParams = container.layoutParams.apply {
            height = (activity.resources.displayMetrics.heightPixels * 0.48f).toInt()
        }

        val columns = if (activity.resources.configuration.screenWidthDp >= 720) 2 else 1
        list.layoutManager = GridLayoutManager(activity, columns)
        list.adapter = adapter
        list.itemAnimator = null

        search.doAfterTextChanged { applyFilter(it?.toString().orEmpty()) }

        val d = AlertDialog.Builder(activity)
            .setTitle(R.string.picker_title)
            .setView(view)
            .setPositiveButton(activity.getString(R.string.picker_save, selected.size)) { _, _ ->
                onSave(orderedSelection())
            }
            .setNegativeButton(R.string.picker_cancel, null)
            .create()
        d.setOnShowListener {
            d.window?.setLayout(
                (activity.resources.displayMetrics.widthPixels * 0.82f).toInt(),
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
            updateCount()
            // Foco inicial na lista (evita abrir o teclado sozinho no controle remoto).
            list.post {
                list.findViewHolderForAdapterPosition(0)?.itemView?.requestFocus()
                    ?: search.requestFocus()
            }
        }
        d.window?.setSoftInputMode(
            WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN or
                WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
        )
        dialog = d
        d.show()
    }

    /**
     * Ordem de inserção do LinkedHashSet: apps que já estavam na Home mantêm a posição e os
     * novos entram no fim. Pacotes salvos de apps desinstalados também são mantidos.
     */
    private fun orderedSelection(): List<String> = selected.toList()

    private fun applyFilter(query: String) {
        val q = AppRepository.normalize(query.trim())
        shown = if (q.isEmpty()) {
            apps
        } else {
            apps.filter {
                AppRepository.normalize(it.label).contains(q) ||
                    it.packageName.lowercase().contains(q)
            }
        }
        adapter.notifyDataSetChanged()
        emptyView.isVisible = shown.isEmpty()
    }

    private fun updateCount() {
        val chosenInstalled = apps.count { it.packageName in selected }
        countView.text = activity.getString(R.string.picker_count, chosenInstalled, apps.size)
        dialog?.getButton(DialogInterface.BUTTON_POSITIVE)?.text =
            activity.getString(R.string.picker_save, chosenInstalled)
    }

    private fun toggle(entry: AppEntry) {
        if (!selected.remove(entry.packageName)) selected.add(entry.packageName)
        updateCount()
    }

    private inner class PickerAdapter : RecyclerView.Adapter<PickerHolder>() {
        init {
            setHasStableIds(true)
        }

        override fun getItemId(position: Int): Long = shown[position].packageName.hashCode().toLong()

        override fun getItemCount(): Int = shown.size

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): PickerHolder =
            PickerHolder(
                LayoutInflater.from(parent.context).inflate(R.layout.item_picker_app, parent, false)
            )

        override fun onBindViewHolder(holder: PickerHolder, position: Int) {
            holder.bind(shown[position])
        }
    }

    private inner class PickerHolder(view: View) : RecyclerView.ViewHolder(view) {
        private val icon: ImageView = view.findViewById(R.id.pickerIcon)
        private val label: TextView = view.findViewById(R.id.pickerLabel)
        private val pkg: TextView = view.findViewById(R.id.pickerPackage)
        private val check: CheckBox = view.findViewById(R.id.pickerCheck)

        fun bind(entry: AppEntry) {
            icon.setImageDrawable(entry.icon.constantState?.newDrawable()?.mutate() ?: entry.icon)
            label.text = entry.label
            pkg.text = entry.packageName
            check.isChecked = entry.packageName in selected
            itemView.contentDescription = entry.label
            itemView.setOnClickListener {
                toggle(entry)
                check.isChecked = entry.packageName in selected
            }
        }
    }
}
