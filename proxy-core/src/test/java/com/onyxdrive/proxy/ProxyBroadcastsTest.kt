package com.onyxdrive.proxy

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test

class ProxyBroadcastsTest {

    @After
    fun tearDown() {
        NativeProxyBridge.setGeometryListener(null)
        NativeProxyBridge.clearGeometry()
        ProxyServiceController.updateStatus(ProxyStatus.Idle)
    }

    @Test
    fun broadcastContractConstantsMatchPublicApi() {
        assertEquals("com.onyxdrive.proxy.STARTED", ProxyBroadcasts.ACTION_PROXY_STARTED)
        assertEquals("com.onyxdrive.proxy.STOPPED", ProxyBroadcasts.ACTION_PROXY_STOPPED)
        assertEquals("width", ProxyBroadcasts.EXTRA_WIDTH)
        assertEquals("height", ProxyBroadcasts.EXTRA_HEIGHT)
        assertEquals("view_width", ProxyBroadcasts.EXTRA_VIEW_WIDTH)
        assertEquals("view_height", ProxyBroadcasts.EXTRA_VIEW_HEIGHT)
        assertEquals("dpi", ProxyBroadcasts.EXTRA_DPI)
    }

    @Test
    fun nativeGeometryCallbackUpdatesStatusAndListener() {
        var received: ProxyGeometry? = null
        NativeProxyBridge.setGeometryListener { received = it }

        NativeProxyBridge.onGeometryChanged(
            width = 1280,
            height = 720,
            viewWidth = 1200,
            viewHeight = 720,
            dpi = 145
        )

        assertNotNull(received)
        assertEquals(ProxyGeometry(1280, 720, 1200, 720, 145), received)
        assertEquals(received, NativeProxyBridge.lastGeometryFlow.value)
        assertEquals(
            ProxyStatus.Running(width = 1280, height = 720, dpi = 145),
            ProxyServiceController.statusFlow.value
        )
    }

    @Test
    fun nativeGeometryCallbackFallsBackViewSizeToFullDimensions() {
        NativeProxyBridge.onGeometryChanged(
            width = 800,
            height = 480,
            viewWidth = 0,
            viewHeight = 0,
            dpi = 130
        )

        assertEquals(
            ProxyGeometry(800, 480, 800, 480, 130),
            NativeProxyBridge.lastGeometryFlow.value
        )
    }

    @Test
    fun proxyStatusControllerTransitionsCleanly() {
        ProxyServiceController.updateStatus(ProxyStatus.Connecting("myChevrolet"))
        assertEquals(ProxyStatus.Connecting("myChevrolet"), ProxyServiceController.statusFlow.value)

        ProxyServiceController.updateStatus(ProxyStatus.DhuConnected("127.0.0.1:5000"))
        assertEquals(ProxyStatus.DhuConnected("127.0.0.1:5000"), ProxyServiceController.statusFlow.value)

        ProxyServiceController.updateStatus(ProxyStatus.Error("Timeout"))
        assertEquals(ProxyStatus.Error("Timeout"), ProxyServiceController.statusFlow.value)

        ProxyServiceController.updateStatus(ProxyStatus.Idle)
        assertEquals(ProxyStatus.Idle, ProxyServiceController.statusFlow.value)
    }

    @Test
    fun rfcommProtobufRoundTripsWifiStartAndInfoPayloads() {
        val encoded = RfcommProtobuf.encode(
            listOf(
                1 to "192.168.49.1",
                2 to 5288L,
                3 to "AA:BB:CC:DD:EE:FF",
                4 to 8L
            )
        )
        val decoded = RfcommProtobuf.decode(encoded)
        with(RfcommProtobuf) {
            assertEquals("192.168.49.1", decoded.str(1))
            assertEquals(5288L, decoded.long(2))
            assertEquals("AA:BB:CC:DD:EE:FF", decoded.str(3))
            assertEquals(8L, decoded.long(4))
        }
    }
}
