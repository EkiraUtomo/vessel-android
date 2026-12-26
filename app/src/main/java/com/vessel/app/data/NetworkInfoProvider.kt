package com.vessel.app.data

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import java.net.Inet4Address
import java.net.NetworkInterface

data class NetworkInfoSnapshot(
    val wifiIp: String = "",
    val networkType: String = "Offline"
)

class NetworkInfoProvider(private val context: Context) {

    fun getSnapshot(): NetworkInfoSnapshot {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            ?: return NetworkInfoSnapshot()

        val activeNetwork = cm.activeNetwork
        val caps = activeNetwork?.let { cm.getNetworkCapabilities(it) }
        val networkType = when {
            caps == null -> "Offline"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "Wi-Fi"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> "Ethernet"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "Cellular"
            else -> "Connected"
        }

        val linkIp = activeNetwork?.let { net ->
            cm.getLinkProperties(net)
                ?.linkAddresses
                ?.firstOrNull { la ->
                    val addr = la.address
                    addr is Inet4Address && !addr.isLoopbackAddress
                }
                ?.address
                ?.hostAddress
        }

        val ip = linkIp ?: findInterfaceIpv4()
        return NetworkInfoSnapshot(
            wifiIp = ip.orEmpty(),
            networkType = networkType
        )
    }

    private fun findInterfaceIpv4(): String? {
        return try {
            val interfaces = NetworkInterface.getNetworkInterfaces()?.toList().orEmpty()
            val preferred = interfaces.sortedByDescending {
                when {
                    it.name.startsWith("wlan") -> 3
                    it.name.startsWith("eth") -> 2
                    it.name.startsWith("ap") -> 1
                    else -> 0
                }
            }
            for (iface in preferred) {
                if (!iface.isUp || iface.isLoopback) continue
                for (addr in iface.inetAddresses.toList()) {
                    if (addr is Inet4Address && !addr.isLoopbackAddress) {
                        return addr.hostAddress
                    }
                }
            }
            null
        } catch (_: Exception) {
            null
        }
    }
}
