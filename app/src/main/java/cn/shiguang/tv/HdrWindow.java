package cn.shiguang.tv;

import android.media.MediaFormat;
import android.os.Build;
import android.view.Surface;

/** Tag the RGB output after EGL has connected to it and before the first swap. */
final class HdrWindow {
    private HdrWindow() {}

    private static final class Library {
        static final boolean LOADED = load();
        private static boolean load() {
            try {
                System.loadLibrary("hdrwindow");
                return true;
            } catch (LinkageError | SecurityException unavailable) {
                return false;
            }
        }
    }

    static boolean tag(Surface output, int transfer) {
        if (Build.VERSION.SDK_INT < 28 || output == null || !output.isValid()
                || (transfer != MediaFormat.COLOR_TRANSFER_HLG
                && transfer != MediaFormat.COLOR_TRANSFER_ST2084) || !Library.LOADED) {
            return false;
        }
        try {
            return nativeTag(output, transfer);
        } catch (LinkageError | RuntimeException unavailable) {
            return false;
        }
    }

    private static native boolean nativeTag(Surface output, int transfer);
}
