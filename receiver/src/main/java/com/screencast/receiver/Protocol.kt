package com.screencast.receiver

import java.io.DataInputStream

object Protocol {
    const val DISCOVERY_PORT = 37020
    const val STREAM_PORT = 37021
    const val DISCOVERY = "SCREENCAST_DISCOVER_V2"
    const val RESPONSE_PREFIX = "SCREENCAST_RECEIVER_V2|"

    const val TYPE_CONFIG: Byte = 0
    const val TYPE_FRAME: Byte = 1

    fun readPacket(input: DataInputStream): Pair<Byte, ByteArray> {
        val size = input.readInt()
        require(size in 1..8_000_000) { "Invalid packet size: $size" }
        val type = input.readByte()
        val data = ByteArray(size - 1)
        input.readFully(data)
        return type to data
    }
}
