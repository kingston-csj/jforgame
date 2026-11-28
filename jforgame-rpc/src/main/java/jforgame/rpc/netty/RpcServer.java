package jforgame.rpc.netty;

import io.netty.bootstrap.ServerBootstrap;
import io.netty.channel.*;
import io.netty.channel.group.*;
import io.netty.channel.nio.NioEventLoopGroup;
import io.netty.channel.socket.SocketChannel;
import io.netty.channel.socket.nio.NioServerSocketChannel;
import io.netty.util.concurrent.GlobalEventExecutor;
import jforgame.rpc.core.RpcServiceRegistry;
import jforgame.rpc.protocol.*;
import java.net.InetSocketAddress;
import java.util.concurrent.*;

public class RpcServer implements AutoCloseable {
    private final RpcServiceRegistry registry;
    private final EventLoopGroup boss = new NioEventLoopGroup(1);
    private final EventLoopGroup workers = new NioEventLoopGroup(2);
    private final ExecutorService dispatchers = new ThreadPoolExecutor(2, 2, 0, TimeUnit.MILLISECONDS,
            new ArrayBlockingQueue<>(1024), new ThreadPoolExecutor.AbortPolicy());
    private final ChannelGroup channels = new DefaultChannelGroup(GlobalEventExecutor.INSTANCE);
    private Channel serverChannel;
    private boolean closed;

    public RpcServer(RpcServiceRegistry registry) { this.registry = registry; }

    /** Binding is a startup operation. Service invocation runs outside the Netty I/O event loops. */
    public synchronized void start(InetSocketAddress address) throws InterruptedException {
        if (closed || serverChannel != null) { throw new IllegalStateException("RPC server already started or closed"); }
        try {
            ChannelFuture bind = new ServerBootstrap().group(boss, workers).channel(NioServerSocketChannel.class)
                    .childOption(ChannelOption.TCP_NODELAY, true)
                    .childHandler(new ChannelInitializer<SocketChannel>() {
                        @Override protected void initChannel(SocketChannel channel) {
                            channels.add(channel);
                            channel.pipeline().addLast(new RpcDecoder(), new RpcEncoder());
                            channel.pipeline().addLast(new RequestHandler());
                        }
                    }).bind(address);
            channels.add(bind.channel());
            serverChannel = bind.sync().channel();
        } catch (InterruptedException | RuntimeException error) {
            close();
            throw error;
        }
    }

    public synchronized InetSocketAddress localAddress() {
        return serverChannel == null ? null : (InetSocketAddress) serverChannel.localAddress();
    }

    @Override
    public synchronized void close() {
        if (closed) { return; }
        closed = true;
        channels.close();
        boss.shutdownGracefully(0, 5, TimeUnit.SECONDS);
        workers.shutdownGracefully(0, 5, TimeUnit.SECONDS);
        dispatchers.shutdownNow();
    }

    private final class RequestHandler extends SimpleChannelInboundHandler<RpcRequest> {
        @Override protected void channelRead0(ChannelHandlerContext ctx, RpcRequest request) {
            try {
                dispatchers.execute(() -> registry.dispatch(request).whenComplete((response, error) -> {
                    RpcResponse outbound = error == null ? response
                            : RpcResponse.failure(request.getRequestId(), RpcResponse.ERROR, "RPC dispatch failed");
                    if (ctx.channel().isActive()) {
                        ctx.writeAndFlush(outbound).addListener(ChannelFutureListener.CLOSE_ON_FAILURE);
                    }
                }));
            } catch (RejectedExecutionException error) {
                ctx.writeAndFlush(RpcResponse.failure(request.getRequestId(), RpcResponse.ERROR, "RPC server busy"))
                        .addListener(ChannelFutureListener.CLOSE_ON_FAILURE);
            }
        }
        @Override public void exceptionCaught(ChannelHandlerContext ctx, Throwable error) { ctx.close(); }
    }
}
