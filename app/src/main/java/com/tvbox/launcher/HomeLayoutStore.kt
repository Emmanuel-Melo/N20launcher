package com.tvbox.launcher

import android.content.Context

/**
 * Guarda a organização da Home escolhida pelo usuário:
 *  - favoritos (lista ordenada, exibida no topo)
 *  - ocultos (não aparecem na grade, a menos que "Mostrar ocultos" esteja ligado)
 *
 * As chaves são "pacote/atividade" (AppEntry.key). Apps desinstalados continuam salvos,
 * para voltarem ao mesmo lugar se forem reinstalados.
 */
object HomeLayoutStore {

    private const val KEY_FAVORITES = "home_favorites"
    private const val KEY_HIDDEN = "home_hidden"

    fun favorites(context: Context): MutableList<String> =
        Prefs.of(context).getString(KEY_FAVORITES, "").orEmpty()
            .split('\n')
            .filter { it.isNotBlank() }
            .distinct()
            .toMutableList()

    private fun saveFavorites(context: Context, list: List<String>) {
        Prefs.of(context).edit().putString(KEY_FAVORITES, list.distinct().joinToString("\n")).apply()
    }

    fun hidden(context: Context): MutableSet<String> =
        HashSet(Prefs.of(context).getStringSet(KEY_HIDDEN, emptySet()) ?: emptySet())

    private fun saveHidden(context: Context, set: Set<String>) {
        Prefs.of(context).edit().putStringSet(KEY_HIDDEN, HashSet(set)).apply()
    }

    fun pin(context: Context, key: String) {
        val hidden = hidden(context)
        if (hidden.remove(key)) saveHidden(context, hidden)
        val favs = favorites(context)
        if (!favs.contains(key)) {
            favs.add(key)
            saveFavorites(context, favs)
        }
    }

    fun unpin(context: Context, key: String) {
        val favs = favorites(context)
        if (favs.remove(key)) saveFavorites(context, favs)
    }

    fun hide(context: Context, key: String) {
        unpin(context, key)
        val hidden = hidden(context)
        if (hidden.add(key)) saveHidden(context, hidden)
    }

    fun unhide(context: Context, key: String) {
        val hidden = hidden(context)
        if (hidden.remove(key)) saveHidden(context, hidden)
    }

    /**
     * Move um favorito [delta] posições dentro da ordem visível ([visibleOrder]).
     * Favoritos de apps não instalados mantêm-se salvos no fim da lista.
     */
    fun move(context: Context, key: String, delta: Int, visibleOrder: List<String>): Boolean {
        val order = visibleOrder.toMutableList()
        val from = order.indexOf(key)
        if (from < 0) return false
        val to = (from + delta).coerceIn(0, order.size - 1)
        if (to == from) return false
        order.removeAt(from)
        order.add(to, key)
        val notVisible = favorites(context).filter { it !in order }
        saveFavorites(context, order + notVisible)
        return true
    }
}
