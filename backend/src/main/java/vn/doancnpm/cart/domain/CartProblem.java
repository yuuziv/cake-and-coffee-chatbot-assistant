package vn.doancnpm.cart.domain;

public class CartProblem extends RuntimeException {
    private final int status;
    private final String code;
    public CartProblem(int status,String code) { super(code); this.status=status; this.code=code; }
    public int status() { return status; }
    public String code() { return code; }
    public static CartProblem invalid() { return new CartProblem(400,"INVALID_REQUEST"); }
    public static CartProblem conflict(String code) { return new CartProblem(409,code); }
}
