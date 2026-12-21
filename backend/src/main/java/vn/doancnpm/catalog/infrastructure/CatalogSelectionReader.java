package vn.doancnpm.catalog.infrastructure;

import jakarta.persistence.EntityManager;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import vn.doancnpm.catalog.application.CatalogProblem;
import vn.doancnpm.catalog.application.CatalogViews.*;
import vn.doancnpm.catalog.domain.Money;
import java.util.*;
import static vn.doancnpm.catalog.domain.CatalogTypes.*;

/** Read fresh authoritative rows even when a caller's JPA persistence context contains older entities. */
@Repository
public class CatalogSelectionReader {
    public record Base(UUID productId,String productName,ProductType type,String status,long productVersion,UUID categoryId,boolean categoryActive,long categoryVersion,
        UUID variantId,String variantName,boolean variantActive,long variantVersion,long price,boolean deliveryEnabled) {}
    public record RecipeReference(UUID currentVersionId,long version) {}
    public record State(Base base,List<GroupView> groups,List<ExclusionView> exclusions,RecipeReference recipe) {}
    private final JdbcTemplate jdbc;private final EntityManager em;
    public CatalogSelectionReader(JdbcTemplate jdbc,EntityManager em) {this.jdbc=jdbc;this.em=em;}
    public State lock(UUID variantId) {
        return read(variantId, true);
    }
    public State preview(UUID variantId) { return read(variantId, false); }
    private State read(UUID variantId, boolean locked) {
        if (locked) em.flush();
        Base base=jdbc.query("""
            SELECT p.id product_id,p.name product_name,p.type,p.status,p.version product_version,c.id category_id,c.active category_active,c.version category_version,
                   v.id variant_id,v.name variant_name,v.active variant_active,v.version variant_version,v.price_vnd,p.delivery_enabled
            FROM product_variants v JOIN products p ON p.id=v.product_id JOIN categories c ON c.id=p.category_id
            WHERE v.id=?
            """ + (locked ? " FOR SHARE OF p,c,v" : ""),(rs,n)->new Base(rs.getObject("product_id",UUID.class),rs.getString("product_name"),ProductType.valueOf(rs.getString("type")),rs.getString("status"),rs.getLong("product_version"),
                rs.getObject("category_id",UUID.class),rs.getBoolean("category_active"),rs.getLong("category_version"),rs.getObject("variant_id",UUID.class),rs.getString("variant_name"),
                rs.getBoolean("variant_active"),rs.getLong("variant_version"),rs.getLong("price_vnd"),rs.getBoolean("delivery_enabled")),variantId).stream().findFirst().orElseThrow(CatalogProblem::missing);
        var recipe=jdbc.query("SELECT current_version_id,version FROM recipes WHERE variant_id=?" + (locked ? " FOR SHARE" : ""),
            (rs,n)->new RecipeReference(rs.getObject(1,UUID.class),rs.getLong(2)),variantId).stream().findFirst().orElse(null);
        Map<UUID,List<ValueView>> values=new HashMap<>();
        jdbc.query("SELECT v.* FROM option_values v JOIN option_groups g ON g.id=v.group_id WHERE v.variant_id=? AND v.active AND g.active ORDER BY v.sort_order,v.id",rs->{
            values.computeIfAbsent(rs.getObject("group_id",UUID.class),key->new ArrayList<>()).add(new ValueView(rs.getObject("id",UUID.class),rs.getString("name"),Money.format(rs.getLong("surcharge_vnd")),rs.getInt("max_quantity"),true,rs.getInt("sort_order")));
        },variantId);
        List<GroupView> groups=jdbc.query("SELECT * FROM option_groups WHERE variant_id=? AND active ORDER BY sort_order,id",(rs,n)->{
            UUID id=rs.getObject("id",UUID.class);
            return new GroupView(id,rs.getString("name"),OptionMode.valueOf(rs.getString("mode")),rs.getInt("min_selections"),rs.getInt("max_selections"),rs.getObject("max_text_length",Integer.class),
                Money.format(rs.getLong("text_surcharge_vnd")),true,rs.getInt("sort_order"),List.copyOf(values.getOrDefault(id,List.of())));
        },variantId);
        List<ExclusionView> exclusions=jdbc.query("SELECT first_value_id,second_value_id FROM option_exclusions WHERE variant_id=?",(rs,n)->new ExclusionView(rs.getObject(1,UUID.class),rs.getObject(2,UUID.class)),variantId);
        return new State(base,List.copyOf(groups),List.copyOf(exclusions),recipe);
    }
}
