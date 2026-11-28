package com.tvbox.launcher

import android.content.Context
import android.net.ConnectivityManager
import java.net.Inet4Address
import java.net.NetworkInterface

object NetworkUtils {

    /**
     * Retorna o IPv4 local priorizando Wi-Fi (wlan), depois hotspot Samsung (swlan / ap),
     * Ethernet (eth) e, por fim, a rede ativa do ConnectivityManager.
     */
    fun localIpv4(context: Context): String? {
        try {
            val interfaces = NetworkInterface.getNetworkInterfaces()?.toList().orEmpty()
                .filter { it.isUp && !it.isLoopback }
                .sortedBy { priority(it.name) }
            for (ni in interfaces) {
                if (priority(ni.name) > 3) continue
                for (addr in ni.inetAddresses.toList()) {
                    if (addr is Inet4Address && !addr.isLoopbackAddress) return addr.hostAddress
                }
            }
        } catch (_: Exception) {
        }

        try {
            val cm = context.getSystemService(ConnectivityManager::class.java)
            val network = cm.activeNetwork
            val props = network?.let { cm.getLinkProperties(it) }
            val addr = props?.linkAddresses
                ?.map { it.address }
                ?.firstOrNull { it is Inet4Address && !it.isLoopbackAddress }
            if (addr != null) return addr.hostAddress
        } catch (_: Exception) {
        }
        return null
    }

    private fun priority(name: String): Int = when {
        name.startsWith("wlan") -> 0
        name.startsWith("swlan") -> 1
        name.startsWith("ap") -> 2
        name.startsWith("eth") -> 3
        else -> 9
    }
}
