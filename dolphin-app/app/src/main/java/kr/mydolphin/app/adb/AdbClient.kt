package kr.mydolphin.app.adb

import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.DataInputStream
import java.io.IOException
import java.io.OutputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.net.SocketTimeoutException
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * 차 안의 adbd(127.0.0.1)에만 접속하는 아주 작은 ADB 클라이언트.
 * 명령을 하나씩 순서대로 실행하며, 여러 스레드에서 동시에 쓰지 않는다.
 */
class AdbClient(private val key: AdbKey, private val port: Int = 5555) : Closeable {

    class AuthRequired : IOException("차 화면에서 ADB 허용을 누르지 않았습니다")
    class CommandTimeout(val partial: ByteArray) : IOException("명령 시간 초과")

    private var socket: Socket? = null
    private lateinit var input: DataInputStream
    private lateinit var output: OutputStream
    private var nextId = 1

    /** @param onApprovalNeeded 차 화면에 허용 창이 뜰 때 호출된다. */
    fun connect(approvalTimeoutMs: Int = 60_000, onApprovalNeeded: () -> Unit = {}): String {
        close()
        val s = Socket()
        try {
            s.connect(InetSocketAddress(InetAddress.getByAddress(byteArrayOf(127, 0, 0, 1)), port), 3_000)
            s.tcpNoDelay = true
            s.soTimeout = 5_000
            input = DataInputStream(s.getInputStream().buffered())
            output = s.getOutputStream()
            send(CNXN, VERSION, MAX_DATA, "host::\u0000".toByteArray())
            var signed = false
            var sentPublicKey = false
            while (true) {
                val m = try {
                    read()
                } catch (e: SocketTimeoutException) {
                    throw if (sentPublicKey) AuthRequired() else e
                }
                when (m.command) {
                    CNXN -> {
                        socket = s
                        return String(m.data).trimEnd('\u0000')
                    }
                    AUTH -> if (m.arg0 == AUTH_TOKEN) {
                        if (!signed) {
                            send(AUTH, AUTH_SIGNATURE, 0, key.sign(m.data))
                            signed = true
                        } else if (!sentPublicKey) {
                            onApprovalNeeded()
                            s.soTimeout = approvalTimeoutMs
                            send(AUTH, AUTH_PUBLIC_KEY, 0, key.publicKeyPayload("mydolphin@car"))
                            sentPublicKey = true
                        } else throw AuthRequired()
                    }
                    else -> throw IOException("예상 못한 ADB 응답 0x${m.command.toString(16)}")
                }
            }
        } catch (e: Exception) {
            s.close()
            throw e
        }
    }

    /** 명령을 실행하고 출력(표준오류 포함)을 바이트로 돌려준다. */
    fun exec(command: String, timeoutMs: Long = 10_000): ByteArray {
        val s = socket ?: throw IOException("ADB에 연결되어 있지 않습니다")
        val local = nextId++
        val out = ByteArrayOutputStream()
        val deadline = System.nanoTime() + timeoutMs * 1_000_000
        try {
            send(OPEN, local, 0, "exec:$command\u0000".toByteArray())
            var remote = 0
            while (true) {
                val left = (deadline - System.nanoTime()) / 1_000_000
                if (left <= 0) throw SocketTimeoutException()
                s.soTimeout = left.toInt().coerceAtLeast(1)
                val m = read()
                if (m.arg1 != local) continue // 이미 끝난 명령의 늦은 응답
                when (m.command) {
                    OKAY -> remote = m.arg0
                    WRTE -> {
                        out.write(m.data)
                        send(OKAY, local, m.arg0)
                    }
                    CLSE -> {
                        if (remote == 0 && out.size() == 0) throw IOException("shell 실행이 거부되었습니다")
                        send(CLSE, local, m.arg0)
                        return out.toByteArray()
                    }
                }
            }
        } catch (e: SocketTimeoutException) {
            close() // 스트림 중간에서 끊겼으므로 이 연결은 더 쓰지 않는다
            throw CommandTimeout(out.toByteArray())
        } catch (e: IOException) {
            close()
            throw e
        }
    }

    val isConnected get() = socket != null

    override fun close() {
        runCatching { socket?.close() }
        socket = null
    }

    private class Message(val command: Int, val arg0: Int, val arg1: Int, val data: ByteArray)

    private fun read(): Message {
        val head = ByteArray(24)
        input.readFully(head)
        val b = ByteBuffer.wrap(head).order(ByteOrder.LITTLE_ENDIAN)
        val cmd = b.int; val a0 = b.int; val a1 = b.int; val len = b.int; b.int
        if (b.int != cmd.inv() || len !in 0..MAX_DATA) throw IOException("ADB 응답 형식 오류")
        val data = ByteArray(len)
        input.readFully(data)
        return Message(cmd, a0, a1, data)
    }

    private fun send(cmd: Int, a0: Int, a1: Int, data: ByteArray = ByteArray(0)) {
        val b = ByteBuffer.allocate(24 + data.size).order(ByteOrder.LITTLE_ENDIAN)
        b.putInt(cmd).putInt(a0).putInt(a1).putInt(data.size)
        b.putInt(data.sumOf { it.toInt() and 0xff }).putInt(cmd.inv()).put(data)
        output.write(b.array())
        output.flush()
    }

    companion object {
        private const val CNXN = 0x4e584e43
        private const val AUTH = 0x48545541
        private const val OPEN = 0x4e45504f
        private const val OKAY = 0x59414b4f
        private const val CLSE = 0x45534c43
        private const val WRTE = 0x45545257
        private const val VERSION = 0x01000000
        private const val MAX_DATA = 256 * 1024
        private const val AUTH_TOKEN = 1
        private const val AUTH_SIGNATURE = 2
        private const val AUTH_PUBLIC_KEY = 3
    }
}
