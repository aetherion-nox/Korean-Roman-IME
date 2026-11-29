package android.util;

import com.google.gson.Strictness;
import java.io.*;

public final class JsonReader implements Closeable {
    private final com.google.gson.stream.JsonReader reader;
    public JsonReader(Reader source) {
        reader = new com.google.gson.stream.JsonReader(source);
        reader.setStrictness(Strictness.STRICT);
    }
    public JsonToken peek() throws IOException { return JsonToken.valueOf(reader.peek().name()); }
    public String nextName() throws IOException { return reader.nextName(); }
    public String nextString() throws IOException { return reader.nextString(); }
    public boolean nextBoolean() throws IOException { return reader.nextBoolean(); }
    public boolean hasNext() throws IOException { return reader.hasNext(); }
    public void nextNull() throws IOException { reader.nextNull(); }
    public void beginObject() throws IOException { reader.beginObject(); }
    public void endObject() throws IOException { reader.endObject(); }
    public void beginArray() throws IOException { reader.beginArray(); }
    public void endArray() throws IOException { reader.endArray(); }
    public void skipValue() throws IOException { reader.skipValue(); }
    @Override public void close() throws IOException { reader.close(); }
}
