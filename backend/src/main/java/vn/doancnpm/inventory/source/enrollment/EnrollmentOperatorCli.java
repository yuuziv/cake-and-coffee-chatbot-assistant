package vn.doancnpm.inventory.source.enrollment;

import java.io.*;
import java.net.URI;
import java.nio.channels.Channels;
import java.nio.file.*;
import java.nio.file.attribute.PosixFilePermission;
import java.security.*;
import java.security.interfaces.EdECPublicKey;
import java.security.spec.X509EncodedKeySpec;
import java.sql.Timestamp;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.support.JdbcTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.core.StreamReadFeature;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.json.JsonMapper;
import vn.doancnpm.common.audit.BusinessAudit;
import vn.doancnpm.common.compatibility.SchemaCompatibility;
import vn.doancnpm.inventory.source.enrollment.EnrollmentCustody.*;
import vn.doancnpm.inventory.source.enrollment.EnrollmentManifest.Envelope;
import static vn.doancnpm.inventory.source.enrollment.EnrollmentProblem.Code.*;

/** Standalone operator entrypoint. Never starts SpringApplication, Flyway, HTTP or business cores.
 * Normal artifact has no OperatorProvider; installing reviewed external code is an explicit
 * deployment prerequisite. No test mode, default keys, target label bypass or provider class flag. */
public final class EnrollmentOperatorCli {
    private EnrollmentOperatorCli(){}
    private static final JsonMapper JSON=JsonMapper.builder().enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
            .enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES,DeserializationFeature.FAIL_ON_NULL_FOR_PRIMITIVES,
                    DeserializationFeature.FAIL_ON_MISSING_CREATOR_PROPERTIES,DeserializationFeature.FAIL_ON_TRAILING_TOKENS).build();
    public record Configuration(String version,UUID scope,UUID store,String rootPublicKeyFile,
            String providerConfiguration,String jdbcUrl,String schema,String databaseUser,UUID targetAuthorization){
        @Override public String toString(){return "EnrollmentOperatorConfiguration[restricted]";}
    }
    private static EnrollmentProblem problem(EnrollmentProblem.Code code){return new EnrollmentProblem(code);}
    private static byte[] file(Path path,int maximum,boolean privateFile){
        try{
            if(!Files.isRegularFile(path,LinkOption.NOFOLLOW_LINKS))throw problem(CONFIGURATION_UNAVAILABLE);
            String owner=Files.getOwner(path,LinkOption.NOFOLLOW_LINKS).getName();
            if(!owner.equals(System.getProperty("user.name"))&&!owner.equals("root"))throw problem(CONFIGURATION_UNAVAILABLE);
            var permissions=Files.getPosixFilePermissions(path,LinkOption.NOFOLLOW_LINKS);
            if(permissions.contains(PosixFilePermission.GROUP_WRITE)||permissions.contains(PosixFilePermission.OTHERS_WRITE)
                    ||privateFile&&(permissions.contains(PosixFilePermission.GROUP_READ)||permissions.contains(PosixFilePermission.OTHERS_READ)
                    ||permissions.contains(PosixFilePermission.GROUP_EXECUTE)||permissions.contains(PosixFilePermission.OTHERS_EXECUTE)))throw problem(CONFIGURATION_UNAVAILABLE);
            try(var channel=Files.newByteChannel(path,Set.of(StandardOpenOption.READ,LinkOption.NOFOLLOW_LINKS));var input=Channels.newInputStream(channel)){
                byte[] bytes=input.readNBytes(maximum+1);if(bytes.length>maximum)throw problem(INPUT_INVALID);return bytes;
            }
        }catch(EnrollmentProblem e){throw e;}catch(Exception e){throw problem(CONFIGURATION_UNAVAILABLE);}
    }
    private static Path relative(Path config,String value){if(value==null||value.isBlank())throw problem(CONFIGURATION_UNAVAILABLE);return config.getParent().resolve(value).normalize();}
    private static Configuration configuration(Path path){
        try{
            var c=JSON.readValue(file(path,16384,true),Configuration.class);
            if(!"1".equals(c.version())||c.scope()==null||c.store()==null||c.targetAuthorization()==null||c.jdbcUrl()==null
                    ||c.schema()==null||!c.schema().matches("[a-z][a-z0-9_]{0,62}")||c.databaseUser()==null||c.databaseUser().isBlank())throw problem(CONFIGURATION_UNAVAILABLE);
            if(!c.jdbcUrl().startsWith("jdbc:postgresql://"))throw problem(CONFIGURATION_UNAVAILABLE);
            var uri=URI.create(c.jdbcUrl().substring(5));
            if(uri.getHost()==null||uri.getPort()<1||uri.getRawUserInfo()!=null||uri.getFragment()!=null||uri.getPath()==null||!uri.getPath().matches("/[A-Za-z0-9_]+"))throw problem(CONFIGURATION_UNAVAILABLE);
            if(uri.getRawQuery()!=null)for(String pair:uri.getRawQuery().split("&")){
                String key=pair.split("=",2)[0];if(!Set.of("sslmode","sslrootcert").contains(key))throw problem(CONFIGURATION_UNAVAILABLE);
            }
            return c;
        }catch(EnrollmentProblem e){throw e;}catch(Exception e){throw problem(CONFIGURATION_UNAVAILABLE);}
    }
    private static PublicKey publicKey(Path path){
        try{
            byte[] bytes=file(path,8192,false);String text=new String(bytes,java.nio.charset.StandardCharsets.US_ASCII);
            if(text.startsWith("-----BEGIN PUBLIC KEY-----"))bytes=Base64.getMimeDecoder().decode(text.replace("-----BEGIN PUBLIC KEY-----","").replace("-----END PUBLIC KEY-----",""));
            var key=KeyFactory.getInstance("Ed25519").generatePublic(new X509EncodedKeySpec(bytes));
            if(!(key instanceof EdECPublicKey ed)||!ed.getParams().getName().equals("Ed25519"))throw problem(CONFIGURATION_UNAVAILABLE);return key;
        }catch(EnrollmentProblem e){throw e;}catch(Exception e){throw problem(CONFIGURATION_UNAVAILABLE);}
    }
    private static OperatorTarget target(JdbcTemplate jdbc,String schema){
        try{
            var r=jdbc.queryForMap("SELECT (SELECT system_identifier::text FROM pg_control_system()) system_id,d.oid::text database_oid,current_database() database_name,n.oid::text schema_oid,n.nspname schema_name,current_setting('server_version_num')::int/10000 pg_major FROM pg_database d CROSS JOIN pg_namespace n WHERE d.datname=current_database() AND n.nspname=?",schema);
            return new OperatorTarget((String)r.get("system_id"),(String)r.get("database_oid"),(String)r.get("database_name"),(String)r.get("schema_oid"),(String)r.get("schema_name"),((Number)r.get("pg_major")).intValue());
        }catch(Exception e){throw problem(TARGET_UNAVAILABLE);}
    }
    public static void main(String[] args){
        // Independent entrypoint: suppress JDBC/plugin framework logs; emit only our redacted JSON.
        if(org.slf4j.LoggerFactory.getILoggerFactory() instanceof ch.qos.logback.classic.LoggerContext logs)
            logs.getLogger(org.slf4j.Logger.ROOT_LOGGER_NAME).setLevel(ch.qos.logback.classic.Level.OFF);
        System.exit(run(args,System.getenv(),System.out));
    }
    static int run(String[] args,Map<String,String> environment,PrintStream output){
        String command=args.length==0?"unknown":args[0];
        try{
            if(args.length==1&&args[0].equals("--help")){
                output.println("{\"commands\":[\"dry-run\",\"import\",\"status\"],\"options\":[\"--config\",\"--packet\"],\"credentialEnvironment\":\"DOANCNPM_ENROLLMENT_DB_PASSWORD\"}");return 0;
            }
            if(!Set.of("dry-run","import","status").contains(command)||args.length!=5)throw problem(INPUT_INVALID);
            var options=new HashMap<String,String>();
            for(int i=1;i<args.length;i+=2)if(!Set.of("--config","--packet").contains(args[i])||options.put(args[i],args[i+1])!=null)throw problem(INPUT_INVALID);
            if(options.size()!=2)throw problem(INPUT_INVALID);
            Path configPath=Path.of(options.get("--config")).toAbsolutePath().normalize();var c=configuration(configPath);
            var root=publicKey(relative(configPath,c.rootPublicKeyFile()));Path providerConfig=relative(configPath,c.providerConfiguration());file(providerConfig,65536,true);
            var request=new OperatorRequest(c.scope(),c.store(),OfflineEnrollmentVerifier.sha256(Base64.getEncoder().encodeToString(root.getEncoded())),c.jdbcUrl(),c.schema(),c.databaseUser(),c.targetAuthorization(),providerConfig);
            var providers=ServiceLoader.load(OperatorProvider.class).iterator();if(!providers.hasNext())throw problem(CONFIGURATION_UNAVAILABLE);
            var provider=providers.next();if(providers.hasNext())throw problem(CONFIGURATION_UNAVAILABLE);
            provider.authorizeConnection(request); // No requested-target connection before independent authorization.
            String password=environment.get("DOANCNPM_ENROLLMENT_DB_PASSWORD");if(password==null||password.isEmpty())throw problem(CONFIGURATION_UNAVAILABLE);
            var datasource=new DriverManagerDataSource(c.jdbcUrl(),c.databaseUser(),password);var properties=new Properties();properties.setProperty("currentSchema",c.schema());properties.setProperty("connectTimeout","5");properties.setProperty("socketTimeout","20");datasource.setConnectionProperties(properties);
            var jdbc=new JdbcTemplate(datasource);var manager=new JdbcTransactionManager(datasource);
            Runnable guard=()->{
                var actual=target(jdbc,c.schema());if(actual.postgresMajor()!=17)throw problem(TARGET_UNAUTHORIZED);
                provider.requireAuthorizedTarget(request,actual,jdbc,jdbc.queryForObject("SELECT clock_timestamp()",Timestamp.class).toInstant());
            };
            new TransactionTemplate(manager).executeWithoutResult(tx->guard.run());
            var custody=provider.bind(request,jdbc);if(custody==null)throw problem(CONFIGURATION_UNAVAILABLE);
            var verifier=new OfflineEnrollmentVerifier(c.scope(),c.store(),root,custody);
            Envelope packet;
            try{packet=JSON.readValue(file(Path.of(options.get("--packet")).toAbsolutePath(),131072,true),Envelope.class);}catch(EnrollmentProblem e){throw e;}catch(Exception e){throw problem(INPUT_INVALID);}
            var importer=new VerifiedEnrollmentImporter(jdbc,verifier,new BusinessAudit(jdbc),new SchemaCompatibility(),manager,guard);
            var result=switch(command){case "import"->importer.importEnvelope(packet);case "dry-run"->importer.validateEnvelope(packet);default->importer.statusEnvelope(packet);};
            output.println(JSON.writeValueAsString(Map.of("ok",true,"command",command,"occurrence",result.occurrence().toString(),"revision",result.revision(),"replay",result.replay(),"persistentWrites",command.equals("import")&&!result.replay())));return 0;
        }catch(EnrollmentProblem failure){output.println("{\"ok\":false,\"code\":\""+failure.code()+"\"}");return 2;}
        catch(Exception|ServiceConfigurationError|LinkageError failure){output.println("{\"ok\":false,\"code\":\"CONFIGURATION_UNAVAILABLE\"}");return 2;}
    }
}
