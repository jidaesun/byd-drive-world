package kr.mydolphin.app.report

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothProfile
import android.content.Context
import kr.mydolphin.app.vehicle.BydVehicleReader
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

/** 이미 차에 등록된 폰의 블루투스 신호 세기를 잰다. 새 폰을 등록하거나 설정을 바꾸지 않는다. */
@SuppressLint("MissingPermission") // 차는 API 29라 설치할 때 허용되는 BLUETOOTH 권한이면 된다
object PhoneRssi {
    class Phone(val name: String, val connected: Boolean?, internal val device: BluetoothDevice)
    class Result(val values: List<Int>, val method: String, val log: List<String>)

    fun phones(): List<Phone> {
        val adapter = BluetoothAdapter.getDefaultAdapter() ?: return emptyList()
        return adapter.bondedDevices.orEmpty().map { d ->
            // 공개 API에는 연결 여부가 없어 내부 메서드를 읽기 용도로만 쓴다. 없으면 "알 수 없음".
            val on = runCatching { d.javaClass.getMethod("isConnected").invoke(d) as Boolean }.getOrNull()
            Phone(d.name ?: "이름 없음", on, d)
        }.sortedByDescending { it.connected == true }
    }

    fun measure(context: Context, phone: Phone, progress: (String) -> Unit): Result {
        val log = ArrayList<String>()
        val ways = listOf("일반 블루투스" to BluetoothDevice.TRANSPORT_BREDR, "저전력 블루투스" to BluetoothDevice.TRANSPORT_LE)
        for ((name, transport) in ways) {
            progress("$name 방식으로 재는 중…")
            val values = try {
                tryTransport(context, phone.device, transport, log, name)
            } catch (t: Throwable) {
                log += "$name: ${BydVehicleReader.describe(t)}"
                emptyList()
            }
            if (values.isNotEmpty()) return Result(values, name, log)
        }
        return Result(emptyList(), "", log)
    }

    private fun tryTransport(
        context: Context, device: BluetoothDevice, transport: Int, log: MutableList<String>, name: String,
    ): List<Int> {
        val connected = LinkedBlockingQueue<Pair<Int, Int>>()
        val rssi = LinkedBlockingQueue<Pair<Int, Int>>()
        val gatt = device.connectGatt(context, false, object : BluetoothGattCallback() {
            override fun onConnectionStateChange(g: BluetoothGatt, status: Int, newState: Int) { connected.put(status to newState) }
            override fun onReadRemoteRssi(g: BluetoothGatt, value: Int, status: Int) { rssi.put(value to status) }
        }, transport) ?: run { log += "$name: 연결 시도 불가"; return emptyList() }
        try {
            val state = connected.poll(12, TimeUnit.SECONDS)
            log += "$name: " + when {
                state == null -> "연결 응답 없음"
                state.second == BluetoothProfile.STATE_CONNECTED -> "연결됨"
                else -> "연결 안 됨 (코드 ${state.first})"
            }
            // 이미 연결된 폰은 위 연결이 실패해도 신호 세기를 돌려줄 수 있어 계속 시도한다.
            val out = ArrayList<Int>()
            var misses = 0
            while (out.size < 5 && misses < 2) {
                val asked = gatt.readRemoteRssi()
                val r = if (asked) rssi.poll(2, TimeUnit.SECONDS) else null
                // 127은 "값 없음"을 뜻한다.
                if (r != null && r.second == BluetoothGatt.GATT_SUCCESS && r.first in -127..20) out += r.first
                else { misses++; log += "$name: 읽기 실패 (요청=$asked, 응답=$r)" }
                Thread.sleep(500)
            }
            log += "$name: 값 $out"
            return out
        } finally {
            gatt.disconnect()
            gatt.close()
        }
    }
}
