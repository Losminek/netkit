package cz.netkit.shared.lan

/*
 * Vlna 6 F1: what a tap on an open port in the device detail offers. Every action only opens or
 * prefills something; the user starts it (browser, SSH/Telnet form, a tool in Nástroje).
 */

enum class PortAction {
    /** Open `http://host:port/` in the browser (the browser makes the request, not NetKit). */
    OPEN_HTTP,
    /** Open `https://host:port/` in the browser. */
    OPEN_HTTPS,
    /** New SSH profile form with host and port filled in. */
    SSH,
    /** New Telnet console form with host and port filled in. */
    TELNET,
    /** Nástroje → TCP ping with host and port filled in. */
    TCP_PING,
    /** Nástroje → Web/TLS with the URL of this port filled in. */
    WEB_TLS,
}

private val httpPorts = setOf(80, 8080)
private val httpsPorts = setOf(443, 8443)

/** Actions for [port] in display order; TCP ping and Web/TLS are offered for every valid port. */
fun portActions(port: Int): List<PortAction> {
    if (port !in 1..65535) return emptyList()
    return buildList {
        when (port) {
            in httpPorts -> add(PortAction.OPEN_HTTP)
            in httpsPorts -> add(PortAction.OPEN_HTTPS)
            22 -> add(PortAction.SSH)
            23 -> add(PortAction.TELNET)
        }
        add(PortAction.TCP_PING)
        add(PortAction.WEB_TLS)
    }
}

/** Scheme used for the port's URL: plain HTTP for 80/8080, TLS otherwise (Web/TLS checks the handshake). */
fun portUsesPlainHttp(port: Int): Boolean = port in httpPorts

/**
 * URL for a browser or Web/TLS action: `http://` for 80/8080, `https://` otherwise; IPv6 in brackets,
 * the scheme's default port omitted. Null for an empty/invalid host or port.
 */
fun portUrl(host: String, port: Int): String? {
    if (port !in 1..65535) return null
    val clean = host.trim()
    if (clean.isEmpty() || clean.any { it.isWhitespace() || it.isISOControl() || it in "/\\@?#[]" }) return null
    val plain = portUsesPlainHttp(port)
    val authority = if (':' in clean) "[$clean]" else clean
    val defaultPort = if (plain) 80 else 443
    return (if (plain) "http://" else "https://") + authority + (if (port == defaultPort) "" else ":$port") + "/"
}
