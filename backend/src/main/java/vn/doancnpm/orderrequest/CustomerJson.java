package vn.doancnpm.orderrequest;
import java.util.*;
import tools.jackson.databind.JsonNode;
final class CustomerJson {
 private CustomerJson(){}
 static void keys(JsonNode node,Set<String> required,Set<String> optional){int found=0;for(String k:required){if(!node.has(k))throw OrderRequestProblem.invalid();found++;}for(String k:optional)if(node.has(k))found++;if(found!=node.size())throw OrderRequestProblem.invalid();}
 static String text(JsonNode node,String key){return OrderRequestController.text(node,key);}
 static String optional(JsonNode node,String key){return node.hasNonNull(key)?text(node,key):"";}
 static UUID uuid(JsonNode node,String key){String value=text(node,key);if(!value.matches("[a-fA-F0-9]{8}-[a-fA-F0-9]{4}-[a-fA-F0-9]{4}-[a-fA-F0-9]{4}-[a-fA-F0-9]{12}"))throw OrderRequestProblem.invalid();return UUID.fromString(value);}
}
