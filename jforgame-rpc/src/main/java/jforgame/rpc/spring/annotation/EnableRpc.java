package jforgame.rpc.spring.annotation;

import jforgame.rpc.spring.RpcConfiguration;
import org.springframework.context.annotation.Import;
import java.lang.annotation.*;

@Target(ElementType.TYPE)
@Retention(RetentionPolicy.RUNTIME)
@Documented
@Import(RpcConfiguration.class)
public @interface EnableRpc { }
