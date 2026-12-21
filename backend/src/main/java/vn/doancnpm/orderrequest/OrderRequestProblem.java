package vn.doancnpm.orderrequest;

public final class OrderRequestProblem extends RuntimeException {
    private final int status;
    private final String code;
    public OrderRequestProblem(int status,String code) {super(code);this.status=status;this.code=code;}
    public int status(){return status;}
    public String code(){return code;}
    public static OrderRequestProblem invalid(){return new OrderRequestProblem(400,"INVALID_REQUEST");}
}
