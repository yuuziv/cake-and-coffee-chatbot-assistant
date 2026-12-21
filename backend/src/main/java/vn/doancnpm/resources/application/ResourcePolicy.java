package vn.doancnpm.resources.application;

import java.util.UUID;

/** Default unavailable. No runtime synthetic switch, operational grants or key provisioning. */
public interface ResourcePolicy {
    record Settings(UUID fixedScope){public Settings{if(fixedScope==null)throw new IllegalArgumentException("Missing engineering scope");}}
    Settings require();
    String mac(String domain,String canonical);
}
