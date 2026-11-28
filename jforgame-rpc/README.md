# jforgame-rpc

基于 Netty、Spring AOP、Jackson 和 Java GZIP 的异步游戏服 RPC，兼容 Java 8。

## 协议

所有整数使用网络字节序（大端）。固定头共 24 字节：

| 字段 | 字节 | 含义 |
| --- | ---: | --- |
| Magic | 8 | ASCII jforgame |
| Version | 1 | 当前为 1 |
| SerializeType | 1 | 1 = JSON |
| MessageType | 1 | 1 = 请求，2 = 响应 |
| CompressFlag | 1 | 0 = 无，1 = GZIP |
| RequestId | 8 | 客户端生成的 long |
| BodyLength | 4 | 线上消息体长度，压缩时为压缩后长度 |

消息体为 RpcRequest / RpcResponse 的 JSON。parameterTypes 是 Java 类型名称数组
（例如 int、java.lang.String、[I），服务端只匹配注册方法，不加载请求指定的类。
args 根据方法声明的泛型参数转换，响应 data 在 AOP 返回时转换为 CompletableFuture<T> 的 T。
请求 ID 在头部和 JSON 中必须一致。线上及解压后消息体均限制为 8 MiB。
解码器处理半包、粘包，并拒绝非法头部、未知版本、序列化类型和压缩标记。

## Spring 接入

在配置类添加 @EnableRpc，配置：
```properties
jforgame.rpc.server-id=1
jforgame.rpc.host=127.0.0.1
jforgame.rpc.port=9001
jforgame.rpc.timeout-millis=5000
```

提供一个 RpcServerResolver Bean，将 serverId 映射到 InetSocketAddress。
解析应来自内存配置，避免阻塞调用线程。未知 ID 可抛出异常或返回 null，
调用 future 会异常完成。多机部署时将 host 设为可绑定的内网地址。

```java
@RpcService("playerService")
public class PlayerService {
    @RpcRoute
    @RpcHandler(compress = true)
    public CompletableFuture<String> findName(@RpcRouteParam int serverId, long playerId) {
        return CompletableFuture.completedFuture("player-" + playerId);
    }
}
```

调用 Spring 注入的 PlayerService 代理：serverId 为当前服时执行本地方法，
否则客户端异步连接目标服并发送请求。不要使用同类内部直接调用触发路由；
Spring AOP 自调用不会经过代理。服务类和路由方法不可为 final。
不同服使用一致的服务名、方法签名和 DTO。所有路由方法返回 CompletableFuture<T>，
且必须同时标记 @RpcHandler；每个方法恰有一个 int/Integer @RpcRouteParam。
compress=true 同时压缩该方法发出的请求和服务端返回的响应。

只有 @RpcService 中的公共 @RpcHandler 实例方法会被注册。
服务端根据完整参数类型签名区分重载，支持普通返回值和 CompletionStage 异步返回值。
业务调用在独立执行器运行，不占用 Netty I/O 线程；游戏对象的线程归属仍需业务自行调度。
Spring 初始化时自动注册服务并启动监听，销毁时关闭连接、客户端和服务端。

## 直接使用

也可手动创建 RpcServiceRegistry、register(service)，再构建 RpcServer 并 start(address)。
使用 RpcClient(resolver, timeoutMillis).call(serverId, request) 返回 CompletableFuture<RpcResponse>。
直接调用时自行检查 response.code，AOP 会将非零 code 转为 RpcException。
客户端自动分配 requestId，支持连接复用、请求超时、断线异常完成及失败后的重新连接。
取消 future 仅清理本地等待，不会取消已送达远端的业务，也不会自动重试业务请求。
使用完成后 close 客户端及服务端。

本协议没有鉴权与 TLS，应运行在受控内网；不能直接暴露为公网服务。

验证：在仓库根目录运行 mvn -pl jforgame-rpc -am test。
