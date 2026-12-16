package dev.androkern.installer.migrate

import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.StandardCopyOption

/** Directory-tree helpers that never follow symlinks. */
object TreeOps {
    private val NOFOLLOW = arrayOf(LinkOption.NOFOLLOW_LINKS)

    fun copyTree(src: File, dst: File) {
        val sp = src.toPath()
        if (Files.isSymbolicLink(sp)) { Files.createSymbolicLink(dst.toPath(), Files.readSymbolicLink(sp)); return }
        if (Files.isDirectory(sp, *NOFOLLOW)) {
            if (!dst.exists() && !dst.mkdirs()) throw java.io.IOException("cannot create $dst")
            src.listFiles()?.forEach { copyTree(it, File(dst, it.name)) }
            dst.setLastModified(src.lastModified())
        } else if (Files.isRegularFile(sp, *NOFOLLOW)) {
            Files.copy(sp, dst.toPath(), StandardCopyOption.COPY_ATTRIBUTES)
        }
    }

    fun deleteTree(f: File) {
        val p = f.toPath()
        if (!Files.exists(p, *NOFOLLOW)) return
        if (Files.isDirectory(p, *NOFOLLOW)) f.listFiles()?.forEach { deleteTree(it) }
        f.delete()
    }

    /** Puts everything of [from] into [onto]: a directory in both is merged, anything else in [onto] is replaced. */
    fun overlay(from: File, onto: File) {
        from.listFiles()?.forEach { child ->
            val target = File(onto, child.name)
            val cp = child.toPath(); val tp = target.toPath()
            if (Files.isDirectory(cp, *NOFOLLOW) && Files.isDirectory(tp, *NOFOLLOW)) overlay(child, target)
            else { deleteTree(target); Files.move(cp, tp) }
        }
    }
}
