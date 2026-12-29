package kr.mydolphin.app

import kr.mydolphin.app.adb.AdbClient
import kr.mydolphin.app.adb.AdbKey
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.DataInputStream
import java.math.BigInteger
import java.net.InetAddress
import java.net.ServerSocket
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Base64
import kotlin.concurrent.thread

/** 진짜 adbd처럼 서명을 검사하는 가짜 서버로 접속 절차를 시험한다. */
class AdbClientTest {
    @get:Rule val tmp = TemporaryFolder()

    private class Msg(val cmd: String, val a0: Int, val a1: Int, val data: ByteArray)

    private class FakeAdbd(var trusted: String?, val approve: Boolean = true, val reply: (String) -> ByteArray?) {
        val server = ServerSocket(0, 5, InetAddress.getByName("127.0.0.1"))
        @Volatile var failure: Throwable? = null

        init {
            thread(isDaemon = true) {
                while (true) {
                    val s = runCatching { server.accept() }.getOrNull() ?: break
                    try { s.use { serve(DataInputStream(it.getInputStream()), it.getOutputStream()) } }
                    catch (_: java.io.IOException) { } catch (t: Throwable) { failure = t }
                }
            }
        }

        private fun read(i: DataInputStream): Msg {
            val h = ByteArray(24); i.readFully(h)
            val b = ByteBuffer.wrap(h).order(ByteOrder.LITTLE_ENDIAN)
            val c = b.int; val a0 = b.int; val a1 = b.int; val d = ByteArray(b.int); val sum = b.int
            check(b.int == c.inv()); i.readFully(d)
            check(sum == d.sumOf { it.toInt() and 0xff }) { "checksum" }
            return Msg(String(h, 0, 4), a0, a1, d)
        }

        private fun write(o: java.io.OutputStream, c: String, a0: Int, a1: Int, d: ByteArray = ByteArray(0)) {
            val b = ByteBuffer.allocate(24 + d.size).order(ByteOrder.LITTLE_ENDIAN)
            val ci = ByteBuffer.wrap(c.toByteArray()).order(ByteOrder.LITTLE_ENDIAN).int
            b.putInt(ci).putInt(a0).putInt(a1).putInt(d.size).putInt(0).putInt(ci.inv()).put(d)
            o.write(b.array()); o.flush()
        }

        private fun serve(i: DataInputStream, o: java.io.OutputStream) {
            check(read(i).cmd == "CNXN")
            var ok = false
            while (!ok) {
                val token = ByteArray(20) { (it * 7).toByte() }
                write(o, "AUTH", 1, 0, token)
                val m = read(i); check(m.cmd == "AUTH")
                if (m.a0 == 2) ok = trusted?.let { verify(it, token, m.data) } ?: false
                else {
                    check(m.a0 == 3 && m.data.last() == 0.toByte())
                    if (!approve) { Thread.sleep(3000); return }
                    trusted = String(m.data).substringBefore(' '); ok = true
                }
            }
            write(o, "CNXN", 0x01000001, 1 shl 20, "device::ro.product.name=fake".toByteArray())
            while (true) {
                val m = read(i)
                if (m.cmd != "OPEN") continue
                val out = reply(String(m.data).removePrefix("exec:").trimEnd('\u0000'))
                write(o, "OKAY", 9, m.a0)
                if (out == null) { Thread.sleep(5000); return }
                for (c in out.toList().chunked(4000)) {
                    write(o, "WRTE", 9, m.a0, c.toByteArray()); check(read(i).cmd == "OKAY")
                }
                write(o, "CLSE", 9, m.a0)
            }
        }

        /** 공개키 구조체를 직접 풀어 RSA 검증을 한다. */
        private fun verify(b64: String, token: ByteArray, sig: ByteArray): Boolean {
            val b = ByteBuffer.wrap(Base64.getDecoder().decode(b64)).order(ByteOrder.LITTLE_ENDIAN)
            check(b.capacity() == 524 && b.int == 64)
            val n0inv = b.int.toLong() and 0xffffffffL
            fun big() = ByteArray(256).also { b.get(it) }.let { BigInteger(1, it.reversedArray()) }
            val n = big(); val rr = big(); val e = b.int
            val w = BigInteger.ONE.shiftLeft(32)
            check(n.multiply(BigInteger.valueOf(n0inv)).mod(w) == w - BigInteger.ONE)
            check(rr == BigInteger.ONE.shiftLeft(4096).mod(n))
            val em = BigInteger(1, sig).modPow(BigInteger.valueOf(e.toLong()), n).toString(16)
            val hex = token.joinToString("") { "%02x".format(it) }
            return em.startsWith("1ffff") && em.endsWith("003021300906052b0e03021a05000414$hex")
        }
    }

    private fun key() = AdbKey.loadOrCreate(tmp.root.resolve("k"))

    @Test fun `처음에는 허용을 받고 다음에는 바로 접속한다`() {
        val big = ByteArray(50_000) { it.toByte() }
        val d = FakeAdbd(null) { if (it == "big") big else "[$it]".toByteArray() }
        var asked = 0
        AdbClient(key(), d.server.localPort).use { c ->
            assertTrue(c.connect { asked++ }.startsWith("device::"))
            assertEquals("[id]", String(c.exec("id")))
            assertArrayEquals(big, c.exec("big"))
        }
        assertEquals(1, asked)
        AdbClient(key(), d.server.localPort).use { c -> c.connect { asked++ }; assertEquals("[x]", String(c.exec("x"))) }
        assertEquals("저장된 키로는 다시 묻지 않는다", 1, asked)
        assertEquals(null, d.failure)
    }

    @Test fun `허용하지 않으면 AuthRequired`() {
        val d = FakeAdbd(null, approve = false) { null }
        assertThrows(AdbClient.AuthRequired::class.java) { AdbClient(key(), d.server.localPort).connect(500) }
    }

    @Test fun `응답이 없는 명령은 시간 초과로 끝나고 연결을 닫는다`() {
        val d = FakeAdbd(null) { null }
        val c = AdbClient(key(), d.server.localPort)
        c.connect()
        assertThrows(AdbClient.CommandTimeout::class.java) { c.exec("sleep", 300) }
        assertFalse(c.isConnected)
    }
}
