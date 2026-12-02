package cz.netkit.app.ssh

import java.io.File
import java.net.Socket
import java.util.concurrent.TimeUnit
import kotlin.test.*
import org.testng.annotations.Test

class TelnetConsoleWireTest {
    @Test(timeOut = 15000) fun loopbackFixture() = fixture(false)
    @Test(timeOut = 15000) fun pipeFixture() = fixture(true)

    private fun fixture(pipe: Boolean) {
        val file = listOf(File("../tools/testsrv/telnet_fixture.py"), File("tools/testsrv/telnet_fixture.py")).first { it.isFile }
        val command = mutableListOf("python3", "-I", file.canonicalPath)
        if (pipe) command += "--stdio"
        val process = ProcessBuilder(command).redirectError(ProcessBuilder.Redirect.INHERIT).start()
        try {
            val socket = if (pipe) object : Socket() {
                override fun getInputStream() = process.inputStream
                override fun getOutputStream() = process.outputStream
                override fun close() { process.outputStream.close(); process.inputStream.close() }
            } else Socket("127.0.0.1", process.inputStream.bufferedReader().readLine().toInt()).apply { soTimeout = 5000 }
            TelnetWire(socket).use { wire ->
                val reader = wire.input.bufferedReader()
                assertEquals("Připraven", reader.readLine())
                wire.resize(120,40)
                wire.write("ok")
                wire.write("\r")
                assertEquals("OK", reader.readLine())
                assertNull(reader.readLine())
            }
            assertTrue(process.waitFor(5, TimeUnit.SECONDS))
            assertEquals(0, process.exitValue())
        } finally { process.destroyForcibly() }
    }
}
