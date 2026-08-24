package com.screencast.receiver

import android.media.MediaCodec
import android.media.MediaFormat
import android.view.Surface
import java.io.ByteArrayInputStream
import java.io.DataInputStream
import java.net.Socket
import java.nio.ByteBuffer

class H264Receiver(
    private val socket: Socket,
    private val surface: Surface,
    private val status: (String) -> Unit
) {
    fun run() {
        var decoder: MediaCodec? = null
        try {
            socket.tcpNoDelay = true
            socket.keepAlive = true
            val input = DataInputStream(socket.getInputStream().buffered())

            while (true) {
                val (type, data) = Protocol.readPacket(input)
                when (type) {
                    Protocol.TYPE_CONFIG -> {
                        decoder?.safeRelease()
                        decoder = createDecoder(data)
                        status("Yayın başladı")
                    }
                    Protocol.TYPE_FRAME -> {
                        val d = decoder ?: continue
                        if (data.size < 12) continue
                        val frame = DataInputStream(ByteArrayInputStream(data))
                        val ptsUs = frame.readLong()
                        val flags = frame.readInt()
                        val payload = ByteArray(data.size - 12)
                        frame.readFully(payload)

                        val inputIndex = d.dequeueInputBuffer(10_000)
                        if (inputIndex >= 0) {
                            val buffer = d.getInputBuffer(inputIndex) ?: continue
                            buffer.clear()
                            buffer.put(payload)
                            d.queueInputBuffer(inputIndex, 0, payload.size, ptsUs, flags and MediaCodec.BUFFER_FLAG_KEY_FRAME)
                        }
                        drainDecoder(d)
                    }
                }
            }
        } catch (e: Throwable) {
            status("Bağlantı kesildi: ${e.message ?: e.javaClass.simpleName}")
        } finally {
            decoder?.safeRelease()
            try { socket.close() } catch (_: Throwable) {}
        }
    }

    private fun createDecoder(configData: ByteArray): MediaCodec {
        val input = DataInputStream(ByteArrayInputStream(configData))
        val width = input.readInt()
        val height = input.readInt()
        val csd0Size = input.readInt()
        require(csd0Size in 1..1_000_000) { "Invalid csd-0 size" }
        val csd0 = ByteArray(csd0Size).also { input.readFully(it) }
        val csd1Size = input.readInt()
        require(csd1Size in 0..1_000_000) { "Invalid csd-1 size" }
        val csd1 = ByteArray(csd1Size).also { input.readFully(it) }

        val format = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, width, height).apply {
            setByteBuffer("csd-0", ByteBuffer.wrap(csd0))
            if (csd1.isNotEmpty()) setByteBuffer("csd-1", ByteBuffer.wrap(csd1))
            setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 8 * 1024 * 1024)
        }

        return MediaCodec.createDecoderByType(MediaFormat.MIMETYPE_VIDEO_AVC).apply {
            configure(format, surface, null, 0)
            start()
        }
    }

    private fun drainDecoder(decoder: MediaCodec) {
        val info = MediaCodec.BufferInfo()
        while (true) {
            when (val output = decoder.dequeueOutputBuffer(info, 0)) {
                MediaCodec.INFO_TRY_AGAIN_LATER -> return
                MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> status("Decoder: ${decoder.outputFormat}")
                else -> if (output >= 0) decoder.releaseOutputBuffer(output, true)
            }
        }
    }

    private fun MediaCodec.safeRelease() {
        try { stop() } catch (_: Throwable) {}
        try { release() } catch (_: Throwable) {}
    }
}
