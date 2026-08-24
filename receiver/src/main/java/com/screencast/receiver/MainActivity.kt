package com.screencast.receiver

import android.app.Activity
import android.os.Bundle
import android.view.SurfaceView
import android.widget.TextView
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.ServerSocket

class MainActivity : Activity() {
    private lateinit var surface: SurfaceView
    private lateinit var status: TextView
    private var server: ReceiverServer? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        surface = findViewById(R.id.surface)
        status = findViewById(R.id.status)
        server = ReceiverServer { msg -> runOnUiThread { status.text = msg } }
        server!!.start(surface)
    }

    override fun onDestroy() {
        server?.stop()
        super.onDestroy()
    }
}

class ReceiverServer(private val status: (String) -> Unit) {
    @Volatile private var running = true
    private var serverThread: Thread? = null
    private var udp: DatagramSocket? = null
    private var tcp: ServerSocket? = null

    fun start(surface: SurfaceView) {
        serverThread = Thread({
            try {
                udp = DatagramSocket(Protocol.DISCOVERY_PORT).apply { broadcast = true }
                tcp = ServerSocket(Protocol.STREAM_PORT)

                Thread({
                    val buf = ByteArray(256)
                    while (running) {
                        try {
                            val packet = DatagramPacket(buf, buf.size)
                            udp?.receive(packet)
                            val text = String(packet.data, 0, packet.length)
                            if (text == Protocol.DISCOVERY) {
                                val response = (Protocol.RESPONSE_PREFIX + "Android TV / TV Box").toByteArray()
                                udp?.send(DatagramPacket(response, response.size, packet.address, packet.port))
                            }
                        } catch (_: Throwable) { if (running) { } }
                    }
                }, "DiscoveryResponder").start()

                status("ScreenCast Receiver hazır\nTelefon bağlantısı bekleniyor...")
                while (running) {
                    val socket = tcp!!.accept()
                    status("Telefon bağlandı: ${socket.inetAddress.hostAddress}")
                    Thread({ H264Receiver(socket, surface.holder.surface, status).run() }, "H264Receiver").start()
                }
            } catch (e: Throwable) {
                if (running) status("Receiver hatası: ${e.message}")
            } finally {
                try { udp?.close() } catch (_: Throwable) {}
                try { tcp?.close() } catch (_: Throwable) {}
            }
        }, "ReceiverServer").also { it.start() }
    }

    fun stop() {
        running = false
        try { udp?.close() } catch (_: Throwable) {}
        try { tcp?.close() } catch (_: Throwable) {}
        try { serverThread?.interrupt() } catch (_: Throwable) {}
    }
}
