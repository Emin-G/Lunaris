package studio.arite.lunaris.runtime

import android.content.Context
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import java.io.File

/**
 * Android keeps no /etc/resolv.conf, so glibc programs, Wine among them, read the DNS servers of the
 * network in use from here (patched glibc, LUNARIS_RESOLV_CONF). glibc notices when it changes.
 */
object Dns {
    private var watching = false

    fun conf(context: Context): File = File(context.filesDir, "etc/resolv.conf")

    fun watch(context: Context) {
        if (watching) return
        watching = true
        val app = context.applicationContext
        val connectivity = app.getSystemService(ConnectivityManager::class.java) ?: return
        connectivity.activeNetwork?.let(connectivity::getLinkProperties)?.let { write(app, it) }
        connectivity.registerDefaultNetworkCallback(object : ConnectivityManager.NetworkCallback() {
            override fun onLinkPropertiesChanged(network: Network, properties: LinkProperties) = write(app, properties)
        })
    }

    @Synchronized
    private fun write(context: Context, properties: LinkProperties) {
        // glibc asks at most three.
        val servers = properties.dnsServers.take(3).mapNotNull { it.hostAddress }
        if (servers.isEmpty()) return
        val text = servers.joinToString("") { "nameserver $it\n" }
        val file = conf(context)
        if (file.isFile && file.readText() == text) return
        file.parentFile?.mkdirs()
        val next = File(file.parentFile, ".resolv.conf")
        next.writeText(text)
        next.renameTo(file)
    }
}
