package vn.doancnpm.inventory.source;

import java.sql.SQLException;
import java.util.*;
import org.flywaydb.core.api.FlywayException;
import org.flywaydb.core.api.callback.*;
import org.springframework.stereotype.Component;

/** Deployment safety only: no schema write, activation, privilege or trust-root bootstrap.
 * Old optional migrations commit separately: reject unsupported mixtures BEFORE any migration,
 * rather than letting later predecessor checks discover a partially applied sequence. */
@Component
public final class SourceTrustMigrationGuard implements Callback {
    private static final String NORMAL="classpath:db/migration",ISSUER="classpath:db/source-issuer",TRUST="classpath:db/source-trust";
    @Override public String getCallbackName(){return "inventory-source-trust-migration-guard";}
    @Override public boolean supports(Event event,Context context){return event==Event.BEFORE_MIGRATE;}
    @Override public boolean canHandleInTransaction(Event event,Context context){return true;}
    @Override public void handle(Event event,Context context){
        var config=context.getConfiguration();
        var paths=new HashSet<String>();for(var location:config.getLocations())paths.add(location.getDescriptor());
        boolean requested=paths.contains(ISSUER)||paths.contains(TRUST);
        try{
            String schema=config.getDefaultSchema();if(schema==null)schema=context.getConnection().getSchema();
            String table="\""+schema.replace("\"","\"\"")+"\".\""+config.getTable().replace("\"","\"\"")+"\"";
            boolean exists;
            try(var q=context.getConnection().prepareStatement("SELECT to_regclass(?) IS NOT NULL")){
                q.setString(1,table);try(var rows=q.executeQuery()){rows.next();exists=rows.getBoolean(1);}
            }
            boolean installed=false,optional=false,trustInstalled=false;
            if(exists)try(var q=context.getConnection().createStatement();var rows=q.executeQuery("SELECT version FROM "+table+" WHERE success")){
                while(rows.next()){
                    String version=rows.getString(1);
                    if("24".equals(version)||"25".equals(version))installed=true;
                    if("25".equals(version))trustInstalled=true;
                    if(version!=null&&version.matches("1[2-9]|2[0-3]"))optional=true;
                }
            }
            if(!requested&&!installed)return; // Existing normal/optional deployments are unchanged.
            Set<String> allowed=paths.contains(TRUST)||trustInstalled?Set.of(NORMAL,ISSUER,TRUST):Set.of(NORMAL,ISSUER);
            if(optional||config.isOutOfOrder()||!paths.equals(allowed)||!config.getTable().equals("flyway_schema_history"))
                throw new FlywayException("Separate reviewed source-issuer migration deployment required");
        }catch(SQLException failure){throw new FlywayException("Source-issuer migration predecessor unavailable",failure);}
    }
}
