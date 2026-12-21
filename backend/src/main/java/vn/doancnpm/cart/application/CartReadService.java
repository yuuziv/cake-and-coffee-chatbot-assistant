package vn.doancnpm.cart.application;

import java.util.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.*;
import vn.doancnpm.cart.domain.*;
import vn.doancnpm.cart.infrastructure.CartStore;
import vn.doancnpm.catalog.application.*;
import vn.doancnpm.catalog.domain.Money;
import static vn.doancnpm.cart.application.CartViews.*;

@Service
public class CartReadService {
    private final CartStore store;
    private final CatalogSelectionService catalog;
    public CartReadService(CartStore store,CatalogSelectionService catalog) { this.store=store;this.catalog=catalog; }
    @Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ)
    public View current(CartSession.Owner owner) {
        var view=view(store.find(owner.user(),owner.binding()));
        if(owner.pending()!=null&&pending(owner)) view=view.pending(view(store.get(owner.pending().source(),false)));
        return view;
    }
    public boolean pending(CartSession.Owner owner) {
        if(owner.pending()==null) return false;
        return Boolean.TRUE.equals(store.jdbc().queryForObject("SELECT EXISTS(SELECT 1 FROM cart_merge_intents WHERE source_cart_id=? AND user_id=? AND consumed_at IS NULL)",Boolean.class,owner.pending().source(),owner.user()));
    }
    public View view(CartStore.Root root) {
        if(root==null) return new View(null,"0","ACTIVE",List.of(),List.of(),"0","NOT_RESERVED",null);
        if(!root.state().equals("ACTIVE")||(root.userId()!=null&&!root.expiresAt().isAfter(store.jdbc().queryForObject("SELECT clock_timestamp()",java.sql.Timestamp.class).toInstant())))
            return new View(null,"0","EXPIRED",List.of(),List.of(new Issue(null,"CART_EXPIRED")),"0","NOT_RESERVED",null);
        var lines=new ArrayList<Line>();var issues=new ArrayList<Issue>();long total=0;boolean valid=true;
        for(var item:store.items(root.id())) {
            Pricing current=null;
            try {
                var s=item.selection();var price=catalog.deliveryPreview(s.variantId(),s.choices(),s.texts());
                current=pricing(price,item.quantity());total=Money.add(total,Money.parse(current.lineTotalVnd()));
                if(!store.json(price).equals(store.json(item.saved()))) issues.add(new Issue(item.id(),"CATALOG_CHANGED"));
            } catch(CatalogProblem|ArithmeticException failure) { valid=false;issues.add(new Issue(item.id(),"STALE_SELECTION")); }
            lines.add(new Line(item.id(),item.variantId(),item.quantity(),item.selection(),pricing(item.saved(),item.quantity()),current,item.saved().productId()));
        }
        return new View(root.id(),Long.toString(root.version()),root.state(),List.copyOf(lines),List.copyOf(issues),valid?Money.format(total):null,"NOT_RESERVED",null);
    }
    public static Pricing pricing(CatalogSelectionService.PriceSnapshot p,int quantity) {
        return new Pricing(p.productName(),p.variantName(),p.basePriceVnd(),p.surchargeVnd(),p.unitPriceVnd(),Money.format(Money.multiply(Money.parse(p.unitPriceVnd()),quantity)));
    }
}
