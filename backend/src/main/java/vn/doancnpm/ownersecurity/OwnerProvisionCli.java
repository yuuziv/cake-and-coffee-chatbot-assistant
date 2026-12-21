package vn.doancnpm.ownersecurity;

import java.util.*;
import java.nio.file.*;
import java.nio.charset.StandardCharsets;
import java.sql.*;
import org.springframework.security.crypto.argon2.Argon2PasswordEncoder;
import tools.jackson.databind.json.JsonMapper;

/** Internal one-time operator boundary. No Spring web bootstrap or secret output/storage. */
public final class OwnerProvisionCli {
 public static void main(String[] args){int result=run(args);if(result!=0)System.exit(result);}
 static int run(String[] args){
  try{
   if(args.length<2||args.length>3||!args[0].equals("--request")||args.length==3&&!args[2].equals("--password-stdin"))throw new IllegalArgumentException();
   Path file=Path.of(args[1]);if(Files.size(file)>8192)throw new IllegalArgumentException();var n=JsonMapper.builder().enable(tools.jackson.core.StreamReadFeature.STRICT_DUPLICATE_DETECTION).enable(tools.jackson.databind.DeserializationFeature.FAIL_ON_TRAILING_TOKENS).build().readTree(Files.readString(file,StandardCharsets.UTF_8));
   var keys=Set.of("storeId","userId","evidenceReference","approvalReference");if(!n.isObject()||n.size()!=4)throw new IllegalArgumentException();for(String k:keys)if(n.get(k)==null||!n.get(k).isString())throw new IllegalArgumentException();UUID shop=UUID.fromString(n.get("storeId").asString()),user=UUID.fromString(n.get("userId").asString());
   String url=required("DB_URL"),dbuser=required("DB_USER"),dbpassword=required("DB_PASSWORD");if(!url.startsWith("jdbc:postgresql:"))throw new IllegalArgumentException();
   try(var c=DriverManager.getConnection(url,dbuser,dbpassword)){
    try(var check=c.createStatement();var rows=check.executeQuery("SELECT CASE WHEN EXISTS(SELECT 1 FROM pg_roles WHERE rolname='doancnpm_owner_provisioner') THEN pg_has_role(session_user,'doancnpm_owner_provisioner','MEMBER') ELSE false END")){if(!rows.next()||!rows.getBoolean(1))throw new SecurityException();}
    String password;
    if(args.length==3){var reader=new java.io.InputStreamReader(System.in,StandardCharsets.UTF_8);var b=new StringBuilder();for(int x;(x=reader.read())!=-1&&x!='\n';){if(b.length()>=4096)throw new IllegalArgumentException();b.append((char)x);}password=b.toString();}
    else{var console=System.console();if(console==null)throw new IllegalArgumentException();char[] p=console.readPassword("Owner-exclusive initial credential (not administrator-known): ");password=new String(p);Arrays.fill(p,'\0');}
    OwnerSecurityPolicy.strong(password);String encoded="{argon2id}"+new Argon2PasswordEncoder(16,32,1,19456,2).encode(password);
    try(var q=c.prepareStatement("SELECT owner_initial_provision(?,?,?,?,?)")){q.setObject(1,shop);q.setObject(2,user);q.setString(3,n.get("evidenceReference").asString());q.setString(4,n.get("approvalReference").asString());q.setString(5,encoded);q.executeQuery().close();}
   }
   System.out.println("{\"code\":\"OWNER_PROVISIONED_ENROLLMENT_REQUIRED\"}");return 0;
  }catch(Exception failure){System.err.println("{\"code\":\"OWNER_PROVISIONING_DENIED\"}");return 1;}
 }
 private static String required(String name){String s=System.getenv(name);if(s==null||s.isBlank())throw new IllegalArgumentException();return s;}
}
