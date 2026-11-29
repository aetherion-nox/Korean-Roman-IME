package android.util;

public final class Log {
    private Log() {}
    public static void w(String tag, String message, Throwable error) {
        System.err.println(tag + ": " + message + " (" + error.getMessage() + ")");
    }
}
