package vn.doancnpm.ownersecurity;
public class OwnerSecurityProblem extends RuntimeException {
 public final int status;public final String code;
 public OwnerSecurityProblem(int status,String code){super(code);this.status=status;this.code=code;}
}
