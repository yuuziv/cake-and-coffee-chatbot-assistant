package vn.doancnpm.cart.infrastructure;

import java.sql.*;
import java.time.Instant;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import tools.jackson.databind.json.JsonMapper;
import vn.doancnpm.cart.domain.*;
import vn.doancnpm.catalog.application.CatalogSelectionService.PriceSnapshot;

@Repository
public class CartStore {
    public record Root(UUID id,UUID userId,UUID binding,String state,long version,Instant expiresAt) {}
    public record Item(UUID id,UUID cartId,UUID variantId,int quantity,CartSelection selection,String fingerprint,PriceSnapshot saved) {}
    public record Creation(Root root,boolean created) {}
    private final JdbcTemplate jdbc;
    private final JsonMapper json=JsonMapper.builder().build();
    public CartStore(JdbcTemplate jdbc) { this.jdbc=jdbc; }
    public String json(Object value) { return json.writeValueAsString(value); }
    public <T> T decode(String text,Class<T> type) { return json.readValue(text,type); }
    public JdbcTemplate jdbc() { return jdbc; }
    public Root find(UUID user,UUID binding) {
        if(user==null&&binding==null) return null;
        return jdbc.query("SELECT * FROM carts WHERE state='ACTIVE' AND "+(user!=null?"user_id=?":"guest_binding=?"),this::root,user!=null?user:binding).stream().findFirst().orElse(null);
    }
    public Root get(UUID id,boolean lock) {
        return jdbc.query("SELECT * FROM carts WHERE id=?"+(lock?" FOR UPDATE":""),this::root,id).stream().findFirst().orElse(null);
    }
    private Root root(ResultSet rs,int n) throws SQLException {
        return new Root(rs.getObject("id",UUID.class),rs.getObject("user_id",UUID.class),rs.getObject("guest_binding",UUID.class),rs.getString("state"),rs.getLong("version"),rs.getTimestamp("expires_at").toInstant());
    }
    public Creation create(UUID user,UUID binding) {
        UUID id=UUID.randomUUID();
        int count=jdbc.update("INSERT INTO carts(id,user_id,guest_binding,expires_at) VALUES (?,?,?,clock_timestamp()+INTERVAL '"+(user==null?"7 days":"30 days")+"') ON CONFLICT DO NOTHING",id,user,binding);
        return new Creation(find(user,binding),count==1);
    }
    public List<Item> items(UUID cart) {
        return jdbc.query("SELECT * FROM cart_items WHERE cart_id=? ORDER BY id",(rs,n)->new Item(rs.getObject("id",UUID.class),cart,rs.getObject("variant_id",UUID.class),rs.getInt("quantity"),
            decode(rs.getString("canonical_selection"),CartSelection.class),rs.getString("fingerprint"),decode(rs.getString("last_snapshot"),PriceSnapshot.class)),cart);
    }
    public void save(UUID cart,UUID id,CartSelection selection,int quantity,PriceSnapshot price) {
        jdbc.update("INSERT INTO cart_items(id,cart_id,variant_id,quantity,canonical_selection,fingerprint,last_snapshot) VALUES (?,?,?,?,?::jsonb,?,?::jsonb) "+
            "ON CONFLICT(id) DO UPDATE SET quantity=excluded.quantity,canonical_selection=excluded.canonical_selection,fingerprint=excluded.fingerprint,last_snapshot=excluded.last_snapshot,validated_at=clock_timestamp()",
            id,cart,selection.variantId(),quantity,selection.encoded(),selection.fingerprint(),json(price));
    }
    public void touch(Root root) {
        int changed=jdbc.update("UPDATE carts SET version=version+1,updated_at=clock_timestamp(),expires_at=clock_timestamp()+INTERVAL '"+(root.userId()==null?"7 days":"30 days")+"' WHERE id=? AND version=? AND state='ACTIVE'",root.id(),root.version());
        if(changed!=1) throw CartProblem.conflict("CART_STALE");
    }
}
