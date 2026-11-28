package jforgame.rpc;

import jforgame.rpc.core.*;
import jforgame.rpc.protocol.*;
import jforgame.rpc.spring.annotation.*;
import org.junit.Test;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import static org.junit.Assert.*;

public class RpcServiceRegistryTest {
    @RpcService("test")
    public static class Service {
        @RpcHandler(compress = true)
        public CompletableFuture<Integer> sum(List<Integer> values) {
            return CompletableFuture.completedFuture(values.stream().mapToInt(Integer::intValue).sum());
        }
        @RpcHandler public String sum(String value) { return value; }
        @RpcHandler public String error() { throw new IllegalStateException("business failure"); }
        public String hidden() { return "hidden"; }
    }

    private RpcRequest request(String method, String[] types, Object... args) {
        RpcRequest request = new RpcRequest();
        request.setRequestId(9);
        request.setServiceName("test");
        request.setMethodName(method);
        request.setParameterTypes(types);
        request.setArgs(args);
        return request;
    }

    @Test public void dispatchesOverloadsAndGenericArguments() throws Exception {
        RpcServiceRegistry registry = new RpcServiceRegistry();
        registry.register(new Service());
        RpcResponse response = registry.dispatch(request("sum", new String[]{"java.util.List"}, Arrays.asList(1, 2))).get();
        assertEquals(3, response.getData());
        assertEquals(9, response.getRequestId());
        assertTrue(response.isCompress());
        assertEquals("ok", registry.dispatch(request("sum", new String[]{"java.lang.String"}, "ok")).get().getData());
    }

    @Test public void rejectsUnregisteredMethodsAndReturnsInvocationFailures() throws Exception {
        RpcServiceRegistry registry = new RpcServiceRegistry();
        registry.register(new Service());
        assertEquals(RpcResponse.NOT_FOUND, registry.dispatch(request("hidden", new String[0])).get().getCode());
        RpcResponse error = registry.dispatch(request("error", new String[0])).get();
        assertEquals(RpcResponse.ERROR, error.getCode());
        assertEquals("business failure", error.getMessage());
        assertEquals(RpcResponse.ERROR, registry.dispatch(request("sum", new String[]{"java.lang.String"})).get().getCode());
        try {
            registry.register(new Service());
            fail("Expected duplicate service rejection");
        } catch (IllegalStateException expected) { }
    }
}
