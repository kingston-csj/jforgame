package jforgame.rpc;

import jforgame.rpc.core.RpcException;
import jforgame.rpc.core.RpcServerResolver;
import jforgame.rpc.core.RpcServiceRegistry;
import jforgame.rpc.netty.RpcClient;
import jforgame.rpc.netty.RpcServer;
import jforgame.rpc.protocol.RpcRequest;
import jforgame.rpc.protocol.RpcResponse;
import jforgame.rpc.spring.annotation.EnableRpc;
import jforgame.rpc.spring.annotation.RpcHandler;
import jforgame.rpc.spring.annotation.RpcRoute;
import jforgame.rpc.spring.annotation.RpcRouteParam;
import jforgame.rpc.spring.annotation.RpcService;
import org.junit.Test;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;
import org.springframework.core.env.MapPropertySource;

import java.net.InetSocketAddress;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

public class RpcIntegrationTest {
    private static final Map<Integer, InetSocketAddress> SERVERS = new ConcurrentHashMap<>();

    public static class Player {
        private String name;

        public Player() {
        }

        public Player(String name) {
            this.name = name;
        }

        public String getName() {
            return name;
        }

        public void setName(String name) {
            this.name = name;
        }
    }

    @RpcService("players")
    public static class PlayerService {
        private final int localId;

        public PlayerService(int localId) {
            this.localId = localId;
        }

        @RpcRoute
        @RpcHandler(compress = true)
        public CompletableFuture<List<Player>> find(@RpcRouteParam int serverId, Player player) {
            if ("error".equals(player.getName())) {
                throw new IllegalArgumentException("player unavailable");
            }
            return CompletableFuture.completedFuture(Arrays.asList(new Player(localId + ":" + player.getName())));
        }

        @RpcHandler
        public CompletableFuture<String> never() {
            return new CompletableFuture<>();
        }
    }

    @Configuration
    @EnableRpc
    public static class Config {
        @Bean
        public RpcServerResolver resolver() {
            return SERVERS::get;
        }

        @Bean
        public PlayerService players(Environment environment) {
            return new PlayerService(Integer.parseInt(environment.getRequiredProperty("jforgame.rpc.server-id")));
        }
    }

    private AnnotationConfigApplicationContext context(int serverId) {
        AnnotationConfigApplicationContext context = new AnnotationConfigApplicationContext();
        Map<String, Object> properties = new HashMap<>();
        properties.put("jforgame.rpc.server-id", serverId);
        properties.put("jforgame.rpc.port", 0);
        properties.put("jforgame.rpc.timeout-millis", 3000);
        context.getEnvironment().getPropertySources().addFirst(new MapPropertySource("rpc-test", properties));
        context.register(Config.class);
        context.refresh();
        SERVERS.put(serverId, context.getBean(RpcServer.class).localAddress());
        return context;
    }

    @Test
    public void routesLocalAndRemoteAndPreservesGenericResultsAndErrors() throws Exception {
        try (AnnotationConfigApplicationContext first = context(1);
             AnnotationConfigApplicationContext second = context(2)) {
            PlayerService service = first.getBean(PlayerService.class);
            assertEquals("1:local", service.find(1, new Player("local")).get().get(0).getName());
            List<CompletableFuture<List<Player>>> calls = new ArrayList<>();
            for (int i = 0; i < 20; i++) {
                calls.add(service.find(2, new Player("p" + i)));
            }
            for (int i = 0; i < calls.size(); i++) {
                assertEquals("2:p" + i, calls.get(i).get(5, TimeUnit.SECONDS).get(0).getName());
            }
            try {
                service.find(2, new Player("error")).get(5, TimeUnit.SECONDS);
                fail("Expected remote business error");
            } catch (ExecutionException expected) {
                assertTrue(expected.getCause() instanceof RpcException);
                assertEquals("player unavailable", expected.getCause().getMessage());
            }
        } finally {
            SERVERS.clear();
        }
    }

    private RpcRequest neverRequest() {
        RpcRequest request = new RpcRequest();
        request.setServiceName("players");
        request.setMethodName("never");
        request.setParameterTypes(new String[0]);
        request.setArgs(new Object[0]);
        return request;
    }

    @Test
    public void timesOutWithoutBlockingAndFailsOnCloseOrDisconnect() throws Exception {
        RpcServiceRegistry registry = new RpcServiceRegistry();
        registry.register(new PlayerService(1));
        try (RpcServer server = new RpcServer(registry)) {
            server.start(new InetSocketAddress("127.0.0.1", 0));
            try (RpcClient client = new RpcClient(id -> server.localAddress(), 150)) {
                CompletableFuture<RpcResponse> response = client.call(1, neverRequest());
                assertFalse(response.isDone());
                assertFailure(response, TimeoutException.class);
            }
            RpcClient closingClient = new RpcClient(id -> server.localAddress(), 10000);
            CompletableFuture<RpcResponse> onClose = closingClient.call(1, neverRequest());
            closingClient.close();
            assertFailure(onClose, java.io.IOException.class);
            assertFailure(closingClient.call(1, neverRequest()), IllegalStateException.class);

            try (RpcClient disconnectedClient = new RpcClient(id -> server.localAddress(), 10000)) {
                // Establish and verify a connection before terminating the peer.
                RpcRequest probe = neverRequest();
                probe.setMethodName("notFound");
                assertEquals(RpcResponse.NOT_FOUND, disconnectedClient.call(1, probe).get(5, TimeUnit.SECONDS).getCode());
                CompletableFuture<RpcResponse> onDisconnect = disconnectedClient.call(1, neverRequest());
                server.close();
                assertFailure(onDisconnect, java.io.IOException.class);
            }
        }
    }

    private void assertFailure(CompletableFuture<?> future, Class<? extends Throwable> type) throws Exception {
        try {
            future.get(5, TimeUnit.SECONDS);
            fail("Expected " + type);
        } catch (ExecutionException expected) {
            assertTrue(expected.getCause().toString(), type.isInstance(expected.getCause()));
        }
    }
}
