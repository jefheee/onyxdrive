package com.onyxdrive.proxy

import android.Manifest
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothSocket
import android.net.InetAddresses
import android.os.Build
import android.os.SystemClock
import android.util.Log
import androidx.annotation.RequiresPermission
import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.DataInputStream
import java.io.IOException
import java.io.OutputStream
import java.net.Inet4Address
import java.net.InetAddress
import java.nio.ByteBuffer
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/**
 * Wi-Fi credentials provided by the car head unit during wireless AA Bluetooth RFCOMM bootstrap.
 * Overrides [toString] so the Wi-Fi passphrase is never leaked into logcat.
 */
data class CarWifiInfo(
    val ssid: String,
    val key: String,
    val bssid: String,
    val securityMode: Int
) {
    override fun toString(): String =
        "CarWifiInfo(ssid='$ssid', bssid='**:**:**:**:${bssid.takeLast(5)}', securityMode=$securityMode, keyLen=${key.length})"
}

/**
 * Resolved TCP endpoint + Wi-Fi AP credentials returned by [CarBootstrap].
 */
data class CarEndpoint(
    val ip: String,
    val port: Int,
    val wifi: CarWifiInfo
)

/**
 * Minimal hand-rolled protobuf codec used for Wireless Android Auto RFCOMM bootstrap frames.
 */
internal object RfcommProtobuf {
    /** Decodes top-level protobuf fields: varint as [Long], length-delimited as [ByteArray]; last value wins. */
    fun decode(bytes: ByteArray): Map<Int, Any> {
        val map = HashMap<Int, Any>()
        var i = 0

        fun readVarint(): Long? {
            var value = 0L
            var shift = 0
            while (i < bytes.size && shift < 64) {
                val b = bytes[i++].toInt()
                value = value or ((b and 0x7f).toLong() shl shift)
                if (b and 0x80 == 0) return value
                shift += 7
            }
            return null
        }

        while (i < bytes.size) {
            val key = readVarint() ?: break
            val field = (key ushr 3).toInt()
            when ((key and 7).toInt()) {
                0 -> map[field] = readVarint() ?: break
                1 -> i += 8
                2 -> {
                    val len = readVarint() ?: break
                    if (len < 0 || len > bytes.size - i) break
                    map[field] = bytes.copyOfRange(i, i + len.toInt())
                    i += len.toInt()
                }
                5 -> i += 4
                else -> break
            }
        }
        return map
    }

    /** Encodes [Long] as varint and [String]/[ByteArray] as length-delimited protobuf fields. */
    fun encode(fields: List<Pair<Int, Any>>): ByteArray = ByteArrayOutputStream().apply {
        fun writeVarint(v: Long) {
            var x = v
            while (x and 0x7fL.inv() != 0L) {
                write(((x and 0x7f) or 0x80).toInt())
                x = x ushr 7
            }
            write(x.toInt())
        }
        fields.forEach { (field, value) ->
            if (value is Long) {
                writeVarint(field.toLong() shl 3)
                writeVarint(value)
            } else {
                val payload = value as? ByteArray ?: (value as String).encodeToByteArray()
                writeVarint((field.toLong() shl 3) or 2)
                writeVarint(payload.size.toLong())
                write(payload)
            }
        }
    }.toByteArray()

    fun Map<Int, Any>.long(field: Int): Long? = this[field] as? Long

    fun Map<Int, Any>.str(field: Int): String? = (this[field] as? ByteArray)?.decodeToString()
}

/**
 * Wireless Android Auto Bluetooth RFCOMM bootstrapper.
 *
 * Ported & modernized from `refs/aa-proxy-wireless/CarBootstrap.kt`.
 * [ready] gates RFCOMM connection attempts until the car's ACL link has settled, preventing
 * Bluetooth cold-start page collisions (`CONTROLLER_BUSY`).
 */
class CarBootstrap(
    private val device: BluetoothDevice,
    private val ready: () -> Boolean
) : Closeable {
    private class Frame(val id: Int, val data: ByteArray)

    private val queue = LinkedBlockingQueue<Frame>()
    private val lock = Any()

    @Volatile
    private var socket: BluetoothSocket? = null

    @Volatile
    private var out: OutputStream? = null

    private val closed = CountDownLatch(1)

    @Volatile
    private var done = false

    @RequiresPermission(Manifest.permission.BLUETOOTH_CONNECT)
    fun start(): CarEndpoint {
        val rfcommSocket = connect()
        val input = DataInputStream(rfcommSocket.inputStream)
        out = rfcommSocket.outputStream
        thread(isDaemon = true, name = "OnyxCarBootstrapReader") { readLoop(input) }
        return endpoint()
    }

    /** True when the car re-sent WifiStartRequest on the open RFCOMM link for a new session. */
    val restartRequested: Boolean
        get() = queue.peek()?.id == START_REQ

    /** Runs the RFCOMM handshake on the already-open link to obtain the car's Wi-Fi + TCP endpoint. */
    fun endpoint(): CarEndpoint {
        done = false
        try {
            return bootstrap()
        } finally {
            done = true
        }
    }

    fun sendConnectStatus() {
        send(CONNECT_STATUS, RfcommProtobuf.encode(listOf(1 to 0L)))
    }

    override fun close() {
        closed.countDown()
        try {
            socket?.close()
        } catch (e: IOException) {
            Log.d(TAG, "RFCOMM close failed: ${e.message}")
        }
    }

    @RequiresPermission(Manifest.permission.BLUETOOTH_CONNECT)
    private fun connect(): BluetoothSocket {
        val deadline = SystemClock.elapsedRealtime() + CONNECT_WINDOW_MS
        var lastError: IOException? = null
        while (SystemClock.elapsedRealtime() < deadline) {
            if (ready()) {
                val rfcomm = device.createRfcommSocketToServiceRecord(AAW_UUID)
                socket = rfcomm
                if (closed.count == 0L) {
                    runCatching { rfcomm.close() }
                    break
                }
                try {
                    Log.d(TAG, "RFCOMM connecting to wireless AA service")
                    rfcomm.connect()
                    Log.i(TAG, "RFCOMM connected")
                    return rfcomm
                } catch (e: IOException) {
                    Log.d(TAG, "RFCOMM connect failed: ${e.message}")
                    runCatching { rfcomm.close() }
                    lastError = e
                }
            }
            if (closed.await(RETRY_POLL_MS, TimeUnit.MILLISECONDS)) break
        }
        throw lastError ?: IOException("Car Bluetooth link not ready within ${CONNECT_WINDOW_MS}ms")
    }

    private fun readLoop(input: DataInputStream) {
        try {
            while (true) {
                val len = input.readUnsignedShort()
                val id = input.readUnsignedShort()
                val data = ByteArray(len).also(input::readFully)
                if (id != PING_REQ && id != PING_RSP) {
                    val summary = if (id == WIFI_INFO_RSP) "$len bytes (redacted)" else "${data.size} bytes"
                    Log.d(TAG, "RFCOMM rx id=$id $summary")
                }
                when {
                    id == PING_REQ -> send(PING_RSP, data)
                    id == PING_RSP -> Unit
                    done && id != START_REQ -> Log.d(TAG, "Dropping post-bootstrap car frame id=$id")
                    else -> queue.put(Frame(id, data))
                }
            }
        } catch (e: IOException) {
            Log.d(TAG, "RFCOMM reader stopped: ${e.message}")
            queue.put(EOF)
        }
    }

    private fun send(id: Int, data: ByteArray = ByteArray(0)) {
        if (id != PING_RSP) {
            Log.d(TAG, "RFCOMM tx id=$id (${data.size} bytes)")
        }
        val frame = ByteBuffer.allocate(4 + data.size)
            .putShort(data.size.toShort())
            .putShort(id.toShort())
            .put(data)
            .array()
        synchronized(lock) {
            val stream = out ?: throw IOException("RFCOMM not connected")
            stream.write(frame)
            stream.flush()
        }
    }

    private fun bootstrap(): CarEndpoint {
        val deadline = SystemClock.elapsedRealtime() + HANDSHAKE_TIMEOUT_MS

        fun remainingMs(): Long = deadline - SystemClock.elapsedRealtime()

        fun poll(ms: Long): Frame? =
            queue.poll(ms.coerceAtLeast(0L), TimeUnit.MILLISECONDS)?.also {
                if (it === EOF) throw IOException("Car closed RFCOMM during bootstrap")
            }

        fun timeout() = IOException("Car RFCOMM bootstrap timed out")

        fun awaitStartRequest(): Pair<String, Int> {
            var projection: Pair<String, Int>? = null
            var count = 0
            while (true) {
                val frame = poll(if (projection == null) remainingMs() else minOf(3_000L, remainingMs()))
                    ?: return projection ?: throw timeout()
                if (++count > 32) throw IOException("Too many RFCOMM frames before WifiStartRequest")
                val msg = RfcommProtobuf.decode(frame.data)
                with(RfcommProtobuf) {
                    when (frame.id) {
                        VERSION_REQ -> {
                            Log.i(TAG, "Car VersionRequest ${msg[1]}.${msg[2]}")
                            val stableId = { tag: String ->
                                UUID.nameUUIDFromBytes("${device.address}/$tag".encodeToByteArray()).toString()
                            }
                            val devId = stableId("device")
                            send(
                                VERSION_RSP,
                                encode(
                                    listOfNotNull(
                                        msg.long(1)?.let { 1 to it },
                                        msg.long(2)?.let { 2 to it },
                                        3 to devId.take(8),
                                        4 to 0L,
                                        6 to encode(listOf(1 to devId, 2 to stableId("lifetime")))
                                    )
                                )
                            )
                            projection = (msg[5] as? ByteArray)?.let(::parseProjectionEndpoint) ?: projection
                        }

                        START_REQ -> {
                            val ip = msg.str(1)
                            val port = msg.long(2)
                            if (ip.isNullOrEmpty() || port == null || port !in 1..65535) {
                                throw IOException("Invalid WifiStartRequest $ip:$port")
                            }
                            return ip to port.toInt()
                        }

                        else -> Log.d(TAG, "Ignoring RFCOMM frame id=${frame.id}")
                    }
                }
            }
        }

        val (ip, port) = awaitStartRequest()
        Log.i(TAG, "Car head unit endpoint $ip:$port")

        send(WIFI_INFO_REQ)
        send(START_RSP, RfcommProtobuf.encode(listOf(3 to 0L)))

        repeat(8) {
            val frame = poll(remainingMs()) ?: throw timeout()
            if (frame.id == WIFI_INFO_RSP) {
                val msg = RfcommProtobuf.decode(frame.data)
                return with(RfcommProtobuf) {
                    CarEndpoint(
                        ip = ip,
                        port = port,
                        wifi = CarWifiInfo(
                            ssid = msg.str(1).orEmpty(),
                            key = msg.str(2).orEmpty(),
                            bssid = msg.str(3).orEmpty(),
                            securityMode = msg.long(4)?.toInt() ?: 0
                        )
                    )
                }
            }
            Log.d(TAG, "Ignoring RFCOMM frame id=${frame.id} while waiting for WifiInfoResponse")
        }
        throw IOException("No WifiInfoResponse received from car")
    }

    private fun parseProjectionEndpoint(data: ByteArray): Pair<String, Int>? {
        val msg = RfcommProtobuf.decode(data)
        return with(RfcommProtobuf) {
            val ip = msg.str(1)?.takeIf(::isValidIpv4)
            val port = msg.long(2)?.takeIf { it in 1..65535 }?.toInt()
            if (ip != null && port != null) ip to port else null
        }
    }

    private fun isValidIpv4(ip: String): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            return InetAddresses.isNumericAddress(ip) &&
                InetAddresses.parseNumericAddress(ip) is Inet4Address
        }
        val parts = ip.split('.')
        if (parts.size != 4) return false
        if (parts.any { it.toIntOrNull() !in 0..255 }) return false
        return runCatching { InetAddress.getByName(ip) is Inet4Address }.getOrDefault(false)
    }

    companion object {
        private const val TAG = "OnyxCarBootstrap"
        val AAW_UUID: UUID = UUID.fromString("4de17a00-52cb-11e6-bdf4-0800200c9a66")
        const val CONNECT_WINDOW_MS = 120_000L
        const val RETRY_POLL_MS = 1_500L
        const val HANDSHAKE_TIMEOUT_MS = 60_000L

        private val EOF = Frame(-1, ByteArray(0))
        internal const val START_REQ = 1
        internal const val WIFI_INFO_REQ = 2
        internal const val WIFI_INFO_RSP = 3
        internal const val VERSION_REQ = 4
        internal const val VERSION_RSP = 5
        internal const val CONNECT_STATUS = 6
        internal const val START_RSP = 7
        internal const val PING_REQ = 8
        internal const val PING_RSP = 9
    }
}
