// SPDX-License-Identifier: GPL-3.0-or-later
// AndroKern spike S3: hosts the Rust Smithay compositor on a SurfaceView and runs
// Wayland clients inside the proot guest (same rootfs and Mesa as spike S2).
package dev.androkern.spike;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.util.Log;
import android.view.SurfaceHolder;
import android.view.SurfaceView;
import android.view.WindowManager;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.TimeUnit;

public class CompositorActivity extends Activity implements SurfaceHolder.Callback {
    private static final String TAG = "AndroKernS3";
    private static final String MESA = "/opt/androkern-gpu";
    private File files;
    private File results;
    private SurfaceHolder holder;
    private float hz = 0;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        files = getFilesDir();
        results = new File(files, "s3-results.txt");
        SurfaceView sv = new SurfaceView(this);
        sv.getHolder().addCallback(this);
        setContentView(sv);
        handle(getIntent());
    }

    @Override
    protected void onNewIntent(Intent in) {
        super.onNewIntent(in);
        handle(in);
    }

    private File socketDir() {
        return new File(files, "rootfs/tmp/xdg");
    }

    @Override
    public void surfaceCreated(SurfaceHolder h) {
        holder = h;
        applyRate();
        File d = socketDir();
        d.mkdirs();
        d.setReadable(true, false);
        d.setExecutable(true, false);
        Log.i(TAG, "surfaceCreated valid=" + h.getSurface().isValid() + " dir=" + d);
        Native.start(h.getSurface(), d.getPath());
        Log.i(TAG, "Native.start returned");
    }

    @Override public void surfaceChanged(SurfaceHolder h, int f, int w, int hh) { }

    @Override
    public void surfaceDestroyed(SurfaceHolder h) {
        Log.i(TAG, "surfaceDestroyed");
        Native.stop();
    }

    private void log(String s) {
        Log.i(TAG, s);
        try (OutputStream o = new FileOutputStream(results, true)) {
            o.write((s + "\n").getBytes(StandardCharsets.UTF_8));
        } catch (IOException ignored) { }
    }

    private void applyRate() {
        if (holder != null && holder.getSurface().isValid() && hz > 0) {
            holder.getSurface().setFrameRate(hz, android.view.Surface.FRAME_RATE_COMPATIBILITY_DEFAULT);
            Log.i(TAG, "setFrameRate " + hz);
        }
        if (hz > 0) {
            runOnUiThread(() -> {
                android.view.Display d = getDisplay();
                if (d == null) return;
                int best = 0;
                float diff = 1e9f;
                for (android.view.Display.Mode m : d.getSupportedModes()) {
                    if (Math.abs(m.getRefreshRate() - hz) < diff) { diff = Math.abs(m.getRefreshRate() - hz); best = m.getModeId(); }
                }
                WindowManager.LayoutParams lp = getWindow().getAttributes();
                lp.preferredDisplayModeId = best;
                getWindow().setAttributes(lp);
                Log.i(TAG, "preferredDisplayModeId " + best + " for " + hz + " Hz");
            });
        }
    }

    private void handle(Intent in) {
        if (in != null && in.hasExtra("w")) Native.setToplevelSize(in.getIntExtra("w", 0), in.getIntExtra("h", 0));
        if (in != null && in.hasExtra("hz")) { hz = in.getFloatExtra("hz", 0); applyRate(); }
        final String cmd = in == null ? null : in.getStringExtra("cmd");
        if (cmd == null) return;
        final long timeout = in.getLongExtra("timeout", 60);
        if (in.getBooleanExtra("clear", false)) results.delete();
        new Thread(() -> guest(cmd, timeout), "guest-cmd").start();
    }

    private void guest(String script, long timeoutSec) {
        try {
            File nativeDir = new File(getApplicationInfo().nativeLibraryDir);
            File tmp = new File(files, "tmp");
            tmp.mkdirs();
            File root = new File(files, "rootfs");
            List<String> c = new ArrayList<>(Arrays.asList(new File(nativeDir, "libproot.so").getPath(),
                    "--link2symlink", "-0", "-r", root.getPath(), "-b", "/dev", "-b", "/proc", "-b", "/sys",
                    "-w", "/root", "/usr/bin/env", "-i", "HOME=/root",
                    "PATH=/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin",
                    "TERM=xterm-256color", "LANG=C.UTF-8",
                    "XDG_RUNTIME_DIR=/tmp/xdg", "WAYLAND_DISPLAY=wayland-0",
                    "VK_DRIVER_FILES=" + MESA + "/share/vulkan/icd.d/freedreno_icd.aarch64.json",
                    "__EGL_VENDOR_LIBRARY_FILENAMES=" + MESA + "/share/glvnd/egl_vendor.d/50_androkern.json",
                    "MESA_LOADER_DRIVER_OVERRIDE=zink", "LIBGL_KOPPER_DRI2=1", "MESA_VK_WSI_DEBUG=sw",
                    "/bin/bash", "-c", script));
            ProcessBuilder pb = new ProcessBuilder(c).redirectErrorStream(true);
            pb.environment().put("PROOT_LOADER", new File(nativeDir, "libproot-loader.so").getPath());
            pb.environment().put("PROOT_LOADER_32", new File(nativeDir, "libproot-loader32.so").getPath());
            pb.environment().put("PROOT_TMP_DIR", tmp.getPath());
            log("--- cmd: " + script);
            Process p = pb.start();
            StringBuilder out = new StringBuilder();
            Thread r = new Thread(() -> {
                try (BufferedReader br = new BufferedReader(new InputStreamReader(p.getInputStream()))) {
                    String line;
                    while ((line = br.readLine()) != null) {
                        if (out.length() < 8000) out.append(line).append('\n');
                    }
                } catch (IOException ignored) { }
            });
            r.start();
            boolean done = p.waitFor(timeoutSec, TimeUnit.SECONDS);
            if (!done) { p.destroyForcibly(); log("TIMEOUT"); }
            r.join(2000);
            log(out.toString().trim());
            log("exit=" + (done ? p.exitValue() : -1) + "\n=== DONE ===");
        } catch (Exception e) {
            log("EXEC FAILED: " + e + "\n=== DONE ===");
        }
    }
}
