package jforgame.rpc;

import io.netty.buffer.*;
import io.netty.channel.embedded.EmbeddedChannel;
import io.netty.handler.codec.DecoderException;
import jforgame.rpc.netty.*;
import jforgame.rpc.protocol.*;
import org.junit.Test;
import java.util.Arrays;
import static org.junit.Assert.*;

public class RpcCodecTest {
    private RpcRequest request(boolean compress) {
        RpcRequest request = new RpcRequest();
        request.setRequestId(42);
        request.setServiceName("players");
        request.setMethodName("find");
        request.setParameterTypes(new String[]{"int"});
        request.setArgs(new Object[]{7});
        request.setCompress(compress);
        return request;
    }

    private ByteBuf encode(RpcMessage message) {
        EmbeddedChannel encoder = new EmbeddedChannel(new RpcEncoder());
        try {
            assertTrue(encoder.writeOutbound(message));
            return encoder.readOutbound();
        } finally { encoder.finishAndReleaseAll(); }
    }

    @Test public void decodesFragmentedAndCoalescedFramesWithCompression() {
        for (boolean compressed : new boolean[]{false, true}) {
            EmbeddedChannel decoder = new EmbeddedChannel(new RpcDecoder());
            ByteBuf bytes = encode(request(compressed));
            ByteBuf response = encode(RpcResponse.success(43, Arrays.asList("one", "two")));
            try {
                assertEquals(RpcHeader.HEADER_LENGTH + bytes.getInt(20), bytes.readableBytes());
                assertFalse(decoder.writeInbound(bytes.readRetainedSlice(5)));
                assertFalse(decoder.writeInbound(bytes.readRetainedSlice(20)));
                ByteBuf rest = Unpooled.buffer().writeBytes(bytes).writeBytes(response);
                assertTrue(decoder.writeInbound(rest));
                RpcRequest decoded = decoder.readInbound();
                assertEquals(42, decoded.getRequestId());
                assertEquals(compressed, decoded.isCompress());
                assertEquals("players", decoded.getServiceName());
                assertEquals(7, decoded.getArgs()[0]);
                RpcResponse decodedResponse = decoder.readInbound();
                assertEquals(43, decodedResponse.getRequestId());
                assertEquals(Arrays.asList("one", "two"), decodedResponse.getData());
                assertNull(decoder.readInbound());
            } finally {
                bytes.release();
                response.release();
                decoder.finishAndReleaseAll();
            }
        }
    }

    @Test public void rejectsInvalidHeaderFieldsAndMismatchedId() {
        for (int offset : new int[]{0, 8, 9, 10, 11, 12, 20}) {
            ByteBuf bytes = encode(request(false));
            if (offset == 20) { bytes.setInt(offset, RpcHeader.MAX_BODY_LENGTH + 1); }
            else { bytes.setByte(offset, 99); }
            EmbeddedChannel decoder = new EmbeddedChannel(new RpcDecoder());
            try {
                decoder.writeInbound(bytes);
                fail("Expected rejection at header offset " + offset);
            } catch (DecoderException expected) {
                // The malformed frame is not emitted.
                assertNull(decoder.readInbound());
            } finally {
                // A terminal protocol error closes the connection in production.
                try { decoder.finishAndReleaseAll(); } catch (DecoderException ignored) { }
            }
        }
    }

    @Test public void rejectsDecompressionBeyondLimit() throws Exception {
        byte[] body = new byte[RpcHeader.MAX_BODY_LENGTH + 1];
        byte[] zipped = RpcCompression.compress(body);
        try {
            RpcCompression.decompress(zipped);
            fail("Expected decompression limit");
        } catch (java.io.IOException expected) {
            assertTrue(expected.getMessage().contains("limit"));
        }
    }
}
