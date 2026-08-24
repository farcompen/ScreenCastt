package com.screencast.sender

import android.app.*
import android.content.Intent
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.*
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.net.Socket
import java.nio.ByteBuffer

class ScreenCastService : Service() {

    private var projection: MediaProjection? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var codec: MediaCodec? = null
    private var socket: Socket? = null
    private var out: DataOutputStream? = null

    @Volatile
    private var running = false

    private var worker: Thread? = null

    override fun onCreate() {
        super.onCreate()

        createChannel()

        startForeground(
            1,
            notification("ScreenCast yayın yapıyor")
        )
    }

    override fun onStartCommand(
        intent: Intent?,
        flags: Int,
        startId: Int
    ): Int {

        if (running) {
            return START_NOT_STICKY
        }

        val data =
            intent?.getParcelableExtra<Intent>("projectionData")
                ?: return START_NOT_STICKY

        val resultCode =
            intent.getIntExtra("resultCode", -1)

        val ip =
            intent.getStringExtra("receiverIp")
                ?: return START_NOT_STICKY

        /*
         * HATA BURADAYDI.
         *
         * Yanlış:
         * Thread { startStreaming(...), "ScreenCastEncoder" }
         *
         * Doğru:
         */
        worker = Thread(
            {
                startStreaming(
                    resultCode,
                    data,
                    ip
                )
            },
            "ScreenCastEncoder"
        ).also {
            it.start()
        }

        return START_NOT_STICKY
    }

    private fun startStreaming(
        resultCode: Int,
        data: Intent,
        ip: String
    ) {

        try {

            socket = Socket(
                ip,
                Protocol.STREAM_PORT
            ).apply {
                tcpNoDelay = true
                keepAlive = true
                sendBufferSize = 1 shl 20
            }

            out = DataOutputStream(
                socket!!.getOutputStream().buffered()
            )

            val pm =
                getSystemService(
                    MEDIA_PROJECTION_SERVICE
                ) as MediaProjectionManager

            projection =
                pm.getMediaProjection(
                    resultCode,
                    data
                )

            val width = 1280
            val height = 720
            val dpi = resources.displayMetrics.densityDpi

            val format =
                MediaFormat.createVideoFormat(
                    MediaFormat.MIMETYPE_VIDEO_AVC,
                    width,
                    height
                ).apply {

                    setInteger(
                        MediaFormat.KEY_COLOR_FORMAT,
                        MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface
                    )

                    setInteger(
                        MediaFormat.KEY_BIT_RATE,
                        4_000_000
                    )

                    setInteger(
                        MediaFormat.KEY_FRAME_RATE,
                        30
                    )

                    setInteger(
                        MediaFormat.KEY_I_FRAME_INTERVAL,
                        1
                    )
                }

            codec =
                MediaCodec.createEncoderByType(
                    MediaFormat.MIMETYPE_VIDEO_AVC
                ).apply {

                    configure(
                        format,
                        null,
                        null,
                        MediaCodec.CONFIGURE_FLAG_ENCODE
                    )

                    start()
                }

            virtualDisplay =
                projection!!.createVirtualDisplay(
                    "ScreenCast",
                    width,
                    height,
                    dpi,
                    DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                    codec!!.createInputSurface(),
                    null,
                    null
                )

            running = true

            val bufferInfo =
                MediaCodec.BufferInfo()

            var configSent = false

            while (running) {

                when (
                    val index =
                        codec!!.dequeueOutputBuffer(
                            bufferInfo,
                            10_000
                        )
                ) {

                    MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {

                        val outputFormat =
                            codec!!.outputFormat

                        val csd0 =
                            outputFormat
                                .getByteBuffer("csd-0")
                                ?.toByteArraySafe()
                                ?: ByteArray(0)

                        val csd1 =
                            outputFormat
                                .getByteBuffer("csd-1")
                                ?.toByteArraySafe()
                                ?: ByteArray(0)

                        if (csd0.isEmpty()) {
                            throw IllegalStateException(
                                "Encoder did not provide H.264 SPS (csd-0)"
                            )
                        }

                        sendConfig(
                            width,
                            height,
                            csd0,
                            csd1
                        )

                        configSent = true
                    }

                    MediaCodec.INFO_TRY_AGAIN_LATER -> {
                        // Henüz frame yok.
                    }

                    else -> {

                        if (index >= 0) {

                            val buffer =
                                codec!!.getOutputBuffer(index)

                            if (
                                buffer != null &&
                                bufferInfo.size > 0
                            ) {

                                if (
                                    (bufferInfo.flags and
                                            MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0 &&
                                    configSent
                                ) {

                                    val bytes =
                                        buffer.readBytes(
                                            bufferInfo.offset,
                                            bufferInfo.size
                                        )

                                    sendFrame(
                                        bytes,
                                        bufferInfo.presentationTimeUs,
                                        bufferInfo.flags
                                    )
                                }
                            }

                            codec!!.releaseOutputBuffer(
                                index,
                                false
                            )
                        }
                    }
                }
            }

        } catch (_: Throwable) {

            // Streaming sırasında oluşan hata.
            // Cleanup finally içerisinde yapılacak.

        } finally {

            cleanup()

            stopSelf()
        }
    }

    private fun sendConfig(
        width: Int,
        height: Int,
        csd0: ByteArray,
        csd1: ByteArray
    ) {

        val bos =
            ByteArrayOutputStream()

        val data =
            DataOutputStream(bos)

        data.writeInt(width)
        data.writeInt(height)

        data.writeInt(csd0.size)
        data.write(csd0)

        data.writeInt(csd1.size)
        data.write(csd1)

        data.flush()

        Protocol.writePacket(
            out!!,
            Protocol.TYPE_CONFIG,
            bos.toByteArray()
        )
    }

    private fun sendFrame(
        bytes: ByteArray,
        ptsUs: Long,
        flags: Int
    ) {

        val bos =
            ByteArrayOutputStream(
                bytes.size + 16
            )

        val data =
            DataOutputStream(bos)

        data.writeLong(ptsUs)
        data.writeInt(flags)
        data.write(bytes)

        data.flush()

        Protocol.writePacket(
            out!!,
            Protocol.TYPE_FRAME,
            bos.toByteArray()
        )
    }

    override fun onDestroy() {

        running = false

        cleanup()

        super.onDestroy()
    }

    private fun cleanup() {

        try {
            virtualDisplay?.release()
        } catch (_: Throwable) {
        }

        virtualDisplay = null

        try {
            codec?.stop()
        } catch (_: Throwable) {
        }

        try {
            codec?.release()
        } catch (_: Throwable) {
        }

        codec = null

        try {
            projection?.stop()
        } catch (_: Throwable) {
        }

        projection = null

        try {
            out?.close()
        } catch (_: Throwable) {
        }

        try {
            socket?.close()
        } catch (_: Throwable) {
        }

        out = null
        socket = null
    }

    override fun onBind(
        intent: Intent?
    ): IBinder? {
        return null
    }

    private fun createChannel() {

        if (Build.VERSION.SDK_INT >= 26) {

            getSystemService(
                NotificationManager::class.java
            ).createNotificationChannel(
                NotificationChannel(
                    "cast",
                    "ScreenCast",
                    NotificationManager.IMPORTANCE_LOW
                )
            )
        }
    }

    private fun notification(
        text: String
    ): Notification {

        return Notification.Builder(
            this,
            "cast"
        )
            .setContentTitle("ScreenCast")
            .setContentText(text)
            .setSmallIcon(
                android.R.drawable.ic_menu_view
            )
            .build()
    }
}

private fun ByteBuffer.toByteArraySafe(): ByteArray {

    val duplicate =
        duplicate()

    val bytes =
        ByteArray(
            duplicate.remaining()
        )

    duplicate.get(bytes)

    return bytes
}

private fun ByteBuffer.readBytes(
    offset: Int,
    size: Int
): ByteArray {

    val duplicate =
        duplicate()

    duplicate.position(offset)
    duplicate.limit(offset + size)

    val bytes =
        ByteArray(size)

    duplicate.get(bytes)

    return bytes
}
