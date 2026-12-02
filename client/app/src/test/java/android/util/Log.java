package android.util;

/** Replaces Logcat in local JVM tests, where Android's logging methods have no implementation. */
public final class Log {
    private Log() {}

    public static int d(String tag, String message) {
        return 0;
    }

    public static int i(String tag, String message) {
        return 0;
    }

    public static int w(String tag, String message) {
        return 0;
    }

    public static int e(String tag, String message) {
        return 0;
    }
}
