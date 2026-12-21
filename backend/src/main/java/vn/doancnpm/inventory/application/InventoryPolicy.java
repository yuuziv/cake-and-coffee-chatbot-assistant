package vn.doancnpm.inventory.application;

import java.util.UUID;

/** No live policy/keys/bootstrap/enable switch. Only disposable tests supply this port. */
public interface InventoryPolicy {
    record Settings(UUID fixedScope,UUID finishedUnitId) {
        public Settings {if(fixedScope==null||finishedUnitId==null)throw new IllegalArgumentException("Invalid engineering settings");}
    }
    Settings require();
    String mac(String domain,String canonical);
}
