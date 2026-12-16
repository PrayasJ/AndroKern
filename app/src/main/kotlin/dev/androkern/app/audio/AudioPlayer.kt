package dev.androkern.app.audio

import android.content.Context
import android.os.FileObserver
import android.os.Process
import android.os.SystemClock
import android.system.ErrnoException
import android.system.Os
import android.system.OsConstants
import android.system.StructPollfd
import java.io.File
import java.io.FileDescriptor

/**
 * Reads the guest's PCM pipe and plays it. Two threads: the reader sleeps in poll(2) (forever while no stream is active:
 * no timers, no wakeups) and feeds [AudioEngine]; the writer owns the AudioTrack. The pipe is opened read-write so a
 * missing writer never produces EOF. The path can be replaced under us (the desktop's stale-file cleanup, PipeWire
 * recreating its pipe): an inotify watch on the directory wakes the reader, which then re-creates and re-opens the FIFO.
 */
class AudioPlayer(private val context: Context, private val pipe: File, private val settings: AudioSettings) {
    private val engine = AudioEngine(settings, SystemClock::elapsedRealtime)
    @Volatile private var running = false
    private var reader: Thread? = null
    private var writer: Thread? = null
    private var wakeRead: FileDescriptor? = null
    private var wakeWrite: FileDescriptor? = null

    @Synchronized fun start() {
        if (running) return
        pipe.parentFile?.mkdirs()
        makeFifo()
        val wake = Os.pipe()
        wakeRead = wake[0]; wakeWrite = wake[1]
        running = true
        writer = Thread({ writeLoop() }, "audio-out").apply { isDaemon = true; start() }
        reader = Thread({ readLoop() }, "audio-in").apply { isDaemon = true; start() }
    }

    @Synchronized fun stop() {
        if (!running) return
        running = false
        runCatching { Os.write(wakeWrite, byteArrayOf(1), 0, 1) }
        reader?.join(2000); writer?.join(3000)
        reader = null; writer = null
        wakeRead?.let { runCatching { Os.close(it) } }; wakeWrite?.let { runCatching { Os.close(it) } }
    }

    fun stats(): AudioStats = engine.stats()

    private fun makeFifo() {
        // A stale regular file (or a pipe from an older layout) would break the guest's mkfifo: replace anything not a FIFO.
        val isFifo = try { OsConstants.S_ISFIFO(Os.stat(pipe.path).st_mode) } catch (e: ErrnoException) { false }
        if (!isFifo) { pipe.delete(); Os.mkfifo(pipe.path, 438 /* 0666 */) }
    }

    private fun openPipe(): FileDescriptor? = try {
        makeFifo()
        Os.open(pipe.path, OsConstants.O_RDWR or OsConstants.O_NONBLOCK or OsConstants.O_CLOEXEC, 0)
    } catch (e: ErrnoException) { null }

    private fun readLoop() {
        var fd = openPipe() ?: run { running = false; return }
        val buf = ByteArray(16 * 1024)
        val name = pipe.name
        // The watch only signals "something happened to the name"; the reader re-checks the inode itself.
        val observer = object : FileObserver(pipe.parentFile!!, DELETE or CREATE or MOVED_FROM or MOVED_TO) {
            override fun onEvent(event: Int, path: String?) {
                if (path == name) runCatching { Os.write(wakeWrite, byteArrayOf(2), 0, 1) }
            }
        }
        observer.startWatching()
        try {
            drain(fd, buf) // whatever the pipe held from an earlier run is stale
            val polls = arrayOf(StructPollfd().apply { this.fd = fd; events = OsConstants.POLLIN.toShort() },
                StructPollfd().apply { this.fd = wakeRead; events = OsConstants.POLLIN.toShort() })
            var ino = inode(fd)
            while (running) {
                try { Os.poll(polls, engine.pollTimeoutMs()) } catch (e: ErrnoException) { if (e.errno == OsConstants.EINTR) continue else break }
                if (polls[1].revents.toInt() != 0) {
                    val w = ByteArray(16)
                    val n = try { Os.read(wakeRead, w, 0, w.size) } catch (e: ErrnoException) { 0 }
                    if (!running || (n > 0 && w.take(n).any { it == 1.toByte() })) break
                    if (pathInode() != ino) { // replaced or removed: follow the path
                        val nf = openPipe() ?: break
                        runCatching { Os.close(fd) }
                        fd = nf; polls[0].fd = nf; ino = inode(nf)
                        drain(fd, buf)
                    }
                }
                if (polls[0].revents.toInt() != 0) {
                    var rounds = 0
                    while (rounds++ < 64) {
                        val n = try { Os.read(fd, buf, 0, buf.size) } catch (e: ErrnoException) { -1 }
                        if (n <= 0) break
                        engine.onPipeData(buf, n)
                    }
                }
                engine.onTick()
            }
        } finally {
            observer.stopWatching()
            runCatching { Os.close(fd) }
            engine.stop()
            running = false
        }
    }

    private fun inode(fd: FileDescriptor): Long = try { Os.fstat(fd).st_ino } catch (e: ErrnoException) { -1 }
    private fun pathInode(): Long = try { Os.stat(pipe.path).st_ino } catch (e: ErrnoException) { -2 }

    private fun drain(fd: FileDescriptor, buf: ByteArray) {
        while (true) { val n = try { Os.read(fd, buf, 0, buf.size) } catch (e: ErrnoException) { -1 }; if (n <= 0) break }
    }

    private fun writeLoop() {
        Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO)
        val out = AudioTrackOutput(context, settings, engine::onFocusChange)
        try {
            // Keep stepping until the reader has gone and the engine has run its final Close/AbandonFocus.
            while (running) engine.step(out, 500)
            while (engine.step(out, 0)) { /* final cleanup actions */ }
        } finally {
            out.close(); out.abandonFocus()
        }
    }
}
