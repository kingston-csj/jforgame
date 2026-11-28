package jforgame.rpc.protocol;

import java.io.*;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;

public final class RpcCompression {
    private RpcCompression() { }

    public static byte[] compress(byte[] bytes) throws IOException {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        try (GZIPOutputStream gzip = new GZIPOutputStream(output)) { gzip.write(bytes); }
        return output.toByteArray();
    }

    public static byte[] decompress(byte[] bytes) throws IOException {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        try (GZIPInputStream gzip = new GZIPInputStream(new ByteArrayInputStream(bytes))) {
            byte[] buffer = new byte[4096];
            int count;
            while ((count = gzip.read(buffer)) != -1) {
                if (output.size() + count > RpcHeader.MAX_BODY_LENGTH) {
                    throw new IOException("Decompressed RPC body exceeds limit");
                }
                output.write(buffer, 0, count);
            }
        }
        return output.toByteArray();
    }
}
