package vn.doancnpm.identity.security;

import java.nio.charset.StandardCharsets;
import java.util.concurrent.Semaphore;
import org.springframework.security.crypto.password.PasswordEncoder;
import vn.doancnpm.identity.application.*;

/** Process-wide cap for expensive hashes, including unknown-user timing protection. Never truncate. */
public final class ResourceBoundPasswordEncoder implements PasswordEncoder {
    private final PasswordEncoder delegate;
    private final Semaphore slots = new Semaphore(4);
    public ResourceBoundPasswordEncoder(PasswordEncoder delegate){this.delegate=delegate;}
    private <T>T bounded(java.util.function.Supplier<T> work){
        if(!slots.tryAcquire())throw new IdentityProblem(IdentityProblem.Code.RATE_LIMITED);
        try{return work.get();}finally{slots.release();}
    }
    @Override public String encode(CharSequence raw){PasswordPolicy.validate(raw==null?null:raw.toString());return bounded(()->delegate.encode(raw));}
    @Override public boolean matches(CharSequence raw,String encoded){
        if(raw==null||!PasswordPolicy.validLoginLength(raw.toString())||encoded==null)return false;
        // Legacy accounts never accepted >72 bytes. Do not invoke truncating bcrypt semantics.
        if(encoded.startsWith("{bcrypt}")&&raw.toString().getBytes(StandardCharsets.UTF_8).length>72)return false;
        if(!encoded.startsWith("{bcrypt}")&&!encoded.matches("\\{argon2id}\\$argon2id\\$v=19\\$m=19456,t=2,p=1\\$[A-Za-z0-9+/]{22}\\$[A-Za-z0-9+/]{43}"))return false;
        return bounded(()->delegate.matches(raw,encoded));
    }
    @Override public boolean upgradeEncoding(String encoded){return delegate.upgradeEncoding(encoded);}
}
