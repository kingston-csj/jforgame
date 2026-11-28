package jforgame.rpc.netty;

import io.netty.buffer.ByteBuf;
import io.netty.channel.ChannelHandlerContext;
import io.netty.handler.codec.ByteToMessageDecoder;
import io.netty.handler.codec.CorruptedFrameException;
import jforgame.rpc.protocol.*;
import java.util.Arrays;
import java.util.List;

public class RpcDecoder extends ByteToMessageDecoder {
    @Override
    protected void decode(ChannelHandlerContext ctx, ByteBuf in, List<Object> out) throws Exception {
        if (in.readableBytes() < RpcHeader.HEADER_LENGTH) { return; }
        in.markReaderIndex();
        byte[] magic = new byte[8];
        in.readBytes(magic);
        if (!Arrays.equals(magic, RpcHeader.magicBytes())
                || in.readByte() != RpcHeader.VERSION || in.readByte() != RpcHeader.JSON) {
            throw new CorruptedFrameException("Invalid RPC magic, version or serializer");
        }
        byte type = in.readByte();
        byte compressed = in.readByte();
        long requestId = in.readLong();
        int length = in.readInt();
        if ((type != RpcHeader.REQUEST && type != RpcHeader.RESPONSE)
                || (compressed != 0 && compressed != 1) || length < 0 || length > RpcHeader.MAX_BODY_LENGTH) {
            throw new CorruptedFrameException("Invalid RPC header");
        }
        if (in.readableBytes() < length) {
            in.resetReaderIndex();
            return;
        }
        byte[] body = new byte[length];
        in.readBytes(body);
        if (compressed == 1) { body = RpcCompression.decompress(body); }
        RpcMessage message = type == RpcHeader.REQUEST
                ? RpcJson.read(body, RpcRequest.class) : RpcJson.read(body, RpcResponse.class);
        if (message == null || message.getRequestId() != requestId) {
            throw new CorruptedFrameException("RPC header/body requestId mismatch");
        }
        message.setCompress(compressed == 1);
        out.add(message);
    }
}
