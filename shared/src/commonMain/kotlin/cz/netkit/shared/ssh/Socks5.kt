package cz.netkit.shared.ssh

/**
 * Minimal SOCKS5 (RFC 1928) parser for the local `-D` listener: CONNECT only, IPv4/IPv6/domain, method
 * either username/password (RFC 1929, default; per-session random secret) or explicitly no authentication.
 * Input is untrusted (any local app can connect to 127.0.0.1); every length is bounded.
 */
object Socks5 {
    const val VERSION = 5
    const val METHOD_NO_AUTH = 0
    const val METHOD_USERNAME_PASSWORD = 2
    const val USERPASS_VERSION = 1
    /** RFC 1929 maximum (1 + 1 + 255 + 1 + 255). */
    const val MAX_USERPASS = 513
    const val METHOD_NONE_ACCEPTABLE = 0xFF
    const val COMMAND_CONNECT = 1
    const val ATYP_IPV4 = 1
    const val ATYP_DOMAIN = 3
    const val ATYP_IPV6 = 4
    /** DNS name limit; a SOCKS length byte could otherwise announce up to 255. */
    const val MAX_DOMAIN = 253
    /** Largest valid greeting (2 + 255 methods) and request (7 + 255 domain bytes). */
    const val MAX_GREETING = 257
    const val MAX_REQUEST = 262

    val NO_AUTH_REPLY = byteArrayOf(VERSION.toByte(), METHOD_NO_AUTH.toByte())
    val USERNAME_PASSWORD_REPLY = byteArrayOf(VERSION.toByte(), METHOD_USERNAME_PASSWORD.toByte())
    val AUTH_SUCCESS_REPLY = byteArrayOf(USERPASS_VERSION.toByte(), 0)
    val AUTH_FAILURE_REPLY = byteArrayOf(USERPASS_VERSION.toByte(), 1)
    val NO_ACCEPTABLE_METHOD_REPLY = byteArrayOf(VERSION.toByte(), METHOD_NONE_ACCEPTABLE.toByte())

    /** Reply with BND.ADDR 0.0.0.0:0; the real local address of the tunnel is not meaningful to the client. */
    fun reply(code: Socks5Reply): ByteArray = byteArrayOf(VERSION.toByte(), code.code.toByte(), 0, ATYP_IPV4.toByte(), 0, 0, 0, 0, 0, 0)

    /** Done only when the client offers [method] (the single method this listener accepts). */
    fun parseGreeting(bytes: ByteArray, length: Int = bytes.size, method: Int = METHOD_NO_AUTH): Socks5Parse<Unit> {
        val size = length.coerceIn(0, bytes.size)
        if (size < 1) return Socks5Parse.NeedMore
        if (bytes.u(0) != VERSION) return Socks5Parse.Invalid(Socks5Reply.PROTOCOL)
        if (size < 2) return Socks5Parse.NeedMore
        val methods = bytes.u(1)
        if (methods == 0) return Socks5Parse.Invalid(Socks5Reply.PROTOCOL)
        if (size < 2 + methods) return Socks5Parse.NeedMore
        val offered = (0 until methods).map { bytes.u(2 + it) }
        if (method !in offered) return Socks5Parse.Invalid(Socks5Reply.NO_ACCEPTABLE_METHOD)
        return Socks5Parse.Done(Unit, 2 + methods)
    }

    fun parseRequest(bytes: ByteArray, length: Int = bytes.size): Socks5Parse<Socks5Request> {
        val size = length.coerceIn(0, bytes.size)
        if (size < 1) return Socks5Parse.NeedMore
        if (bytes.u(0) != VERSION) return Socks5Parse.Invalid(Socks5Reply.PROTOCOL)
        if (size < 4) return Socks5Parse.NeedMore
        if (bytes.u(1) != COMMAND_CONNECT) return Socks5Parse.Invalid(Socks5Reply.COMMAND_NOT_SUPPORTED)
        if (bytes.u(2) != 0) return Socks5Parse.Invalid(Socks5Reply.GENERAL_FAILURE)
        val type = bytes.u(3)
        val addressLength: Int
        val addressStart: Int
        when (type) {
            ATYP_IPV4 -> { addressStart = 4; addressLength = 4 }
            ATYP_IPV6 -> { addressStart = 4; addressLength = 16 }
            ATYP_DOMAIN -> {
                if (size < 5) return Socks5Parse.NeedMore
                addressStart = 5; addressLength = bytes.u(4)
                if (addressLength == 0 || addressLength > MAX_DOMAIN) return Socks5Parse.Invalid(Socks5Reply.GENERAL_FAILURE)
            }
            else -> return Socks5Parse.Invalid(Socks5Reply.ADDRESS_TYPE_NOT_SUPPORTED)
        }
        val total = addressStart + addressLength + 2
        if (size < total) return Socks5Parse.NeedMore
        val port = bytes.u(total - 2) shl 8 or bytes.u(total - 1)
        if (port == 0) return Socks5Parse.Invalid(Socks5Reply.GENERAL_FAILURE)
        val host = when (type) {
            ATYP_IPV4 -> (0 until 4).joinToString(".") { bytes.u(addressStart + it).toString() }
            ATYP_IPV6 -> (0 until 8).joinToString(":") {
                (bytes.u(addressStart + it * 2) shl 8 or bytes.u(addressStart + it * 2 + 1)).toString(16)
            }
            else -> {
                val name = CharArray(addressLength) { bytes.u(addressStart + it).toChar() }.concatToString()
                // Hostname characters only: no spaces, controls, `@`, `%` or bytes above ASCII.
                if (!name.all { it in 'a'..'z' || it in 'A'..'Z' || it in '0'..'9' || it == '.' || it == '-' || it == '_' } ||
                    name.startsWith('.') || name.startsWith('-')) return Socks5Parse.Invalid(Socks5Reply.GENERAL_FAILURE)
                name
            }
        }
        return Socks5Parse.Done(Socks5Request(host, port, type), total)
    }

    /** RFC 1929 sub-negotiation; credentials are raw bytes, compared by the caller in constant time. */
    fun parseUserPass(bytes: ByteArray, length: Int = bytes.size): Socks5Parse<Socks5Credentials> {
        val size = length.coerceIn(0, bytes.size)
        if (size < 1) return Socks5Parse.NeedMore
        if (bytes.u(0) != USERPASS_VERSION) return Socks5Parse.Invalid(Socks5Reply.PROTOCOL)
        if (size < 2) return Socks5Parse.NeedMore
        val userLength = bytes.u(1)
        if (userLength == 0) return Socks5Parse.Invalid(Socks5Reply.PROTOCOL)
        if (size < 3 + userLength) return Socks5Parse.NeedMore
        val passwordLength = bytes.u(2 + userLength)
        if (passwordLength == 0) return Socks5Parse.Invalid(Socks5Reply.PROTOCOL)
        val total = 3 + userLength + passwordLength
        if (size < total) return Socks5Parse.NeedMore
        return Socks5Parse.Done(Socks5Credentials(bytes.copyOfRange(2, 2 + userLength), bytes.copyOfRange(3 + userLength, total)), total)
    }

    /** Length-independent comparison of the whole arrays (no early exit on the first difference). */
    fun constantTimeEquals(a: ByteArray, b: ByteArray): Boolean {
        var diff = a.size xor b.size
        for (index in 0 until maxOf(a.size, b.size)) diff = diff or ((a.getOrElse(index) { 0 }.toInt()) xor (b.getOrElse(index) { 0 }.toInt()))
        return diff == 0
    }

    private fun ByteArray.u(index: Int): Int = this[index].toInt() and 0xFF
}

enum class Socks5Reply(val code: Int) {
    SUCCEEDED(0), GENERAL_FAILURE(1), NOT_ALLOWED(2), NETWORK_UNREACHABLE(3), HOST_UNREACHABLE(4),
    CONNECTION_REFUSED(5), TTL_EXPIRED(6), COMMAND_NOT_SUPPORTED(7), ADDRESS_TYPE_NOT_SUPPORTED(8),
    /** Not a reply code: the greeting/request is malformed, close without a reply. */
    PROTOCOL(-1),
    /** Not a reply code: answer the greeting with method 0xFF and close. */
    NO_ACCEPTABLE_METHOD(-2),
}

data class Socks5Request(val host: String, val port: Int, val addressType: Int)

class Socks5Credentials(val username: ByteArray, val password: ByteArray)

/** Per-session `-D` login. Lives only in memory and in UI state while the session runs; never stored. */
data class SshSocksCredentials(val username: String, val password: String) {
    override fun toString(): String = "SshSocksCredentials(username=$username, password=***)"
    companion object {
        const val USERNAME = "netkit"
        private const val ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnopqrstuvwxyz23456789"
        /** [randomIndex] must be a CSPRNG (platform supplies SecureRandom); 20 symbols ≈ 117 bits. */
        fun generate(randomIndex: (bound: Int) -> Int): SshSocksCredentials =
            SshSocksCredentials(USERNAME, CharArray(20) { ALPHABET[randomIndex(ALPHABET.length)] }.concatToString())
    }
}

sealed interface Socks5Parse<out T> {
    data class Done<T>(val value: T, val consumed: Int) : Socks5Parse<T>
    data object NeedMore : Socks5Parse<Nothing>
    data class Invalid(val reply: Socks5Reply) : Socks5Parse<Nothing>
}
