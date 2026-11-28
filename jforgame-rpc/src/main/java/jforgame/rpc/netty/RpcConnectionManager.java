package jforgame.rpc.netty;

import io.netty.bootstrap.Bootstrap;
import io.netty.channel.*;
import io.netty.channel.group.*;
import io.netty.util.concurrent.GlobalEventExecutor;
import java.net.InetSocketAddress;
import java.util.*;
import java.util.concurrent.CompletableFuture;

/** Shares one asynchronous connection attempt per destination. Failed connections can be retried. */
public class RpcConnectionManager implements AutoCloseable {
    private final Bootstrap bootstrap;
    private final Map<InetSocketAddress, CompletableFuture<Channel>> connections = new HashMap<>();
    private final ChannelGroup channels = new DefaultChannelGroup(GlobalEventExecutor.INSTANCE);
    private boolean closed;

    public RpcConnectionManager(Bootstrap bootstrap) { this.bootstrap = bootstrap; }

    public synchronized CompletableFuture<Channel> connect(InetSocketAddress address) {
        if (closed) { return failed(new IllegalStateException("RPC connections closed")); }
        CompletableFuture<Channel> existing = connections.get(address);
        if (existing != null) { return existing; }
        CompletableFuture<Channel> result = new CompletableFuture<>();
        connections.put(address, result);
        try {
            ChannelFuture attempt = bootstrap.connect(address);
            channels.add(attempt.channel());
            attempt.addListener((ChannelFutureListener) future -> {
                if (future.isSuccess()) {
                    future.channel().closeFuture().addListener(ignored -> remove(address, result));
                    result.complete(future.channel());
                } else {
                    remove(address, result);
                    result.completeExceptionally(future.cause());
                }
            });
        } catch (Throwable error) {
            connections.remove(address);
            result.completeExceptionally(error);
        }
        return result;
    }

    private synchronized void remove(InetSocketAddress address, CompletableFuture<Channel> future) {
        connections.remove(address, future);
    }

    private static CompletableFuture<Channel> failed(Throwable error) {
        CompletableFuture<Channel> future = new CompletableFuture<>();
        future.completeExceptionally(error);
        return future;
    }

    @Override
    public synchronized void close() {
        closed = true;
        channels.close();
        connections.values().forEach(f -> f.completeExceptionally(new IllegalStateException("RPC connections closed")));
        connections.clear();
    }
}
