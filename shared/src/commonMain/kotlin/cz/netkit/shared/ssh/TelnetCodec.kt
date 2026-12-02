package cz.netkit.shared.ssh

/** One passive Telnet negotiator per TCP connection. Callers serialize receive, resize and writes. */
class TelnetCodec {
    data class Received(val data: ByteArray, val reply: ByteArray)
    private enum class State { DATA, COMMAND, OPTION, SUB_OPTION, SUB_DATA, SUB_COMMAND }
    private var state = State.DATA
    private var verb = 0
    private val local = mutableSetOf<Int>()
    private val remote = mutableSetOf<Int>()
    private var columns = 80
    private var rows = 24
    private var afterCr = false
    // TTYPE SEND is exactly one byte. Skip arbitrarily long or unknown SBs in constant space.
    private var terminalType = false
    private var subLength = 0
    private var subByte = 0

    fun receive(bytes: ByteArray, length: Int = bytes.size): Received {
        require(length in 0..bytes.size)
        val data = ByteArray(length)
        var size = 0
        val replies = mutableListOf<Byte>()
        fun dataByte(value: Int) {
            if (!(afterCr && value == 0)) data[size++] = value.toByte()
            afterCr = value == 13
        }
        fun sub(value: Int) {
            subLength = (subLength + 1).coerceAtMost(2)
            subByte = value
        }
        for (i in 0 until length) {
            val value = bytes[i].toInt() and 255
            when (state) {
                State.DATA -> if (value == IAC) state = State.COMMAND else dataByte(value)
                State.COMMAND -> {
                    state = when (value) {
                        WILL, WONT, DO, DONT -> { verb = value; State.OPTION }
                        SB -> State.SUB_OPTION
                        else -> { if (value == IAC) dataByte(IAC); State.DATA }
                    }
                }
                State.OPTION -> { negotiate(value, replies); state = State.DATA }
                State.SUB_OPTION -> { terminalType = value == TTYPE; subLength = 0; state = State.SUB_DATA }
                State.SUB_DATA -> if (value == IAC) state = State.SUB_COMMAND else sub(value)
                State.SUB_COMMAND -> {
                    if (value == SE && terminalType && TTYPE in local && subLength == 1 && subByte == 1)
                        replies.addAll(frame(TTYPE, byteArrayOf(0) + "xterm-256color".encodeToByteArray()).asList())
                    if (value != SE) sub(if (value == IAC) IAC else -1)
                    state = if (value == SE) State.DATA else State.SUB_DATA
                }
            }
        }
        return Received(data.copyOf(size), replies.toByteArray())
    }

    private fun negotiate(option: Int, replies: MutableList<Byte>) {
        fun answer(command: Int) { replies.addAll(byteArrayOf(IAC.toByte(), command.toByte(), option.toByte()).asList()) }
        when (verb) {
            WILL -> if (option != ECHO && option != SGA) answer(DONT) else if (remote.add(option)) answer(DO)
            WONT -> if (remote.remove(option)) answer(DONT)
            DO -> if (option != NAWS && option != TTYPE && option != SGA) answer(WONT)
                else if (local.add(option)) {
                    answer(WILL)
                    if (option == NAWS) replies.addAll(window().asList())
                }
            DONT -> if (local.remove(option)) answer(WONT)
        }
    }

    fun resize(columns: Int, rows: Int): ByteArray {
        require(columns in 0..65535 && rows in 0..65535)
        if (this.columns == columns && this.rows == rows) return byteArrayOf()
        this.columns = columns
        this.rows = rows
        return if (NAWS in local) window() else byteArrayOf()
    }

    private fun window() = frame(NAWS, byteArrayOf((columns ushr 8).toByte(), columns.toByte(), (rows ushr 8).toByte(), rows.toByte()))
    private fun frame(option: Int, payload: ByteArray) =
        byteArrayOf(IAC.toByte(), SB.toByte(), option.toByte()) + escape(payload) + byteArrayOf(IAC.toByte(), SE.toByte())

    companion object {
        private const val IAC = 255
        private const val DONT = 254
        private const val DO = 253
        private const val WONT = 252
        private const val WILL = 251
        private const val SB = 250
        private const val SE = 240
        private const val ECHO = 1
        private const val SGA = 3
        private const val TTYPE = 24
        private const val NAWS = 31

        private fun escape(bytes: ByteArray): ByteArray {
            val output = ByteArray(bytes.size + bytes.count { it == IAC.toByte() })
            var i = 0
            for (b in bytes) { output[i++] = b; if (b == IAC.toByte()) output[i++] = b }
            return output
        }

        /** NVT CR LF for newline, CR NUL for literal carriage return, doubled IAC in data. */
        fun encode(bytes: ByteArray): ByteArray {
            val output = ByteArray(bytes.size * 2)
            var i = 0
            var n = 0
            while (i < bytes.size) {
                val b = bytes[i++]
                when (b.toInt()) {
                    13 -> { output[n++] = 13; output[n++] = if (bytes.getOrNull(i) == 10.toByte()) bytes[i++] else 0 }
                    10 -> { output[n++] = 13; output[n++] = 10 }
                    -1 -> { output[n++] = -1; output[n++] = -1 }
                    else -> output[n++] = b
                }
            }
            return output.copyOf(n)
        }
    }
}
