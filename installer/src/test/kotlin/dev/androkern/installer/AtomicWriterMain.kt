package dev.androkern.installer

import java.io.File

/** Child process for the kill -9 test: rewrites a file forever, each version self-consistent ("N" repeated payload + checksum line). */
fun main(args: Array<String>) {
    val f = File(args[0])
    var n = 0
    while (true) {
        n++
        val payload = "v$n-".repeat(20000)
        AtomicFile.writeText(f, "$payload\n${payload.hashCode()}\n")
    }
}
