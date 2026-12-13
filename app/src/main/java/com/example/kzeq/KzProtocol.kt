package com.example.kzeq

import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Protocol reconstructed from USB captures of the vendor app talking to an EF04-B (31B2:0311). */
data class Band(val freq: Int, val gainDb: Float, val q: Float)
data class Preset(val name: String, val bands: List<Band>)

object KzProtocol {
    const val VID = 0x31B2
    const val PID = 0x0311
    const val HID_INTERFACE = 2
    const val EP_OUT = 0x03
    const val EP_IN = 0x83

    // Fixed block, identical across presets in captures; meaning unknown, replayed verbatim.
    private val FIXED = listOf(
        0x1A to "88ff2c01", 0x1B to "dc050000",
        0x1C to "3200dc05", 0x1D to "dc050000",
        0x1E to "3c002823", 0x1F to "d0070000",
        0x20 to "32005802", 0x21 to "d0070000",
        0x22 to "5a007017", 0x23 to "e8030000",
    )

    private fun hex(s: String) = ByteArray(s.length / 2) { s.substring(it * 2, it * 2 + 2).toInt(16).toByte() }

    fun pkt(seq: Int, cmd: Int, data: ByteArray = ByteArray(4)): ByteArray =
        byteArrayOf(0x4B, seq.toByte(), 0, 0, 0, cmd.toByte(), 0) + data

    private fun le16(a: Int, b: Int): ByteArray =
        ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN)
            .putShort(a.toShort()).putShort(b.toShort()).array()

    /** Packets for one band, in the order seen in captures. */
    private fun bandPackets(i: Int, b: Band): List<ByteArray> = listOf(
        pkt(0x26 + 2 * i, 0x57, le16(Math.round(b.gainDb * 10), b.freq)),
        pkt(0x27 + 2 * i, 0x57, le16(Math.round(b.q * 1000), 0)),
    )

    private fun fixedPackets(i: Int): List<ByteArray> = listOf(
        pkt(FIXED[2 * i].first, 0x57, hex(FIXED[2 * i].second)),
        pkt(FIXED[2 * i + 1].first, 0x57, hex(FIXED[2 * i + 1].second)),
    )

    private fun commit(): List<ByteArray> = listOf(
        pkt(0x18, 0x52), pkt(0x18, 0x57, byteArrayOf(3, 0, 0, 0)),
        pkt(0x24, 0x52), pkt(0x24, 0x57, byteArrayOf(3, 0, 0, 0)),
    )

    /** If [twice], mimic the vendor app, which sends each group two times. */
    fun presetPackets(bands: List<Band>, twice: Boolean): List<ByteArray> {
        val n = if (twice) 2 else 1
        val out = ArrayList<ByteArray>()
        for ((i, b) in bands.withIndex()) {
            repeat(n) { out += fixedPackets(i) }
            repeat(n) { out += bandPackets(i, b) }
        }
        repeat(n) { out += commit() }
        return out
    }
}

object Presets {
    private fun p(name: String, vararg b: Pair<Int, Double>) =
        Preset(name, b.map { Band(it.first, it.second.toFloat(), 2.0f) })

    val all = listOf(
        p("Default", 99 to 0.0, 3000 to 0.0, 12000 to 0.0, 6300 to 0.0, 460 to 0.0),
        p("CSGO Mode", 23 to 0.0, 103 to -2.0, 1400 to 2.2, 193 to 0.8, 4400 to -4.0),
        p("ScreaM - CS", 23 to 0.0, 105 to -5.0, 782 to 2.5, 157 to 0.1, 4400 to -2.9),
        p("Valorant", 105 to 2.0, 466 to 2.0, 1200 to 0.0, 8300 to -2.0, 12200 to -2.0),
        p("CrossFire", 48 to 0.0, 1500 to 0.4, 12200 to -2.0, 4800 to -5.0, 340 to 3.9),
        p("Delta", 99 to 1.0, 3000 to -2.5, 12000 to -4.7, 6300 to -4.7, 460 to 1.1),
        p("Game for Peace", 228 to 2.0, 842 to 2.0, 3100 to 2.0, 6000 to -1.3, 11600 to -1.3),
        p("PUBG", 34 to 0.0, 400 to 2.7, 1000 to 3.7, 4500 to -2.7, 22400 to -0.2),
        p("APEX", 99 to 0.0, 3000 to 0.7, 12300 to -2.8, 6300 to 0.0, 386 to -2.0),
    )
}
