package jforgame.rpc.core;

import jforgame.rpc.protocol.*;
import jforgame.rpc.spring.annotation.*;
import org.springframework.aop.support.AopUtils;
import org.springframework.core.annotation.AnnotatedElementUtils;
import java.lang.reflect.*;
import java.util.*;
import java.util.concurrent.*;

/** Only explicitly annotated public methods can be invoked remotely. */
public class RpcServiceRegistry {
    private final Map<String, Map<String, Handler>> services = new ConcurrentHashMap<>();

    public void register(Object bean) {
        Class<?> type = AopUtils.getTargetClass(bean);
        RpcService service = AnnotatedElementUtils.findMergedAnnotation(type, RpcService.class);
        if (service == null) { throw new IllegalArgumentException("Missing @RpcService: " + type); }
        Map<String, Handler> methods = new HashMap<>();
        for (Method method : type.getMethods()) {
            RpcHandler annotation = AnnotatedElementUtils.findMergedAnnotation(method, RpcHandler.class);
            if (annotation != null) {
                if (Modifier.isStatic(method.getModifiers())) {
                    throw new IllegalArgumentException("RPC handlers must be instance methods");
                }
                Method invocable = AopUtils.selectInvocableMethod(method, bean.getClass());
                methods.put(key(method.getName(), typeNames(method.getParameterTypes())),
                        new Handler(bean, invocable, method.getGenericParameterTypes(), annotation.compress()));
            }
        }
        String name = serviceName(type);
        if (methods.isEmpty()) { throw new IllegalArgumentException("No @RpcHandler methods: " + name); }
        if (services.putIfAbsent(name, Collections.unmodifiableMap(methods)) != null) {
            throw new IllegalStateException("Duplicate RPC service: " + name);
        }
    }

    public CompletableFuture<RpcResponse> dispatch(RpcRequest request) {
        Handler handler = null;
        try {
            Map<String, Handler> methods = services.get(request.getServiceName());
            handler = methods == null ? null : methods.get(key(request.getMethodName(), request.getParameterTypes()));
            if (handler == null) {
                return CompletableFuture.completedFuture(RpcResponse.failure(request.getRequestId(),
                        RpcResponse.NOT_FOUND, "RPC service or method not found"));
            }
            Object[] args = request.getArgs();
            if (args == null || args.length != handler.parameterTypes.length) {
                throw new IllegalArgumentException("RPC argument count mismatch");
            }
            Object[] converted = new Object[args.length];
            for (int i = 0; i < args.length; i++) {
                converted[i] = RpcJson.convert(args[i], handler.parameterTypes[i]);
            }
            Object value = handler.method.invoke(handler.bean, converted);
            CompletionStage<?> stage = value instanceof CompletionStage
                    ? (CompletionStage<?>) value : CompletableFuture.completedFuture(value);
            final boolean compress = handler.compress;
            return stage.handle((data, error) -> response(request, data, error, compress)).toCompletableFuture();
        } catch (Throwable error) {
            return CompletableFuture.completedFuture(response(request, null, error, handler != null && handler.compress));
        }
    }

    private RpcResponse response(RpcRequest request, Object data, Throwable error, boolean compress) {
        while ((error instanceof InvocationTargetException || error instanceof CompletionException) && error.getCause() != null) {
            error = error.getCause();
        }
        RpcResponse response = error == null ? RpcResponse.success(request.getRequestId(), data)
                : RpcResponse.failure(request.getRequestId(), RpcResponse.ERROR,
                error.getMessage() == null ? error.getClass().getSimpleName() : error.getMessage());
        response.setCompress(compress);
        return response;
    }

    public static String serviceName(Class<?> type) {
        RpcService service = AnnotatedElementUtils.findMergedAnnotation(type, RpcService.class);
        if (service == null) { throw new IllegalArgumentException("@RpcRoute target must have @RpcService"); }
        return service.value().isEmpty() ? type.getName() : service.value();
    }

    public static String[] typeNames(Class<?>[] types) {
        return Arrays.stream(types).map(Class::getName).toArray(String[]::new);
    }

    private static String key(String name, String[] types) {
        if (name == null || types == null || Arrays.stream(types).anyMatch(Objects::isNull)) {
            throw new IllegalArgumentException("Missing RPC method signature");
        }
        return name + "(" + String.join(",", types) + ")";
    }

    private static final class Handler {
        final Object bean;
        final Method method;
        final Type[] parameterTypes;
        final boolean compress;
        Handler(Object bean, Method method, Type[] parameterTypes, boolean compress) {
            this.bean = bean; this.method = method; this.parameterTypes = parameterTypes; this.compress = compress;
        }
    }
}
