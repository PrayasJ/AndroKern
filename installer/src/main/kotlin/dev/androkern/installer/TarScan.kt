package dev.androkern.installer

import java.io.InputStream
import java.util.zip.GZIPInputStream

/**
 * Reads a gzip'd tar WITHOUT extracting it and refuses what must never be extracted from an untrusted backup:
 * absolute or `..` paths, entries written through a symlink the same archive created (the classic symlink escape),
 * hard links pointing outside the tree, device/fifo entries, and archives that are too large or have too many entries
 * once unpacked (a gzip bomb). Pure and unit tested; HomeBackup runs it before the real extraction.
 * Understands ustar, GNU long names (L/K) and pax (x/g) headers; the gzip CRC is verified because the whole stream is read.
 */
object TarScan {
    class Rejected(message: String) : Exception(message)

    data class Summary(val entries: Long, val unpackedBytes: Long)

    private const val BLOCK = 512

    fun scan(gz: InputStream, maxUnpackedBytes: Long, maxEntries: Long = 2_000_000L): Summary {
        val ins = try { GZIPInputStream(gz, 64 * 1024) } catch (e: java.io.IOException) { throw Rejected("not a gzip file") }
        val symlinks = HashSet<String>()
        var entries = 0L
        var total = 0L
        var longName: String? = null
        var longLink: String? = null
        var paxPath: String? = null
        var paxLink: String? = null
        var paxSize: Long? = null
        val hdr = ByteArray(BLOCK)
        try {
            while (true) {
                if (!readFully(ins, hdr)) throw Rejected("truncated archive")
                if (hdr.all { it == 0.toByte() }) break
                val type = hdr[156].toInt().toChar()
                val size = paxSize ?: parseOctal(hdr, 124, 12)
                val padded = (size + BLOCK - 1) / BLOCK * BLOCK
                when (type) {
                    'L', 'K', 'x' -> {
                        if (size > 1_000_000) throw Rejected("oversized header")
                        val data = ByteArray(padded.toInt())
                        if (!readFully(ins, data)) throw Rejected("truncated archive")
                        val text = String(data, 0, size.toInt(), Charsets.UTF_8)
                        when (type) {
                            'L' -> longName = text.trimEnd('\u0000')
                            'K' -> longLink = text.trimEnd('\u0000')
                            else -> parsePax(text).let { p -> p["path"]?.let { paxPath = it }; p["linkpath"]?.let { paxLink = it }; p["size"]?.toLongOrNull()?.let { paxSize = it } }
                        }
                        continue
                    }
                    'g' -> { skip(ins, padded); continue }
                }
                val name = paxPath ?: longName ?: ustarName(hdr)
                val link = paxLink ?: longLink ?: cString(hdr, 157, 100)
                paxPath = null; longName = null; paxLink = null; longLink = null; paxSize = null
                entries++
                if (entries > maxEntries) throw Rejected("too many entries")
                checkEntry(name, type, link, symlinks)
                val dataBytes = if (type == '0' || type == '\u0000' || type == '7') size else 0L
                total += dataBytes
                if (total > maxUnpackedBytes) throw Rejected("the backup would unpack to more than the free space allows")
                skip(ins, if (dataBytes > 0) padded else (size + BLOCK - 1) / BLOCK * BLOCK)
            }
            // drain the rest of the gzip stream so its CRC is verified
            val buf = ByteArray(64 * 1024); while (ins.read(buf) >= 0) { /* discard */ }
        } catch (e: java.io.IOException) {
            throw Rejected("corrupt or truncated archive")
        }
        return Summary(entries, total)
    }

    internal fun checkEntry(rawName: String, type: Char, link: String, symlinks: MutableSet<String>) {
        if (rawName.contains('\u0000')) throw Rejected("unsafe path: NUL in name")
        if (rawName.startsWith("/")) throw Rejected("unsafe path: $rawName")
        val parts = normalize(rawName)
        if (parts == null) throw Rejected("unsafe path: $rawName")
        when (type) {
            '3', '4', '6' -> throw Rejected("device or fifo entries are not allowed: $rawName")
        }
        // Writing below a path that the archive made a symlink would land outside the staging directory.
        for (i in 1 until parts.size) {
            if (parts.subList(0, i).joinToString("/") in symlinks) throw Rejected("unsafe path through a symlink: $rawName")
        }
        val self = parts.joinToString("/")
        when (type) {
            '2' -> symlinks += self
            '1' -> {
                // A hard link must point at something inside the tree.
                if (link.startsWith("/") || normalize(link) == null) throw Rejected("unsafe hard link: $rawName -> $link")
                if (normalize(link)!!.let { t -> (1 until t.size).any { t.subList(0, it).joinToString("/") in symlinks } }) throw Rejected("unsafe hard link: $rawName -> $link")
            }
            else -> symlinks.remove(self)
        }
    }

    /** Path segments without "." and empty ones; null when ".." appears. */
    private fun normalize(p: String): List<String>? {
        val parts = p.split('/').filter { it.isNotEmpty() && it != "." }
        return if (parts.any { it == ".." }) null else parts
    }

    private fun ustarName(h: ByteArray): String {
        val magic = String(h, 257, 5, Charsets.ISO_8859_1)
        val name = cString(h, 0, 100)
        val prefix = if (magic == "ustar") cString(h, 345, 155) else ""
        return if (prefix.isEmpty()) name else "$prefix/$name"
    }

    private fun cString(h: ByteArray, off: Int, len: Int): String {
        var n = 0; while (n < len && h[off + n] != 0.toByte()) n++
        return String(h, off, n, Charsets.UTF_8)
    }

    private fun parseOctal(h: ByteArray, off: Int, len: Int): Long {
        if (h[off].toInt() and 0x80 != 0) { // GNU base-256
            var v = (h[off].toLong() and 0x7f)
            for (i in 1 until len) v = (v shl 8) or (h[off + i].toLong() and 0xff)
            if (v < 0) throw Rejected("bad size field")
            return v
        }
        var v = 0L; var seen = false
        for (i in 0 until len) {
            val c = h[off + i].toInt()
            if (c == 0 || c == ' '.code) { if (seen) break else continue }
            if (c < '0'.code || c > '7'.code) throw Rejected("bad number in header")
            v = v * 8 + (c - '0'.code); seen = true
            if (v > (1L shl 50)) throw Rejected("bad size field")
        }
        return v
    }

    /** pax records: "<len> key=value\n". */
    private fun parsePax(text: String): Map<String, String> {
        val out = HashMap<String, String>()
        for (line in text.split('\n')) {
            val sp = line.indexOf(' '); val eq = line.indexOf('=')
            if (sp > 0 && eq > sp) out[line.substring(sp + 1, eq)] = line.substring(eq + 1)
        }
        return out
    }

    private fun readFully(i: InputStream, b: ByteArray): Boolean {
        var o = 0
        while (o < b.size) { val n = i.read(b, o, b.size - o); if (n < 0) return false; o += n }
        return true
    }

    private fun skip(i: InputStream, n: Long) {
        var left = n
        val buf = ByteArray(64 * 1024)
        while (left > 0) { val r = i.read(buf, 0, minOf(left, buf.size.toLong()).toInt()); if (r < 0) throw Rejected("truncated archive"); left -= r }
    }
}
