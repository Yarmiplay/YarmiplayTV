package com.yarmiplaytv.syncplay

import java.net.InetAddress
import java.net.NetworkInterface

/** One address to dial while connecting, and how long to wait before starting it. */
internal data class DialPlan(
    val dial: String,
    val port: Int,
    val delayMs: Long,
    val atHome: Boolean,
)

/**
 * Ways to reach a server. Known LAN addresses start immediately, and so does 127.0.0.1 when one of those
 * addresses is on this machine, so a same-PC or LAN connection does not hairpin through the router. The typed
 * public hostname waits [headStartMs] and is the fallback when those addresses do not answer.
 * Without TLS there is no home route: a LAN address is only used with a certificate verified as the server's name.
 */
internal fun planConnection(
    host: String,
    port: Int,
    useTls: Boolean,
    lanAddresses: List<String>,
    localAddresses: Set<String>,
    headStartMs: Long = SyncplayClient.LAN_HEAD_START_MS,
): List<DialPlan> {
    val typedHost = host.trim()
    val home = if (useTls) homeDials(lanAddresses, localAddresses, excludeHost = typedHost, excludePort = port) else emptyList()
    val delayTyped = if (home.isNotEmpty() && !ServerTlsFormat.isIpLiteral(typedHost)) headStartMs else 0L
    return listOf(DialPlan(typedHost, port, delayTyped, atHome = false)) + home
}

/** LAN addresses and loopback for a server already known to be at home. The typed public name is not included. */
internal fun homeDials(
    lanAddresses: List<String>,
    localAddresses: Set<String>,
    excludeHost: String,
    excludePort: Int,
): List<DialPlan> {
    val locals = localAddresses.map(::normalizeHost).toSet()
    val parsed = lanAddresses.mapNotNull(ServerTlsFormat::splitHostPort).distinct()
    val loopback = parsed
        .filter { (host, _) ->
            val name = normalizeHost(host)
            name in locals && !isLoopbackHost(name)
        }
        .map { it.second }
        .distinct()
        .filterNot { port -> isLoopbackHost(excludeHost) && port == excludePort }
        .map { port -> DialPlan("127.0.0.1", port, 0, atHome = true) }
    val lan = parsed
        .filterNot { (host, port) -> normalizeHost(host) == normalizeHost(excludeHost) && port == excludePort }
        .map { (host, port) -> DialPlan(host, port, 0, atHome = true) }
    return (loopback + lan).distinctBy { normalizeHost(it.dial) to it.port }
}

/** Host without brackets or an IPv6 zone id, for comparison. */
internal fun normalizeHost(host: String): String =
    host.trim().removePrefix("[").removeSuffix("]").substringBefore('%').lowercase()

internal fun isLoopbackHost(host: String): Boolean = when (normalizeHost(host)) {
    "127.0.0.1", "::1", "0:0:0:0:0:0:0:1" -> true
    else -> false
}

/** Addresses of this machine's running interfaces, not including loopback. */
internal fun localInterfaceAddresses(): Set<String> = runCatching {
    NetworkInterface.getNetworkInterfaces()?.asSequence().orEmpty()
        .filter { it.isUp && !it.isLoopback }
        .flatMap { nic -> nic.inetAddresses.asSequence() }
        .mapNotNull { address -> address.hostAddress?.let(::normalizeHost)?.takeIf { it.isNotEmpty() && !isLoopbackAddress(address) } }
        .toSet()
}.getOrDefault(emptySet())

private fun isLoopbackAddress(address: InetAddress): Boolean = address.isLoopbackAddress || isLoopbackHost(address.hostAddress ?: "")
