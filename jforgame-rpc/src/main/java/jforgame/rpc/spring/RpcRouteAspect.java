package jforgame.rpc.spring;

import jforgame.rpc.core.*;
import jforgame.rpc.netty.RpcClient;
import jforgame.rpc.protocol.*;
import jforgame.rpc.spring.annotation.*;
import org.aspectj.lang.ProceedingJoinPoint;
import org.aspectj.lang.annotation.*;
import org.aspectj.lang.reflect.MethodSignature;
import org.springframework.aop.support.AopUtils;
import org.springframework.core.annotation.AnnotatedElementUtils;
import java.lang.annotation.Annotation;
import java.lang.reflect.*;
import java.util.concurrent.CompletableFuture;

@Aspect
public class RpcRouteAspect {
    private final int currentServerId;
    private final RpcClient client;

    public RpcRouteAspect(int currentServerId, RpcClient client) {
        this.currentServerId = currentServerId;
        this.client = client;
    }

    @Around("@annotation(jforgame.rpc.spring.annotation.RpcRoute)")
    public Object route(ProceedingJoinPoint point) throws Throwable {
        Method declared = ((MethodSignature) point.getSignature()).getMethod();
        Class<?> targetClass = AopUtils.getTargetClass(point.getTarget());
        Method method = AopUtils.getMostSpecificMethod(declared, targetClass);
        if (method.getReturnType() != CompletableFuture.class) {
            throw new IllegalStateException("@RpcRoute methods must return CompletableFuture<T>");
        }
        int index = routeIndex(method);
        if (index == -1 && !method.equals(declared)) { index = routeIndex(declared); }
        if (index == -1) { throw new IllegalStateException("Exactly one @RpcRouteParam is required"); }
        Object serverId = point.getArgs()[index];
        if (!(serverId instanceof Integer)) {
            throw new IllegalArgumentException("@RpcRouteParam must be a non-null int/Integer serverId");
        }
        if ((Integer) serverId == currentServerId) { return point.proceed(); }
        RpcHandler handler = AnnotatedElementUtils.findMergedAnnotation(method, RpcHandler.class);
        if (handler == null) { throw new IllegalStateException("@RpcRoute requires @RpcHandler"); }
        RpcRequest request = new RpcRequest();
        request.setServiceName(RpcServiceRegistry.serviceName(targetClass));
        request.setMethodName(method.getName());
        request.setParameterTypes(RpcServiceRegistry.typeNames(method.getParameterTypes()));
        request.setArgs(point.getArgs());
        request.setCompress(handler.compress());
        Type generic = method.getGenericReturnType();
        Type resultType = generic instanceof ParameterizedType
                ? ((ParameterizedType) generic).getActualTypeArguments()[0] : Object.class;
        return client.call((Integer) serverId, request).thenApply(response -> {
            if (response.getCode() != RpcResponse.OK) {
                throw new RpcException(response.getCode(), response.getMessage());
            }
            return resultType == Void.class ? null : RpcJson.convert(response.getData(), resultType);
        });
    }

    private int routeIndex(Method method) {
        int found = -1;
        Annotation[][] parameters = method.getParameterAnnotations();
        for (int i = 0; i < parameters.length; i++) {
            for (Annotation annotation : parameters[i]) {
                if (annotation instanceof RpcRouteParam) {
                    if (found != -1) { throw new IllegalStateException("Multiple @RpcRouteParam parameters"); }
                    found = i;
                }
            }
        }
        return found;
    }
}
