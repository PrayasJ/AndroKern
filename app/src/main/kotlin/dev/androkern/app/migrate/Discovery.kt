package dev.androkern.app.migrate

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo

const val SERVICE_TYPE = "_androkern._tcp."

data class Found(val serviceName: String, val deviceName: String, val host: String, val port: Int)

/**
 * Pure state of mDNS discovery: services come and go, are resolved later, and our own announcement must not be listed.
 * Platform callbacks feed it; the UI reads [devices]. Fake-tested.
 */
class NsdModel(private val ownServiceName: String) {
    private val seen = LinkedHashSet<String>()
    private val resolved = LinkedHashMap<String, Found>()

    @Synchronized fun onFound(serviceName: String, type: String = SERVICE_TYPE) {
        if (!sameType(type) || serviceName == ownServiceName) return
        seen += serviceName
    }
    @Synchronized fun onResolved(serviceName: String, host: String?, port: Int, deviceName: String? = null) {
        if (serviceName == ownServiceName || serviceName !in seen || host.isNullOrEmpty() || port !in 1..65535) return
        resolved[serviceName] = Found(serviceName, (deviceName ?: serviceName.removePrefix("AndroKern ")).take(64), host, port)
    }
    @Synchronized fun onLost(serviceName: String) { seen -= serviceName; resolved.remove(serviceName) }
    @Synchronized fun clear() { seen.clear(); resolved.clear() }
    /** Names that were announced but not resolved yet (the platform resolves one at a time). */
    @Synchronized fun pending(): List<String> = seen.filter { it !in resolved }
    @get:Synchronized val devices: List<Found> get() = resolved.values.sortedBy { it.deviceName.lowercase() }

    private fun sameType(t: String) = t.trimEnd('.').equals(SERVICE_TYPE.trimEnd('.'), ignoreCase = true)
}

/** Discovery and announcement of this device on the local network (mDNS `_androkern._tcp`). No internet, no server. */
interface DeviceDiscovery {
    fun announce(deviceName: String, port: Int)
    fun startBrowsing(onChange: (List<Found>) -> Unit)
    fun stop()
}

/**
 * NSD implementation. Wi-Fi Direct or a hotspot as a fallback when the router isolates clients is NOT implemented: with
 * the same address shown on the sender screen the receiver can type "address:port" by hand, which works on a hotspot too.
 * UNVERIFIED ON DEVICE.
 */
class AndroidNsd(context: Context) : DeviceDiscovery {
    private val nsd = context.applicationContext.getSystemService(Context.NSD_SERVICE) as NsdManager
    private var reg: NsdManager.RegistrationListener? = null
    private var disc: NsdManager.DiscoveryListener? = null
    private var model = NsdModel("")
    private val queue = ArrayDeque<NsdServiceInfo>()
    private var resolving = false
    private var onChange: (List<Found>) -> Unit = {}

    override fun announce(deviceName: String, port: Int) {
        val info = NsdServiceInfo().apply { serviceName = "AndroKern ${deviceName.take(40)}"; serviceType = SERVICE_TYPE; setPort(port); setAttribute("v", "1"); setAttribute("n", deviceName.take(64)) }
        val l = object : NsdManager.RegistrationListener {
            override fun onRegistrationFailed(s: NsdServiceInfo, e: Int) {}
            override fun onUnregistrationFailed(s: NsdServiceInfo, e: Int) {}
            override fun onServiceRegistered(s: NsdServiceInfo) {}
            override fun onServiceUnregistered(s: NsdServiceInfo) {}
        }
        reg = l; runCatching { nsd.registerService(info, NsdManager.PROTOCOL_DNS_SD, l) }
    }

    override fun startBrowsing(onChange: (List<Found>) -> Unit) {
        this.onChange = onChange; model = NsdModel(ownServiceName = "")
        val l = object : NsdManager.DiscoveryListener {
            override fun onStartDiscoveryFailed(t: String, e: Int) {}
            override fun onStopDiscoveryFailed(t: String, e: Int) {}
            override fun onDiscoveryStarted(t: String) {}
            override fun onDiscoveryStopped(t: String) {}
            override fun onServiceFound(s: NsdServiceInfo) { model.onFound(s.serviceName, s.serviceType); synchronized(queue) { queue.addLast(s) }; resolveNext() }
            override fun onServiceLost(s: NsdServiceInfo) { model.onLost(s.serviceName); this@AndroidNsd.onChange(model.devices) }
        }
        disc = l; runCatching { nsd.discoverServices(SERVICE_TYPE, NsdManager.PROTOCOL_DNS_SD, l) }
    }

    @Suppress("DEPRECATION") // resolveService is the API-33-compatible call (minSdk 33)
    private fun resolveNext() {
        val s = synchronized(queue) { if (resolving) return; queue.removeFirstOrNull()?.also { resolving = true } } ?: return
        runCatching {
            nsd.resolveService(s, object : NsdManager.ResolveListener {
                override fun onResolveFailed(i: NsdServiceInfo, e: Int) { done() }
                override fun onServiceResolved(i: NsdServiceInfo) {
                    val name = i.attributes["n"]?.let { String(it) }
                    model.onResolved(i.serviceName, i.host?.hostAddress, i.port, name); onChange(model.devices); done()
                }
                private fun done() { synchronized(queue) { resolving = false }; resolveNext() }
            })
        }.onFailure { synchronized(queue) { resolving = false } }
    }

    override fun stop() {
        reg?.let { runCatching { nsd.unregisterService(it) } }; reg = null
        disc?.let { runCatching { nsd.stopServiceDiscovery(it) } }; disc = null
    }
}
