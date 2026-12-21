package vn.doancnpm.delivery.authority.application;

/** Future key custody is gated. E tests supply a real cryptographic adapter for synthetic data only. */
public interface AuthorityProtection {
    byte[] seal(String context, String plaintext);
    String open(String context, byte[] ciphertext);
    /** 512-bit keyed, domain-separated digest. Never an unkeyed low-entropy PII hash. */
    String mac(String domain, String canonical);
}
