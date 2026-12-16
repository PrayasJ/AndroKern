package dev.androkern.installer.migrate

import java.io.ByteArrayInputStream
import java.io.DataInputStream
import java.io.File
import java.io.FileInputStream
import java.io.IOException
import java.io.InputStream
import java.nio.file.Files
import java.nio.file.LinkOption

class ArchiveException(message: String) : IOException(message)

/**
 * The stream format ("AKM1"): magic, then per entry `type u8, path (u32 len + UTF-8), mode u32, mtime i64`, then for a file
 * `size i64` and that many bytes, for a symlink `target (u32 len + UTF-8)`; type 0 ends the stream. No uid/gid, no hard links,
 * no device nodes: ownership is whatever the extracting app is, and hard links arrive as copies. The length is known from the
 * plan alone, so a resume can seek by offset.
 */
object ArchiveFormat {
    val MAGIC = byteArrayOf('A'.code.toByte(), 'K'.code.toByte(), 'M'.code.toByte(), '1'.code.toByte())

    fun headerSize(e: PlanEntry): Long {
        val path = e.path.toByteArray().size
        var n = 1L + 4 + path + 4 + 8
        n += when (e.kind) { Kind.FILE -> 8L; Kind.SYMLINK -> 4L + e.link!!.toByteArray().size; Kind.DIR -> 0L }
        return n
    }
    fun entrySize(e: PlanEntry): Long = headerSize(e) + if (e.kind == Kind.FILE) e.size else 0L
    fun streamSize(entries: List<PlanEntry>): Long = MAGIC.size + entries.sumOf { entrySize(it) } + 1

    fun header(e: PlanEntry): ByteArray {
        val bo = java.io.ByteArrayOutputStream(); val o = java.io.DataOutputStream(bo)
        val path = e.path.toByteArray()
        o.writeByte(e.kind.code); o.writeInt(path.size); o.write(path); o.writeInt(e.mode); o.writeLong(e.mtime)
        when (e.kind) { Kind.FILE -> o.writeLong(e.size); Kind.SYMLINK -> { val l = e.link!!.toByteArray(); o.writeInt(l.size); o.write(l) }; Kind.DIR -> {} }
        o.flush(); return bo.toByteArray()
    }
}

/**
 * The deterministic byte stream for a [Plan], read-only on the sources. A file that changed size since planning is cut or
 * zero-padded to its planned size so the stream stays well-formed (the UI asks the user to close terminals first).
 */
class ArchiveInputStream(private val entries: List<PlanEntry>) : InputStream() {
    private val segments: Iterator<() -> InputStream> = iterator {
        yield { ByteArrayInputStream(ArchiveFormat.MAGIC) }
        for (e in entries) {
            yield { ByteArrayInputStream(ArchiveFormat.header(e)) }
            if (e.kind == Kind.FILE) yield { FixedSizeInputStream(open(e), e.size) }
        }
        yield { ByteArrayInputStream(byteArrayOf(0)) }
    }.iterator()
    private var cur: InputStream? = null
    var position = 0L; private set

    override fun read(): Int { val b = ByteArray(1); return if (read(b, 0, 1) < 0) -1 else b[0].toInt() and 0xff }

    override fun read(b: ByteArray, off: Int, len: Int): Int {
        if (len == 0) return 0
        while (true) {
            val c = cur ?: if (segments.hasNext()) segments.next().invoke().also { cur = it } else return -1
            val n = c.read(b, off, len)
            if (n > 0) { position += n; return n }
            c.close(); cur = null
        }
    }

    private fun open(e: PlanEntry): InputStream = e.bytes?.let { ByteArrayInputStream(it) } ?: try { FileInputStream(e.file!!) } catch (_: IOException) { ByteArrayInputStream(ByteArray(0)) }
    override fun close() { cur?.close(); cur = null }
}

/** Exactly [size] bytes: cut if the source is longer, zero-padded if shorter. */
private class FixedSizeInputStream(private val src: InputStream, private var left: Long) : InputStream() {
    private var eof = false
    override fun read(): Int { val b = ByteArray(1); return if (read(b, 0, 1) < 0) -1 else b[0].toInt() and 0xff }
    override fun read(b: ByteArray, off: Int, len: Int): Int {
        if (left == 0L) return -1
        val want = minOf(len.toLong(), left).toInt()
        var n = if (eof) -1 else src.read(b, off, want)
        if (n < 0) { eof = true; java.util.Arrays.fill(b, off, off + want, 0); n = want }
        left -= n; return n
    }
    override fun close() = src.close()
}

/**
 * Extracts a stream into [dest], which must be an empty staging directory. Never trusts the stream: every path is checked
 * (relative, no `..`, allowed root only), no entry may be written through a symlink or over a different kind of entry, and
 * a truncated stream is an error. Files get the app's own ownership (nothing from the sender), the owner always keeps rw(x)
 * so the staging tree can be removed again, and only the execute bit is carried over.
 */
class ArchiveExtractor(private val dest: File, private val allowedRoots: Set<String> = setOf("home", "rootfs", "settings", "meta"), private val onProgress: (Long) -> Unit = {}) {
    var files = 0; private set
    var bytes = 0L; private set

    fun extract(input: InputStream) {
        val din = DataInputStream(input.buffered(64 * 1024))
        val magic = ByteArray(4); din.readFully(magic)
        if (!magic.contentEquals(ArchiveFormat.MAGIC)) throw ArchiveException("not a transfer stream")
        val dirTimes = ArrayList<Pair<File, Long>>()
        while (true) {
            val type = din.readUnsignedByte()
            if (type == 0) break
            val path = readString(din, 4096)
            val mode = din.readInt(); val mtime = din.readLong()
            if (!SafeRel.ok(path)) throw ArchiveException("unsafe path in the stream: $path")
            if (path.substringBefore('/') !in allowedRoots) throw ArchiveException("unexpected top-level entry: $path")
            val target = File(dest, path)
            checkParentsAreRealDirs(path)
            when (type) {
                Kind.DIR.code -> {
                    if (Files.exists(target.toPath(), LinkOption.NOFOLLOW_LINKS)) { if (!Files.isDirectory(target.toPath(), LinkOption.NOFOLLOW_LINKS)) throw ArchiveException("a directory collides with another entry: $path") }
                    else if (!target.mkdir()) throw ArchiveException("cannot create $path")
                    dirTimes += target to mtime
                }
                Kind.FILE.code -> {
                    val size = din.readLong()
                    if (size < 0) throw ArchiveException("bad size for $path")
                    if (Files.exists(target.toPath(), LinkOption.NOFOLLOW_LINKS)) throw ArchiveException("duplicate entry: $path")
                    var left = size
                    java.io.FileOutputStream(target).use { out ->
                        val buf = ByteArray(64 * 1024)
                        while (left > 0) {
                            val n = din.read(buf, 0, minOf(buf.size.toLong(), left).toInt())
                            if (n < 0) throw ArchiveException("the stream ended inside $path")
                            out.write(buf, 0, n); left -= n; bytes += n; onProgress(bytes)
                        }
                    }
                    target.setReadable(true, true); target.setWritable(true, true)
                    if (mode and 0b001_000_000 != 0) target.setExecutable(true, false)
                    target.setLastModified(mtime)
                    files++
                }
                Kind.SYMLINK.code -> {
                    val link = readString(din, 4096)
                    if (Files.exists(target.toPath(), LinkOption.NOFOLLOW_LINKS)) throw ArchiveException("duplicate entry: $path")
                    // The target is only text here and is never followed during extraction (it is resolved inside the guest later).
                    Files.createSymbolicLink(target.toPath(), java.nio.file.Paths.get(link))
                }
                else -> throw ArchiveException("unknown entry type $type")
            }
        }
        for ((d, t) in dirTimes.asReversed()) d.setLastModified(t)
    }

    private fun readString(din: DataInputStream, max: Int): String {
        val n = din.readInt(); if (n < 0 || n > max) throw ArchiveException("bad length in the stream")
        val b = ByteArray(n); din.readFully(b); return String(b, Charsets.UTF_8)
    }

    private fun checkParentsAreRealDirs(path: String) {
        var cur = dest
        val parts = path.split('/')
        for (i in 0 until parts.size - 1) {
            cur = File(cur, parts[i])
            val p = cur.toPath()
            if (Files.isSymbolicLink(p)) throw ArchiveException("an entry would be written through a symlink: $path")
            if (!Files.isDirectory(p, LinkOption.NOFOLLOW_LINKS)) throw ArchiveException("parent directory missing for $path")
        }
    }
}
