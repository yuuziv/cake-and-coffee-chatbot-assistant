package vn.doancnpm.orderrequest;
import java.util.*;
import java.math.BigDecimal;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.doancnpm.catalog.application.CatalogConsistencyGuard;
import vn.doancnpm.cart.domain.CartSelection;
import vn.doancnpm.identity.application.IdentityWriteFence;
import vn.doancnpm.common.audit.BusinessAudit;
@Service
public class OptionBomService {
 private final JdbcTemplate db;private final IdentityWriteFence identity;private final CatalogConsistencyGuard guard;private final BusinessAudit audit;
 public OptionBomService(JdbcTemplate db,IdentityWriteFence identity,CatalogConsistencyGuard guard,BusinessAudit audit){this.db=db;this.identity=identity;this.guard=guard;this.audit=audit;}
 public record Line(UUID ingredientId,UUID unitId,String quantity){}
 public record Input(String expectedVersion,boolean active,List<Line> lines,String reason){}
 private List<Map<String,Object>> lines(UUID recipe,UUID option){return db.queryForList("SELECT ingredient_id,unit_id,quantity FROM mvp_option_boms WHERE recipe_version_id=? AND option_value_id=? ORDER BY ingredient_id",recipe,option).stream().map(r->Map.<String,Object>of("ingredientId",r.get("ingredient_id").toString(),"unitId",r.get("unit_id").toString(),"quantity",((BigDecimal)r.get("quantity")).stripTrailingZeros().toPlainString())).toList();}
 @Transactional public Map<String,Object> read(Authentication a,UUID recipe,UUID option){identity.lock(a,Set.of());identity.requirePermission(a,"CATALOG_MANAGE");guard.shared();var rows=db.queryForList("SELECT version::text version,active FROM mvp_option_bom_sets WHERE recipe_version_id=? AND option_value_id=?",recipe,option);if(rows.size()!=1)throw new OrderRequestProblem(404,"NOT_FOUND");var result=new HashMap<>(rows.getFirst());result.put("lines",lines(recipe,option));return result;}
 @Transactional public Map<String,Object> configure(Authentication a,UUID recipe,UUID option,Input in){
  guard.exclusive(a);long expected=CartSelection.version(in.expectedVersion());
  String reason=in.reason()==null||in.reason().isBlank()?"CATALOG_OPTION_BOM_CONFIGURED":in.reason().strip();
  if(in.lines()==null||in.lines().isEmpty()||in.lines().size()>50||reason.length()<3||reason.length()>500||reason.codePoints().anyMatch(Character::isISOControl))throw OrderRequestProblem.invalid();
  if(!db.queryForObject("SELECT EXISTS(SELECT 1 FROM recipes r JOIN recipe_versions v ON v.id=r.current_version_id JOIN option_groups g ON g.variant_id=r.variant_id JOIN option_values o ON o.group_id=g.id WHERE v.id=? AND v.status='PUBLISHED' AND o.id=? AND o.active AND g.active)",Boolean.class,recipe,option))throw new OrderRequestProblem(422,"MVP_RECIPE_UNAVAILABLE");
  var normalized=new TreeMap<String,Map<String,Object>>();
  for(var l:in.lines()){
   if(l.ingredientId()==null||l.unitId()==null||l.quantity()==null||!l.quantity().matches("(?:0|[1-9][0-9]{0,11})(?:[.][0-9]{1,6})?"))throw OrderRequestProblem.invalid();BigDecimal q=new BigDecimal(l.quantity());if(q.signum()<=0)throw OrderRequestProblem.invalid();
   if(!db.queryForObject("SELECT EXISTS(SELECT 1 FROM ingredients WHERE id=? AND unit_id=? AND active)",Boolean.class,l.ingredientId(),l.unitId()))throw new OrderRequestProblem(422,"MVP_RECIPE_UNIT_DRIFT");
   if(normalized.put(l.ingredientId().toString(),Map.of("ingredientId",l.ingredientId().toString(),"unitId",l.unitId().toString(),"quantity",q.stripTrailingZeros().toPlainString()))!=null)throw OrderRequestProblem.invalid();
  }
  var rows=db.queryForList("SELECT version FROM mvp_option_bom_sets WHERE recipe_version_id=? AND option_value_id=? FOR UPDATE",recipe,option);
  long version=rows.isEmpty()?0:((Number)rows.getFirst().get("version")).longValue();if(version!=expected)throw new OrderRequestProblem(409,"CONFIGURATION_CONFLICT");
  if(version==0){db.update("INSERT INTO mvp_option_bom_sets(recipe_version_id,option_value_id,version,active,line_count,changed_by,reason) VALUES (?,?,1,?,?,?,?)",recipe,option,in.active(),normalized.size(),identity.actor(a),reason);for(var line:normalized.values())db.update("INSERT INTO mvp_option_boms(recipe_version_id,option_value_id,ingredient_id,unit_id,quantity) VALUES (?,?,?,?,?)",recipe,option,UUID.fromString((String)line.get("ingredientId")),UUID.fromString((String)line.get("unitId")),new BigDecimal((String)line.get("quantity")));}
  else{if(!lines(recipe,option).equals(new ArrayList<>(normalized.values())))throw new OrderRequestProblem(409,"IMMUTABLE_BOM_REQUIRES_NEW_RECIPE");db.update("UPDATE mvp_option_bom_sets SET version=version+1,active=?,changed_by=?,reason=? WHERE recipe_version_id=? AND option_value_id=?",in.active(),identity.actor(a),reason,recipe,option);}
  audit.record(identity.actor(a),"CATALOG_OPTION_BOM_CONFIGURED","OPTION_BOM",option,reason);return read(a,recipe,option);
 }
}
