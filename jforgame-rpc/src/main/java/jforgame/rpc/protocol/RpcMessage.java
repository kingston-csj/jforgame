package jforgame.rpc.protocol;

import com.fasterxml.jackson.annotation.JsonIgnore;

public abstract class RpcMessage {
    private long requestId;
    @JsonIgnore
    private boolean compress;

    public long getRequestId() { return requestId; }
    public void setRequestId(long requestId) { this.requestId = requestId; }
    @JsonIgnore
    public boolean isCompress() { return compress; }
    @JsonIgnore
    public void setCompress(boolean compress) { this.compress = compress; }
}
