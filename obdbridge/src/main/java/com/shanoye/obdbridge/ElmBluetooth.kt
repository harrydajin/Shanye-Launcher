@file:Suppress("DEPRECATION", "MissingPermission")

package com.shanoye.obdbridge

import android.bluetooth.*
import android.content.Context
import android.os.Build
import android.os.SystemClock
import java.io.IOException
import java.util.UUID
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.TimeUnit

internal class ClassicElm(device: BluetoothDevice) : ElmLink {
    private val socket = device.createRfcommSocketToServiceRecord(
        UUID.fromString("00001101-0000-1000-8000-00805f9b34fb"))

    override fun connect() = socket.connect()

    override fun request(command: String, timeoutMs: Long): String {
        val input = socket.inputStream
        socket.outputStream.apply {
            write((command + "\r").toByteArray(Charsets.US_ASCII))
            flush()
        }
        val reply = ElmReply()
        val deadline = SystemClock.elapsedRealtime() + timeoutMs
        val buffer = ByteArray(256)
        while (SystemClock.elapsedRealtime() < deadline) {
            val count = minOf(buffer.size, input.available())
            if (count > 0) {
                val n = input.read(buffer, 0, count)
                if (n < 0) throw IOException("蓝牙串口已断开")
                reply.add(buffer.copyOf(n))?.let { return it }
            } else Thread.sleep(12)
        }
        throw IOException("$command 未收到结束符")
    }

    override fun close() = socket.close()
}

/** 每次连接独立实例。只有工作线程发起 GATT 操作，回调线程只投递结果。 */
internal class BleElm(private val context: Context, private val device: BluetoothDevice) : ElmLink {
    private enum class Ack { CONNECT, DISCOVER, NOTIFY, WRITE, FAILED }
    private val acks = ArrayBlockingQueue<Ack>(8)
    private val packets = ArrayBlockingQueue<ByteArray>(128)
    @Volatile private var error: String? = null
    @Volatile private var gatt: BluetoothGatt? = null
    @Volatile private var rx: BluetoothGattCharacteristic? = null
    private lateinit var tx: BluetoothGattCharacteristic
    private val cccd = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")

    private fun fail(msg: String) {
        if (error == null) error = msg
        acks.offer(Ack.FAILED)
        packets.offer(byteArrayOf())
    }

    private fun ack(operation: Ack, status: Int) {
        if (status != BluetoothGatt.GATT_SUCCESS) fail("BLE $operation 错误 $status")
        else if (!acks.offer(operation)) fail("BLE 应答队列已满")
    }

    private fun checkLink() {
        error?.let { throw IOException(it) }
    }

    private fun await(expected: Ack, timeout: Long) {
        checkLink()
        val value = acks.poll(timeout, TimeUnit.MILLISECONDS)
        checkLink()
        if (value != expected) throw IOException("BLE $expected 超时或应答异常")
    }

    private val callback = object : BluetoothGattCallback() {
        override fun onConnectionStateChange(g: BluetoothGatt, status: Int, state: Int) {
            if (status != 0 || state == BluetoothProfile.STATE_DISCONNECTED) fail("BLE 已断开 ($status)")
            else if (state == BluetoothProfile.STATE_CONNECTED) ack(Ack.CONNECT, status)
        }

        override fun onServicesDiscovered(g: BluetoothGatt, status: Int) = ack(Ack.DISCOVER, status)
        override fun onDescriptorWrite(g: BluetoothGatt, d: BluetoothGattDescriptor, status: Int) {
            if (d.uuid == cccd) ack(Ack.NOTIFY, status)
        }
        override fun onCharacteristicWrite(g: BluetoothGatt, c: BluetoothGattCharacteristic, status: Int) {
            if (c === tx) ack(Ack.WRITE, status)
        }

        override fun onCharacteristicChanged(g: BluetoothGatt, c: BluetoothGattCharacteristic, value: ByteArray) {
            if (c === rx && value.isNotEmpty() && !packets.offer(value.copyOf())) fail("BLE 数据积压")
        }
        @Deprecated("Android 12 及以下")
        override fun onCharacteristicChanged(g: BluetoothGatt, c: BluetoothGattCharacteristic) {
            if (Build.VERSION.SDK_INT < 33) c.value?.let { onCharacteristicChanged(g, c, it) }
        }
    }

    override fun connect() {
        val g = synchronized(this) {
            checkLink()
            val connection = device.connectGatt(context, false, callback, BluetoothDevice.TRANSPORT_LE)
                ?: throw IOException("无法建立 BLE 连接")
            gatt = connection
            connection
        }
        await(Ack.CONNECT, 12000)
        if (!g.discoverServices()) throw IOException("无法发现 BLE 服务")
        await(Ack.DISCOVER, 9000)
        val characteristics = g.services.flatMap { it.characteristics }
        val ports = characteristics.map { c ->
            val p = c.properties
            ElmPort(c.service.uuid.toString(), c.uuid.toString(),
                p and (BluetoothGattCharacteristic.PROPERTY_WRITE or BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE) != 0,
                p and (BluetoothGattCharacteristic.PROPERTY_NOTIFY or BluetoothGattCharacteristic.PROPERTY_INDICATE) != 0)
        }
        val pair = ElmPorts.choose(ports) ?: throw IOException("没有匹配的 BLE 串口，请确认已选择 OBD 适配器")
        tx = characteristics[pair.tx]
        val receive = characteristics[pair.rx]
        rx = receive
        if (!g.setCharacteristicNotification(receive, true)) throw IOException("无法开启 BLE 通知")
        val d = receive.getDescriptor(cccd) ?: throw IOException("BLE 串口缺少通知描述符")
        val flags = if (receive.properties and BluetoothGattCharacteristic.PROPERTY_NOTIFY != 0)
            BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE else BluetoothGattDescriptor.ENABLE_INDICATION_VALUE
        val ok = if (Build.VERSION.SDK_INT >= 33) g.writeDescriptor(d, flags) == BluetoothStatusCodes.SUCCESS
            else { d.value = flags; g.writeDescriptor(d) }
        if (!ok) throw IOException("BLE 通知订阅失败")
        await(Ack.NOTIFY, 4500)
    }

    override fun request(command: String, timeoutMs: Long): String {
        checkLink()
        val g = gatt ?: throw IOException("BLE 未连接")
        packets.clear()
        val bytes = (command + "\r").toByteArray(Charsets.US_ASCII)
        val kind = if (tx.properties and BluetoothGattCharacteristic.PROPERTY_WRITE != 0)
            BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT else BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE
        val ok = if (Build.VERSION.SDK_INT >= 33) g.writeCharacteristic(tx, bytes, kind) == BluetoothStatusCodes.SUCCESS
            else { tx.writeType = kind; tx.value = bytes; g.writeCharacteristic(tx) }
        if (!ok) throw IOException("BLE 指令发送失败")
        await(Ack.WRITE, 3000)
        val reply = ElmReply()
        val end = SystemClock.elapsedRealtime() + timeoutMs
        while (true) {
            checkLink()
            val packet = packets.poll((end - SystemClock.elapsedRealtime()).coerceAtLeast(0L), TimeUnit.MILLISECONDS)
                ?: throw IOException("$command 未收到结束符")
            checkLink()
            reply.add(packet)?.let { return it }
        }
    }

    override fun close() {
        fail("已停止")
        val g = synchronized(this) { gatt.also { gatt = null } } ?: return
        runCatching { g.disconnect() }
        runCatching { g.close() }
    }
}
