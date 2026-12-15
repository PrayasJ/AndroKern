package dev.androkern.spike;

import android.view.Surface;

/** JNI bridge to libcompositor.so (spikes/s3-compositor). */
public final class Native {
    static { System.loadLibrary("compositor"); }
    public static native void start(Surface surface, String socketDir);
    public static native void stop();
    public static native void setToplevelSize(int w, int h);
    private Native() {}
}
