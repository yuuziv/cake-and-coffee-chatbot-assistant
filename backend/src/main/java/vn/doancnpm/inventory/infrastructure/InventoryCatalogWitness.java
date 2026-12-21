package vn.doancnpm.inventory.infrastructure;

import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import vn.doancnpm.inventory.domain.InventoryProblem;

/** Phase0 A: finite RR scalar witness, then complete parent SHARE NOWAIT before any new effect.
 * Never enters C/Cart/Recipe services; no potentially cyclic Catalog wait is permitted. */
@Component
public class InventoryCatalogWitness {
    public record Parent(String table,UUID id,Map<String,Object> value) {
        @Override public String toString(){return "CatalogParent[restricted]";}
    }
    private final JdbcTemplate jdbc;
    private static final Map<String,String> COLUMNS=Map.of(
        "products","id,version,type", "product_variants","id,product_id,version,active",
        "measurement_units","id,version,dimension", "ingredients","id,unit_id,version,active");
    public InventoryCatalogWitness(JdbcTemplate jdbc){this.jdbc=jdbc;}
    private Map<String,Object> row(String table,UUID id,boolean lock) {
        String columns=COLUMNS.get(table);if(columns==null)throw new IllegalStateException("Invalid parent kind");
        var rows=jdbc.queryForList("SELECT "+columns+" FROM "+table+" WHERE id=?"+(lock?" FOR SHARE NOWAIT":""),id);
        if(rows.isEmpty())throw InventoryProblem.missing();return Collections.unmodifiableMap(rows.getFirst());
    }
    public List<Parent> prepare(List<Map<String,Object>> lines) {
        Map<String,SortedSet<UUID>> keys=new LinkedHashMap<>();
        for(String table:List.of("products","product_variants","measurement_units","ingredients"))keys.put(table,new TreeSet<>(Comparator.comparing(UUID::toString)));
        for(var line:lines) {
            keys.get("measurement_units").add((UUID)line.get("unit_id"));
            if(line.get("ingredient_id")!=null)keys.get("ingredients").add((UUID)line.get("ingredient_id"));
            else {
                UUID variant=(UUID)line.get("variant_id");keys.get("product_variants").add(variant);
                keys.get("products").add((UUID)row("product_variants",variant,false).get("product_id"));
            }
        }
        var result=new ArrayList<Parent>();keys.forEach((table,ids)->ids.forEach(id->result.add(new Parent(table,id,row(table,id,false)))));return List.copyOf(result);
    }
    public void lockAndMatch(List<Parent> parents) {
        for(var parent:parents)if(!row(parent.table(),parent.id(),true).equals(parent.value()))throw InventoryProblem.stale();
    }
}
