package org.openpole.polefaster.core.protocol

/** A block of firmware to write to the FX2's RAM at [address]. */
class HexBlock(val address: Int, val data: ByteArray)

/** Parser for the Intel HEX files SDCC writes. */
object IntelHex {
    /**
     * Parses [text] into data records, checking every checksum, and merges
     * consecutive records into blocks of at most [maxBlock] bytes.
     */
    fun parse(text: String, maxBlock: Int = 1024): List<HexBlock> {
        val records = ArrayList<HexBlock>()
        var upper = 0
        var ended = false
        for ((n, raw) in text.lineSequence().withIndex()) {
            val line = raw.trim()
            if (line.isEmpty()) continue
            require(!ended) { "data after end-of-file record (line ${n + 1})" }
            require(line[0] == ':' && line.length >= 11 && line.length % 2 == 1) { "bad HEX record on line ${n + 1}" }
            val bytes = ByteArray((line.length - 1) / 2) { i -> line.substring(1 + 2 * i, 3 + 2 * i).toInt(16).toByte() }
            val len = bytes[0].toInt() and 0xFF
            require(bytes.size == len + 5) { "record length mismatch on line ${n + 1}" }
            require(bytes.sumOf { it.toInt() and 0xFF } and 0xFF == 0) { "checksum error on line ${n + 1}" }
            val addr = ((bytes[1].toInt() and 0xFF) shl 8) or (bytes[2].toInt() and 0xFF)
            when (val type = bytes[3].toInt() and 0xFF) {
                0x00 -> records.add(HexBlock(upper + addr, bytes.copyOfRange(4, 4 + len)))
                0x01 -> ended = true
                0x02 -> upper = (((bytes[4].toInt() and 0xFF) shl 8) or (bytes[5].toInt() and 0xFF)) shl 4
                0x04 -> upper = (((bytes[4].toInt() and 0xFF) shl 8) or (bytes[5].toInt() and 0xFF)) shl 16
                0x03, 0x05 -> Unit // start address: not used by the FX2 loader
                else -> error("unsupported HEX record type $type on line ${n + 1}")
            }
        }
        require(ended) { "missing end-of-file record" }
        records.sortBy { it.address }
        val merged = ArrayList<HexBlock>()
        var curAddr = -1
        val parts = ArrayList<ByteArray>()
        var curSize = 0
        fun flush() {
            if (curAddr < 0) return
            val out = ByteArray(curSize)
            var o = 0
            for (p in parts) { p.copyInto(out, o); o += p.size }
            merged.add(HexBlock(curAddr, out))
        }
        for (r in records) {
            if (curAddr >= 0 && r.address == curAddr + curSize && curSize + r.data.size <= maxBlock) {
                parts.add(r.data)
                curSize += r.data.size
            } else {
                flush()
                curAddr = r.address
                parts.clear(); parts.add(r.data)
                curSize = r.data.size
            }
        }
        flush()
        for (b in merged) require(b.address + b.data.size <= 0x4000) { "firmware writes outside the FX2LP's 16 KB of RAM" }
        return merged
    }
}
