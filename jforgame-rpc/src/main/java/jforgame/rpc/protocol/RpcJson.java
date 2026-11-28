package jforgame.rpc.protocol;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.lang.reflect.Type;

/** Uses declared Java types; Jackson polymorphic default typing is deliberately disabled. */
public final class RpcJson {
    private static final ObjectMapper MAPPER = new ObjectMapper();
    private RpcJson() { }

    public static byte[] write(Object value) throws IOException { return MAPPER.writeValueAsBytes(value); }
    public static <T> T read(byte[] bytes, Class<T> type) throws IOException {
        return MAPPER.readValue(bytes, type);
    }
    public static Object convert(Object value, Type type) {
        return MAPPER.convertValue(value, MAPPER.getTypeFactory().constructType(type));
    }
}
