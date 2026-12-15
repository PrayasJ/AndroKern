package dev.androkern.app

import android.app.Service
import android.content.Intent
import android.os.IBinder
import dev.androkern.installer.AtomicFile
import java.io.File

/** Test helper: rewrites a self-checking file forever in a separate process so the test can kill it mid-write. */
class WriterService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val target = File(intent!!.getStringExtra("target")!!)
        File(target.parentFile, "writer.pid").writeText(android.os.Process.myPid().toString())
        Thread {
            var n = 0
            while (true) {
                n++
                val payload = "v$n-".repeat(20000)
                AtomicFile.writeText(target, "$payload\n${payload.hashCode()}\n")
            }
        }.start()
        return START_NOT_STICKY
    }
}
