package jforgame.rpc.protocol;

public class RpcResponse extends RpcMessage {
    private int code;
    private String message;
    private Object data;

    public int getCode() { return code; }
    public void setCode(int code) { this.code = code; }
    public String getMessage() { return message; }
    public void setMessage(String message) { this.message = message; }
    public Object getData() { return data; }
    public void setData(Object data) { this.data = data; }

    public static final int OK = 0;
    public static final int NOT_FOUND = 404;
    public static final int ERROR = 500;

    public static RpcResponse success(long requestId, Object data) {
        RpcResponse response = new RpcResponse();
        response.setRequestId(requestId);
        response.setData(data);
        response.setCode(OK);
        response.setMessage("OK");
        return response;
    }

    public static RpcResponse failure(long requestId, int code, String message) {
        RpcResponse response = success(requestId, null);
        response.setCode(code);
        response.setMessage(message);
        return response;
    }
}
