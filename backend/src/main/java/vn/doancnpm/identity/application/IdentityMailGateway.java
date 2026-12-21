package vn.doancnpm.identity.application;

import vn.doancnpm.identity.domain.TokenPurpose;

/** A real adapter must deliver over its verified channel with bounded transport timeouts. */
public interface IdentityMailGateway {
    enum OwnerPurpose { ENROLL, CHANGE_CURRENT, CHANGE_NEW, RECOVERY_CODES, RECOVER, SECURITY_NOTICE }
    boolean available();
    default void sendOwner(String recipient,OwnerPurpose purpose,String code){throw new IdentityProblem(IdentityProblem.Code.DELIVERY_UNAVAILABLE);}
    void send(String recipient, TokenPurpose purpose, String opaqueToken);
}
