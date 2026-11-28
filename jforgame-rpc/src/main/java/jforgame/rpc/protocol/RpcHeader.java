package jforgame.rpc.protocol;

import java.nio.charset.StandardCharsets;

/** Network byte order: magic(8), version(1), serializer(1), type(1), compression(1), id(8), length(4). */
public final class RpcHeader {
    public static final String MAGIC = "jforgame";
    public static final byte VERSION = 1;
    public static final byte JSON = 1;
    public static final byte REQUEST = 1;
    public static final byte RESPONSE = 2;
    public static final int HEADER_LENGTH = 24;
    public static final int MAX_BODY_LENGTH = 8 * 1024 * 1024;

    private final byte messageType;
    private final boolean compressFlag;
    private final long requestId;
    private final int bodyLength;

    public RpcHeader(byte messageType, boolean compressFlag, long requestId, int bodyLength) {
        if (messageType != REQUEST && messageType != RESPONSE) {
            throw new IllegalArgumentException("Unknown RPC message type");
        }
        if (bodyLength < 0 || bodyLength > MAX_BODY_LENGTH) {
            throw new IllegalArgumentException("Invalid RPC body length: " + bodyLength);
        }
        this.messageType = messageType;
        this.compressFlag = compressFlag;
        this.requestId = requestId;
        this.bodyLength = bodyLength;
    }

    public static byte[] magicBytes() { return MAGIC.getBytes(StandardCharsets.US_ASCII); }
    public byte getVersion() { return VERSION; }
    public byte getSerializeType() { return JSON; }
    public byte getMessageType() { return messageType; }
    public boolean isCompressFlag() { return compressFlag; }
    public long getRequestId() { return requestId; }
    public int getBodyLength() { return bodyLength; }
}
