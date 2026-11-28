package jforgame.rpc.protocol;

public class RpcRequest extends RpcMessage {
    private String serviceName;
    private String methodName;
    private String[] parameterTypes;
    private Object[] args;

    public String getServiceName() { return serviceName; }
    public void setServiceName(String serviceName) { this.serviceName = serviceName; }
    public String getMethodName() { return methodName; }
    public void setMethodName(String methodName) { this.methodName = methodName; }
    public String[] getParameterTypes() { return parameterTypes; }
    public void setParameterTypes(String[] parameterTypes) { this.parameterTypes = parameterTypes; }
    public Object[] getArgs() { return args; }
    public void setArgs(Object[] args) { this.args = args; }
}
