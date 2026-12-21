package vn.doancnpm.identity.application;

import java.nio.charset.StandardCharsets;

/** Provisional owner policy: nonempty, verbatim Unicode; byte bound is technical, not strength scoring. */
public final class PasswordPolicy {
    public static final int MAX_UTF8_BYTES = 4096;
    private PasswordPolicy() {}
    public static void validate(String password) {
        if (password == null || password.isEmpty()) throw new IdentityProblem(IdentityProblem.Code.INVALID_REQUEST);
        if (password.length()>MAX_UTF8_BYTES || password.getBytes(StandardCharsets.UTF_8).length>MAX_UTF8_BYTES)
            throw new IdentityProblem(IdentityProblem.Code.PASSWORD_TOO_LARGE);
        for(int i=0;i<password.length();i++) {
            char c=password.charAt(i);
            if(Character.isHighSurrogate(c)) {
                if(++i>=password.length() || !Character.isLowSurrogate(password.charAt(i))) throw new IdentityProblem(IdentityProblem.Code.INVALID_REQUEST);
            } else if(Character.isLowSurrogate(c)) throw new IdentityProblem(IdentityProblem.Code.INVALID_REQUEST);
        }
    }
    public static boolean validLoginLength(String password) {
        try {validate(password);return true;} catch(IdentityProblem invalid){return false;}
    }
}
