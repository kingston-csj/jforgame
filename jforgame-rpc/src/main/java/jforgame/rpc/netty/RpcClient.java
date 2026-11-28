package jforgame.rpc.netty;

import io.netty.bootstrap.Bootstrap;
import io.netty.channel.*;
import io.netty.channel.nio.NioEventLoopGroup;
import io.netty.channel.socket.SocketChannel;
import io.netty.channel.socket.nio.NioSocketChannel;
import jforgame.rpc.core.RpcServerResolver;
import jforgame.rpc.protocol.*;
import java.io.IOException;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicLong;

/** Does not wait for connection, write or response on the calling thread. */
public class RpcClient implements AutoCloseable {
    private final EventLoopGroup group = new NioEventLoopGroup(1);
    private final RpcConnectionManager connections;
    private final RpcServerResolver resolver;
    private final long timeoutMillis;
    private final AtomicLong sequence = new AtomicLong();
    private final Map<Long, Pending> pending = new ConcurrentHashMap<>();
    private boolean closed;

    public RpcClient(RpcServerResolver resolver, long timeoutMillis) {
        this.resolver = Objects.requireNonNull(resolver, "resolver");
        if (timeoutMillis <= 0) { throw new IllegalArgumentException("timeoutMillis must be positive"); }
        this.timeoutMillis = timeoutMillis;
        Bootstrap bootstrap = new Bootstrap().group(group).channel(NioSocketChannel.class)
                .option(ChannelOption.CONNECT_TIMEOUT_MILLIS, (int) Math.min(timeoutMillis, Integer.MAX_VALUE))
                .option(ChannelOption.TCP_NODELAY, true)
                .handler(new ChannelInitializer<SocketChannel>() {
                    @Override protected void initChannel(SocketChannel channel) {
                        channel.pipeline().addLast(new RpcDecoder(), new RpcEncoder(), new ResponseHandler());
                    }
                });
        connections = new RpcConnectionManager(bootstrap);
    }

    public synchronized CompletableFuture<RpcResponse> call(int serverId, RpcRequest request) {
        CompletableFuture<RpcResponse> result = new CompletableFuture<>();
        if (closed) {
            result.completeExceptionally(new IllegalStateException("RPC client closed"));
            return result;
        }
        long id = sequence.incrementAndGet();
        // Snapshot transport metadata so reuse of a request cannot change an in-flight request ID.
        RpcRequest outbound = new RpcRequest();
        outbound.setRequestId(id);
        outbound.setServiceName(request.getServiceName());
        outbound.setMethodName(request.getMethodName());
        outbound.setParameterTypes(request.getParameterTypes() == null ? null : request.getParameterTypes().clone());
        outbound.setArgs(request.getArgs() == null ? null : request.getArgs().clone());
        outbound.setCompress(request.isCompress());
        Pending entry = new Pending(result);
        pending.put(id, entry);
        io.netty.util.concurrent.ScheduledFuture<?> timeout = group.next().schedule(
                () -> result.completeExceptionally(new TimeoutException("RPC request timed out: " + id)),
                timeoutMillis, TimeUnit.MILLISECONDS);
        result.whenComplete((response, error) -> {
            pending.remove(id, entry);
            timeout.cancel(false);
        });
        try {
            connections.connect(Objects.requireNonNull(resolver.resolve(serverId), "Unknown server: " + serverId))
                    .whenComplete((channel, error) -> {
                        if (error != null) { result.completeExceptionally(error); return; }
                        entry.channel = channel;
                        if (result.isDone()) { return; }
                        if (!channel.isActive()) {
                            result.completeExceptionally(new IOException("RPC channel closed"));
                            return;
                        }
                        channel.writeAndFlush(outbound).addListener((ChannelFutureListener) write -> {
                            if (!write.isSuccess()) { result.completeExceptionally(write.cause()); }
                        });
                    });
        } catch (Throwable error) { result.completeExceptionally(error); }
        return result;
    }

    @Override
    public synchronized void close() {
        if (closed) { return; }
        closed = true;
        pending.values().forEach(p -> p.result.completeExceptionally(new IOException("RPC client closed")));
        connections.close();
        group.shutdownGracefully(0, 5, TimeUnit.SECONDS);
    }

    private final class ResponseHandler extends SimpleChannelInboundHandler<RpcResponse> {
        @Override protected void channelRead0(ChannelHandlerContext ctx, RpcResponse response) {
            Pending entry = pending.get(response.getRequestId());
            if (entry != null && entry.channel == ctx.channel()) { entry.result.complete(response); }
        }
        @Override public void channelInactive(ChannelHandlerContext ctx) {
            pending.values().forEach(p -> {
                if (p.channel == ctx.channel()) { p.result.completeExceptionally(new IOException("RPC peer disconnected")); }
            });
        }
        @Override public void exceptionCaught(ChannelHandlerContext ctx, Throwable error) { ctx.close(); }
    }

    private static final class Pending {
        final CompletableFuture<RpcResponse> result;
        volatile Channel channel;
        Pending(CompletableFuture<RpcResponse> result) { this.result = result; }
    }
}
