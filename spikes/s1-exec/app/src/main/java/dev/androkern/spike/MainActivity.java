// SPDX-License-Identifier: GPL-3.0-or-later
// AndroKern spike S1: can an unrooted app run proot + a Debian rootfs from app storage?
package dev.androkern.spike;

import android.app.Activity;
import android.os.Build;
import android.os.Bundle;
import android.util.Log;
import android.view.WindowManager;
import android.widget.ScrollView;
import android.widget.TextView;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

public class MainActivity extends Activity {
    private static final String TAG = "AndroKernS1";
    private TextView view;
    private File results;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        view = new TextView(this);
        view.setTextSize(11);
        view.setTypeface(android.graphics.Typeface.MONOSPACE);
        ScrollView sv = new ScrollView(this);
        sv.addView(view);
        setContentView(sv);
        results = new File(getFilesDir(), "s1-results.txt");
        results.delete();
        new Thread(this::runAll, "s1-tests").start();
    }

    private void log(String s) {
        Log.i(TAG, s);
        try (OutputStream o = new FileOutputStream(results, true)) {
            o.write((s + "\n").getBytes(StandardCharsets.UTF_8));
        } catch (IOException ignored) { }
        runOnUiThread(() -> view.append(s + "\n"));
    }

    private static String read(String path) {
        try {
            return new String(Files.readAllBytes(new File(path).toPath()), StandardCharsets.UTF_8).trim();
        } catch (Exception e) {
            return "<" + e.getClass().getSimpleName() + ": " + e.getMessage() + ">";
        }
    }

    /** Runs a command, logs its (possibly truncated) combined output and exit code. */
    private int run(String label, long timeoutSec, Map<String, String> extraEnv, List<String> cmd) {
        log("--- " + label + ": " + String.join(" ", cmd));
        try {
            ProcessBuilder pb = new ProcessBuilder(cmd).redirectErrorStream(true);
            if (extraEnv != null) pb.environment().putAll(extraEnv);
            long t0 = System.nanoTime();
            Process p = pb.start();
            StringBuilder out = new StringBuilder();
            Thread reader = new Thread(() -> {
                try (BufferedReader r = new BufferedReader(new InputStreamReader(p.getInputStream()))) {
                    String line;
                    while ((line = r.readLine()) != null) {
                        if (out.length() < 6000) out.append(line).append('\n');
                    }
                } catch (IOException ignored) { }
            });
            reader.start();
            boolean done = p.waitFor(timeoutSec, TimeUnit.SECONDS);
            if (!done) { p.destroyForcibly(); log("TIMEOUT after " + timeoutSec + "s"); }
            reader.join(2000);
            int code = done ? p.exitValue() : -1;
            log(out.toString().trim());
            log("exit=" + code + " in " + (System.nanoTime() - t0) / 1_000_000 + " ms");
            return code;
        } catch (Exception e) {
            log("EXEC FAILED: " + e);
            return -2;
        }
    }

    private void copyAsset(String name, File dest) throws IOException {
        try (InputStream in = getAssets().open(name); OutputStream out = new FileOutputStream(dest)) {
            byte[] buf = new byte[1 << 16];
            int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
        }
    }

    private void runAll() {
        try {
            doAll();
        } catch (Throwable t) {
            log("FATAL: " + Log.getStackTraceString(t));
        }
        log("=== DONE ===");
    }

    private void doAll() throws Exception {
        File nativeDir = new File(getApplicationInfo().nativeLibraryDir);
        File files = getFilesDir();
        log("== ENV");
        log("model=" + Build.MODEL + " android=" + Build.VERSION.RELEASE + " sdk=" + Build.VERSION.SDK_INT
                + " abi=" + Arrays.toString(Build.SUPPORTED_ABIS));
        log("package=" + getPackageName() + " targetSdk=" + getApplicationInfo().targetSdkVersion
                + " uid=" + android.os.Process.myUid());
        log("selinux=" + read("/proc/self/attr/current"));
        log("nativeLibraryDir=" + nativeDir);
        log("filesDir=" + files);
        String[] libs = nativeDir.list();
        log("native libs=" + (libs == null ? "null" : Arrays.toString(libs)));
        File proot = new File(nativeDir, "libproot.so");
        log("libproot.so exists=" + proot.exists() + " canExecute=" + proot.canExecute());

        log("== GPU nodes (for spike S2)");
        for (String p : new String[]{"/dev/kgsl-3d0", "/dev/dri", "/dev/ion", "/dev/dma_heap"}) {
            File f = new File(p);
            log(p + " exists=" + f.exists() + " canRead=" + f.canRead() + " canWrite=" + f.canWrite());
        }
        try (java.io.RandomAccessFile raf = new java.io.RandomAccessFile("/dev/kgsl-3d0", "rw")) {
            log("open(/dev/kgsl-3d0, rw) = OK");
        } catch (Exception e) {
            log("open(/dev/kgsl-3d0, rw) = " + e);
        }
        for (String p : new String[]{"/vendor/lib64/hw/vulkan.adreno.so", "/vendor/lib64/libvulkan_freedreno.so",
                "/vendor/lib64/libEGL_adreno.so"}) {
            log(p + " exists=" + new File(p).exists());
        }

        Map<String, String> env = new java.util.HashMap<>();
        File tmp = new File(files, "tmp");
        tmp.mkdirs();
        env.put("PROOT_LOADER", new File(nativeDir, "libproot-loader.so").getPath());
        env.put("PROOT_LOADER_32", new File(nativeDir, "libproot-loader32.so").getPath());
        env.put("PROOT_TMP_DIR", tmp.getPath());

        log("== T1 exec proot from nativeLibraryDir");
        int t1 = run("proot --version", 20, env, Arrays.asList(proot.getPath(), "--version"));

        log("== T2 exec a copy from filesDir (is data-dir exec blocked?)");
        File bin = new File(files, "bin");
        bin.mkdirs();
        File copy = new File(bin, "proot-copy");
        Files.copy(proot.toPath(), copy.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        copy.setExecutable(true);
        run("copy --version", 20, env, Arrays.asList(copy.getPath(), "--version"));

        if (t1 != 0) { log("proot does not run from nativeLibraryDir; stopping."); return; }

        File root = new File(files, "rootfs");
        File marker = new File(files, "rootfs.done");
        File tar = new File(files, "rootfs.tar.gz");
        if (!marker.exists()) {
            log("== T3 extract Debian rootfs with proot --link2symlink -0 + system tar");
            deleteRecursive(root);
            root.mkdirs();
            long t0 = System.nanoTime();
            copyAsset("rootfs.bin", tar);
            log("asset copied (" + tar.length() / 1024 + " KiB) in " + (System.nanoTime() - t0) / 1_000_000 + " ms");
            int c = run("extract", 600, env, Arrays.asList(proot.getPath(), "--link2symlink", "-0",
                    "/system/bin/tar", "-xzf", tar.getPath(), "-C", root.getPath()));
            tar.delete();
            if (c != 0) log("extract returned " + c + " (some tar warnings may be harmless; checking rootfs)");
            if (new File(root, "usr/bin/bash").exists() || new File(root, "bin/bash").exists()) {
                marker.createNewFile();
            } else {
                log("rootfs has no bash; stopping.");
                return;
            }
        } else {
            log("== T3 rootfs already extracted, skipping");
        }

        // Make the rootfs usable: DNS, and run apt as root (the _apt sandbox user needs setuid).
        write(new File(root, "etc/resolv.conf"), "nameserver 1.1.1.1\nnameserver 8.8.8.8\n");
        write(new File(root, "etc/apt/apt.conf.d/01-androkern-nosandbox"), "APT::Sandbox::User \"root\";\n");

        List<String> base = new ArrayList<>(Arrays.asList(proot.getPath(), "--link2symlink", "-0",
                "-r", root.getPath(), "-b", "/dev", "-b", "/proc", "-b", "/sys", "-w", "/root"));
        List<String> envcmd = Arrays.asList("/usr/bin/env", "-i", "HOME=/root",
                "PATH=/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin", "TERM=xterm-256color",
                "LANG=C.UTF-8");

        log("== T4 run bash in the rootfs");
        List<String> c4 = new ArrayList<>(base);
        c4.addAll(envcmd);
        c4.addAll(Arrays.asList("/bin/bash", "-c",
                "uname -a; id; cat /etc/debian_version; ls /; dpkg --print-architecture; echo T4-OK"));
        int t4 = run("bash", 60, env, c4);

        log("== T5 dpkg + network: apt-get update, install htop");
        List<String> c5 = new ArrayList<>(base);
        c5.addAll(envcmd);
        c5.addAll(Arrays.asList("/bin/bash", "-c",
                "apt-get update 2>&1 | tail -5 && apt-get install -y htop 2>&1 | tail -8 && htop --version && echo T5-OK"));
        int t5 = run("apt", 600, env, c5);

        log("== T6 process/threads sanity (fork, pipes, background jobs)");
        List<String> c6 = new ArrayList<>(base);
        c6.addAll(envcmd);
        c6.addAll(Arrays.asList("/bin/bash", "-c",
                "for i in 1 2 3 4 5 6 7 8; do (sleep 1; echo job$i) & done; wait; "
                        + "cat /proc/self/status | head -3; echo T6-OK"));
        int t6 = run("fork", 60, env, c6);

        log("== SUMMARY t1=" + t1 + " t4=" + t4 + " t5=" + t5 + " t6=" + t6);
    }

    private static void write(File f, String s) throws IOException {
        f.getParentFile().mkdirs();
        Files.write(f.toPath(), s.getBytes(StandardCharsets.UTF_8));
    }

    private static void deleteRecursive(File f) {
        File[] kids = f.listFiles();
        if (kids != null && !Files.isSymbolicLink(f.toPath())) for (File k : kids) deleteRecursive(k);
        f.delete();
    }
}
