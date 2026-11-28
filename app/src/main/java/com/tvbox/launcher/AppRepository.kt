package com.tvbox.launcher

import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.os.Build
import java.text.Normalizer

/**
 * Lista todos os apps instalados que podem ser abertos (getLaunchIntentForPackage),
 * incluindo apps exclusivos de TV (getLeanbackLaunchIntentForPackage). Nenhum filtro
 * "só apps de TV" é aplicado.
 */
object AppRepository {

    private val DIACRITICS = Regex("\\p{Mn}+")

    fun loadLaunchableApps(context: Context): List<AppEntry> {
        val pm = context.packageManager
        val result = ArrayList<AppEntry>()
        for (ai in installedApplications(pm)) {
            if (ai.packageName == context.packageName || !ai.enabled) continue
            if (launchIntent(context, ai.packageName) == null) continue
            try {
                result += AppEntry(
                    label = pm.getApplicationLabel(ai).toString(),
                    packageName = ai.packageName,
                    icon = pm.getApplicationIcon(ai),
                    banner = try {
                        pm.getApplicationBanner(ai)
                    } catch (_: Exception) {
                        null
                    }
                )
            } catch (_: Exception) {
            }
        }
        return result.sortedBy { normalize(it.label) }
    }

    fun launchIntent(context: Context, packageName: String): Intent? {
        val pm = context.packageManager
        return pm.getLaunchIntentForPackage(packageName)
            ?: pm.getLeanbackLaunchIntentForPackage(packageName)
    }

    /** Minúsculas e sem acentos, para busca e ordenação. */
    fun normalize(text: String): String =
        Normalizer.normalize(text, Normalizer.Form.NFD).replace(DIACRITICS, "").lowercase()

    @Suppress("DEPRECATION")
    private fun installedApplications(pm: PackageManager): List<ApplicationInfo> =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.getInstalledApplications(PackageManager.ApplicationInfoFlags.of(0L))
        } else {
            pm.getInstalledApplications(0)
        }
}
