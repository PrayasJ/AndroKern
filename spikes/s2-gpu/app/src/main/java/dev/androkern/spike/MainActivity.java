// SPDX-License-Identifier: GPL-3.0-or-later
// AndroKern spike S2: does Mesa Turnip (KGSL) + Zink work inside the proot guest on Adreno?
//
// Mesa is not bundled in the APK. Push it with adb so Mesa builds can be iterated without
// rebuilding the app:
//   adb push mesa-turnip.tar.gz /data/local/tmp/ ; then
//   adb shell "cat /data/local/tmp/mesa-turnip.tar.gz | run-as dev.androkern.spike.s2 sh -c 'cat > files/mesa-turnip.tar.gz'"
// Extra commands in the guest (GPU env preset):
//   adb shell am start -n dev.androkern.spike.s2/dev.androkern.spike.MainActivity --es cmd "vulkaninfo --summary"
package dev.androkern.spike;

import android.app.Activity;
import android.content.Intent;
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
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

public class MainActivity extends Activity {
    private static final String TAG = "AndroKernS2";
    private static final String MESA = "/opt/androkern-gpu";
    private TextView view;
    private File results;
    private File files;
    private File root;
    private File proot;
    private final Map<String, String> penv = new HashMap<>();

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
        files = getFilesDir();
        results = new File(files, "s2-results.txt");
        results.delete();
        final Intent in = getIntent();
        new Thread(() -> runAll(in), "s2-tests").start();
    }

    private void log(String s) {
        Log.i(TAG, s);
        try (OutputStream o = new FileOutputStream(results, true)) {
            o.write((s + "\n").getBytes(StandardCharsets.UTF_8));
        } catch (IOException ignored) { }
        runOnUiThread(() -> view.append(s + "\n"));
    }

    private int run(String label, long timeoutSec, List<String> cmd, int maxChars) {
        log("--- " + label);
        try {
            ProcessBuilder pb = new ProcessBuilder(cmd).redirectErrorStream(true);
            pb.environment().putAll(penv);
            long t0 = System.nanoTime();
            Process p = pb.start();
            StringBuilder out = new StringBuilder();
            Thread reader = new Thread(() -> {
                try (BufferedReader r = new BufferedReader(new InputStreamReader(p.getInputStream()))) {
                    String line;
                    while ((line = r.readLine()) != null) {
                        if (out.length() < maxChars) out.append(line).append('\n');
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

    /** Runs a bash script inside the guest. gpu=true presets the Turnip/Zink environment. */
    private int guest(String label, long timeoutSec, boolean gpu, String script) {
        List<String> c = new ArrayList<>(Arrays.asList(proot.getPath(), "--link2symlink", "-0",
                "-r", root.getPath(), "-b", "/dev", "-b", "/proc", "-b", "/sys", "-w", "/root",
                "/usr/bin/env", "-i", "HOME=/root",
                "PATH=/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin",
                "TERM=xterm-256color", "LANG=C.UTF-8", "/bin/bash", "-c"));
        String pre = "";
        if (gpu) {
            pre = "export VK_DRIVER_FILES=" + MESA + "/share/vulkan/icd.d/freedreno_icd.aarch64.json; ";
        }
        c.add(pre + script);
        return run(label + ": " + script, timeoutSec, c, 8000);
    }

    private void copyAsset(String name, File dest) throws IOException {
        try (InputStream in = getAssets().open(name); OutputStream out = new FileOutputStream(dest)) {
            byte[] buf = new byte[1 << 16];
            int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
        }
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

    private void runAll(Intent in) {
        try {
            doAll(in);
        } catch (Throwable t) {
            log("FATAL: " + Log.getStackTraceString(t));
        }
        log("=== DONE ===");
    }

    private void doAll(Intent in) throws Exception {
        File nativeDir = new File(getApplicationInfo().nativeLibraryDir);
        proot = new File(nativeDir, "libproot.so");
        root = new File(files, "rootfs");
        File tmp = new File(files, "tmp");
        tmp.mkdirs();
        penv.put("PROOT_LOADER", new File(nativeDir, "libproot-loader.so").getPath());
        penv.put("PROOT_LOADER_32", new File(nativeDir, "libproot-loader32.so").getPath());
        penv.put("PROOT_TMP_DIR", tmp.getPath());

        log("== ENV " + Build.MODEL + " android=" + Build.VERSION.RELEASE + " targetSdk="
                + getApplicationInfo().targetSdkVersion);

        // 1. rootfs
        File marker = new File(files, "rootfs.done");
        if (!marker.exists()) {
            log("== extracting Debian rootfs");
            deleteRecursive(root);
            root.mkdirs();
            File tar = new File(files, "rootfs.tar.gz");
            copyAsset("rootfs.bin", tar);
            run("extract", 600, Arrays.asList(proot.getPath(), "--link2symlink", "-0",
                    "/system/bin/tar", "-xzf", tar.getPath(), "-C", root.getPath()), 4000);
            tar.delete();
            if (!new File(root, "usr/bin/bash").exists()) { log("no bash in rootfs; stopping"); return; }
            marker.createNewFile();
        }
        write(new File(root, "etc/resolv.conf"), "nameserver 1.1.1.1\nnameserver 8.8.8.8\n");
        write(new File(root, "etc/apt/apt.conf.d/01-androkern-nosandbox"), "APT::Sandbox::User \"root\";\n");

        // 2. guest packages for GPU testing
        File pkgs = new File(files, "pkgs2.done");
        if (!pkgs.exists()) {
            log("== installing guest packages");
            int c = guest("apt", 900, false,
                    "apt-get update 2>&1 | tail -2 && DEBIAN_FRONTEND=noninteractive apt-get install -y --no-install-recommends "
                            + "vulkan-tools mesa-utils-bin mesa-utils-extra libvulkan1 libegl1 libgl1 libglx0 ca-certificates "
                            + "libxcb-keysyms1 libxcb-dri3-0 libxcb-present0 libxcb-randr0 libxcb-sync1 libxcb-xfixes0 libxcb-shm0 "
                            + "libxcb-glx0 libx11-xcb1 libxshmfence1 libdrm2 libxrandr2 libxxf86vm1 libexpat1 libzstd1 libx11-6 libxext6 libxfixes3 2>&1 | tail -4");
            if (c == 0) pkgs.createNewFile();
        }

        // 3. Mesa pushed by adb
        File mesaTar = new File(files, "mesa-turnip.tar.gz");
        if (mesaTar.exists()) {
            log("== installing pushed Mesa (" + mesaTar.length() / 1024 + " KiB)");
            deleteRecursive(new File(root, MESA.substring(1)));
            run("extract mesa", 300, Arrays.asList(proot.getPath(), "--link2symlink", "-0",
                    "/system/bin/tar", "-xzf", mesaTar.getPath(), "-C", root.getPath()), 4000);
            mesaTar.delete();
        }
        boolean haveMesa = new File(root, MESA.substring(1) + "/VERSION").exists();
        log("mesa installed=" + haveMesa);

        String cmd = in.getStringExtra("cmd");
        if (cmd != null) {
            long to = in.getLongExtra("timeout", 120);
            guest("cmd", to, true, cmd);
            return;
        }
        if (!haveMesa) { log("no Mesa installed; push mesa-turnip.tar.gz (see source header)."); return; }

        String icd = MESA + "/share/vulkan/icd.d/freedreno_icd.aarch64.json";
        String egl = MESA + "/share/glvnd/egl_vendor.d/50_androkern.json";
        guest("G1 files", 30, true, "cat " + MESA + "/VERSION; ls -l /dev/kgsl-3d0; ls " + MESA + "/lib | head -30; cat " + icd);
        guest("G2 vulkaninfo", 120, true, "vulkaninfo --summary 2>&1 | head -60");
        guest("G3 zink via EGL surfaceless", 120, true,
                "EGL_PLATFORM=surfaceless __EGL_VENDOR_LIBRARY_FILENAMES=" + egl
                        + " MESA_LOADER_DRIVER_OVERRIDE=zink MESA_VK_WSI_DEBUG=sw eglinfo -B 2>&1 | head -60");
    }
}
