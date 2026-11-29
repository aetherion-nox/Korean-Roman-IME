package android.text;

import java.util.StringJoiner;

public final class TextUtils {
    private TextUtils() {}
    public static String join(CharSequence delimiter, Iterable<?> fields) {
        StringJoiner result = new StringJoiner(delimiter);
        for (Object field : fields) result.add(String.valueOf(field));
        return result.toString();
    }
}
