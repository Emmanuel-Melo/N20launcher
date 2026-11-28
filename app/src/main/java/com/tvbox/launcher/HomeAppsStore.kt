package com.tvbox.launcher

import android.content.Context

/**
 * Lista ordenada dos pacotes escolhidos pelo usuário para a tela inicial (SharedPreferences).
 * Pacotes desinstalados continuam salvos e voltam ao lugar se o app for reinstalado.
 */
object HomeAppsStore {

    private const val KEY_PACKAGES = "home_packages"
    private const val KEY_INITIALIZED = "home_packages_initialized"
    private const val LEGACY_FAVORITES = "home_favorites"

    fun packages(context: Context): MutableList<String> {
        migrateIfNeeded(context)
        return Prefs.of(context).getString(KEY_PACKAGES, "").orEmpty()
            .split('\n')
            .filter { it.isNotBlank() }
            .distinct()
            .toMutableList()
    }

    fun save(context: Context, packages: List<String>) {
        Prefs.of(context).edit()
            .putString(KEY_PACKAGES, packages.distinct().joinToString("\n"))
            .putBoolean(KEY_INITIALIZED, true)
            .apply()
    }

    fun remove(context: Context, packageName: String) {
        val list = packages(context)
        if (list.remove(packageName)) save(context, list)
    }

    /**
     * Move um pacote [delta] posições dentro da ordem visível ([visibleOrder]);
     * pacotes não instalados ficam preservados no fim.
     */
    fun move(context: Context, packageName: String, delta: Int, visibleOrder: List<String>): Boolean {
        val order = visibleOrder.toMutableList()
        val from = order.indexOf(packageName)
        if (from < 0) return false
        val to = (from + delta).coerceIn(0, order.size - 1)
        if (to == from) return false
        order.removeAt(from)
        order.add(to, packageName)
        val notVisible = packages(context).filter { it !in order }
        save(context, order + notVisible)
        return true
    }

    /** Converte os favoritos da versão anterior ("pacote/atividade") para a nova lista. */
    private fun migrateIfNeeded(context: Context) {
        val prefs = Prefs.of(context)
        if (prefs.getBoolean(KEY_INITIALIZED, false)) return
        val legacy = prefs.getString(LEGACY_FAVORITES, "").orEmpty()
            .split('\n')
            .filter { it.isNotBlank() }
            .map { it.substringBefore('/') }
            .distinct()
        prefs.edit()
            .putString(KEY_PACKAGES, legacy.joinToString("\n"))
            .putBoolean(KEY_INITIALIZED, true)
            .apply()
    }
}
