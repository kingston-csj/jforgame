package jforgame.rpc.core;

import java.net.InetSocketAddress;

/** Implement with game-server topology/configuration. Must be fast and nonblocking. */
@FunctionalInterface
public interface RpcServerResolver {
    InetSocketAddress resolve(int serverId);
}
