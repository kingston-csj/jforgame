package jforgame.rpc.spring;

import jforgame.rpc.core.*;
import jforgame.rpc.netty.*;
import jforgame.rpc.spring.annotation.RpcService;
import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.ApplicationContext;
import org.springframework.context.SmartLifecycle;
import org.springframework.context.annotation.*;
import java.net.InetSocketAddress;

/** Enabled explicitly by @EnableRpc. Supply a RpcServerResolver bean for the server topology. */
@Configuration
@EnableAspectJAutoProxy(proxyTargetClass = true)
public class RpcConfiguration {
    @Bean
    public RpcServiceRegistry rpcServiceRegistry() { return new RpcServiceRegistry(); }

    @Bean(destroyMethod = "close")
    public RpcClient rpcClient(RpcServerResolver resolver,
                               @Value("${jforgame.rpc.timeout-millis:5000}") long timeout) {
        return new RpcClient(resolver, timeout);
    }

    @Bean(destroyMethod = "close")
    public RpcServer rpcServer(RpcServiceRegistry registry) { return new RpcServer(registry); }

    @Bean
    public RpcRouteAspect rpcRouteAspect(@Value("${jforgame.rpc.server-id}") int serverId, RpcClient client) {
        return new


                RpcRouteAspect(serverId, client);
    }

    @Bean
    public SmartInitializingSingleton rpcServiceRegistrar(ApplicationContext context, RpcServiceRegistry registry) {
        return () -> context.getBeansWithAnnotation(RpcService.class).values().forEach(registry::register);
    }

    @Bean
    public SmartLifecycle rpcServerLifecycle(RpcServer server,
                                             @Value("${jforgame.rpc.host:127.0.0.1}") String host,
                                             @Value("${jforgame.rpc.port}") int port) {
        return new SmartLifecycle() {
            private volatile boolean running;
            @Override public void start() {
                try {
                    server.start(new InetSocketAddress(host, port));
                    running = true;
                } catch (InterruptedException error) {
                    Thread.currentThread().interrupt();
                    throw new IllegalStateException("Interrupted starting RPC server", error);
                }
            }
            @Override public void stop() { server.close(); running = false; }
            @Override public boolean isRunning() { return running; }
            @Override public int getPhase() { return Integer.MAX_VALUE; }
        };
    }
}
