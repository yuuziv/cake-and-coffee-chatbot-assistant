package vn.doancnpm.mvp;
public class MvpProblem extends RuntimeException {
    private final int status; private final String code;
    public MvpProblem(int status,String code){super(code);this.status=status;this.code=code;}
    public int status(){return status;} public String code(){return code;}
    public static MvpProblem invalid(){return new MvpProblem(400,"MVP_INVALID_REQUEST");}
}
