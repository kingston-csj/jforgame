package jforgame.rpc.netty;

import io.netty.buffer.ByteBuf;
import io.netty.channel.ChannelHandlerContext;
import io.netty.handler.codec.MessageToByteEncoder;
import jforgame.rpc.protocol.*;

public class RpcEncoder extends MessageToByteEncoder<RpcMessage> {
    @Override
    protected void encode(ChannelHandlerContext ctx, RpcMessage message, ByteBuf out) throws Exception {
        if (!(message instanceof RpcRequest) && !(message instanceof RpcResponse)) {
            throw new IllegalArgumentException("Unsupported RPC message");
        }
        byte[] body = RpcJson.write(message);
        if (body.length > RpcHeader.MAX_BODY_LENGTH) {
            throw new IllegalArgumentException("RPC body exceeds limit");
        }
        if (message.isCompress()) { body = RpcCompression.compress(body); }
        RpcHeader header = new RpcHeader(message instanceof RpcRequest ? RpcHeader.REQUEST : RpcHeader.RESPONSE,
                message.isCompress(), message.getRequestId(), body.length);
        out.writeBytes(RpcHeader.magicBytes());
        out.writeByte(header.getVersion());
        out.writeByte(header.getSerializeType());
        out.writeByte(header.getMessageType());
        out.writeByte(header.isCompressFlag() ? 1 : 0);
        out.writeLong(header.getRequestId());
        out.writeInt(header.getBodyLength());
        out.writeBytes(body);
    }
}
