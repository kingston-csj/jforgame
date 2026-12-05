package jforgame.socket.mina.server;

import jforgame.codec.MessageCodec;
import jforgame.socket.core.dispatch.ChainedMessageDispatcher;
import jforgame.socket.core.net.HostAndPort;
import jforgame.socket.core.protocol.message.MessageFactory;
import org.apache.mina.filter.codec.ProtocolCodecFactory;

import java.util.ArrayList;
import java.util.List;
/**
 * TCP server builder.
 * This class is used to build TCP server, providing operations such as setting server parameters, binding ports, and building server.
 */
public class TcpSocketServerBuilder {

    public static TcpSocketServerBuilder newBuilder() {
        return new TcpSocketServerBuilder();
    }

    List<HostAndPort> ipPortNodes = new ArrayList<>();

    int maxProtocolSize = 4096;

    MessageFactory messageFactory;

    MessageCodec messageCodec;

    ChainedMessageDispatcher socketIoDispatcher;

    ProtocolCodecFactory protocolCodecFactory;

    public TcpSocketServerBuilder setSocketIoDispatcher(ChainedMessageDispatcher socketIoDispatcher) {
        this.socketIoDispatcher = socketIoDispatcher;
        return this;
    }

    public TcpSocketServerBuilder setMessageFactory(MessageFactory messageFactory) {
        this.messageFactory = messageFactory;
        return this;
    }

    public TcpSocketServerBuilder setMessageCodec(MessageCodec messageCodec) {
        this.messageCodec = messageCodec;
        return this;
    }

    public TcpSocketServerBuilder bindingPort(HostAndPort node) {
        this.ipPortNodes.add(node);
        return this;
    }

    public TcpSocketServerBuilder setMaxProtocolSize(int maxProtocolSize) {
        this.maxProtocolSize = maxProtocolSize;
        return this;
    }

    public TcpSocketServerBuilder setProtocolCodecFactory(ProtocolCodecFactory protocolCodecFactory) {
        this.protocolCodecFactory = protocolCodecFactory;
        return this;
    }

    public TcpSocketServer build() {
        TcpSocketServer socketServer = new TcpSocketServer();
        if (socketIoDispatcher == null) {
            throw new IllegalArgumentException("socketIoDispatcher must not null");
        }
        if (messageFactory == null) {
            throw new IllegalArgumentException("messageFactory must not null");
        }
        if (messageCodec == null) {
            throw new IllegalArgumentException("messageCodec must not null");
        }
        if (ipPortNodes.isEmpty()) {
            throw new IllegalArgumentException("ipPortNodes must not be empty");
        }
        socketServer.nodesConfig = ipPortNodes;
        socketServer.messageFactory = messageFactory;
        socketServer.messageCodec = messageCodec;
        socketServer.socketIoDispatcher = socketIoDispatcher;
        socketServer.maxProtocolSize = maxProtocolSize;
        socketServer.protocolCodecFactory = protocolCodecFactory;

        return socketServer;
    }
    
    
}
