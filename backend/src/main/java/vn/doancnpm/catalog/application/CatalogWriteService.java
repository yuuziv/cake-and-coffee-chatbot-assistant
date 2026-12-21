package vn.doancnpm.catalog.application;

import jakarta.persistence.EntityManager;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.doancnpm.catalog.domain.*;
import vn.doancnpm.catalog.infrastructure.*;
import vn.doancnpm.common.audit.BusinessAudit;
import vn.doancnpm.identity.application.PermissionService;
import java.time.Clock;
import java.util.*;
import static vn.doancnpm.catalog.domain.CatalogTypes.*;
import static vn.doancnpm.catalog.application.CatalogInputs.*;
import static vn.doancnpm.catalog.application.CatalogViews.*;

@Service @Transactional
@PreAuthorize("@permissionService.has(authentication, 'CATALOG_MANAGE')")
public class CatalogWriteService {
    private final CatalogConsistencyGuard guard;
    private final ProductRepository products; private final CategoryRepository categories; private final VariantRepository variants;
    private final CatalogRules rules; private final EntityManager em; private final PermissionService permissions; private final BusinessAudit audit; private final Clock clock;
    public CatalogWriteService(ProductRepository products,CategoryRepository categories,VariantRepository variants,CatalogRules rules,EntityManager em,PermissionService permissions,BusinessAudit audit,Clock clock,CatalogConsistencyGuard guard) {
        this.guard=guard;
        this.products=products;this.categories=categories;this.variants=variants;this.rules=rules;this.em=em;this.permissions=permissions;this.audit=audit;this.clock=clock;
    }
    public CategoryView createCategory(CategoryInput input,Authentication auth) {
        guard.exclusive(auth);
        Category c=categories.saveAndFlush(new Category(input.name(),input.slug(),input.active(),clock.instant()));
        record(auth,"CATEGORY_CREATED",c.getId(),input.reason());return CatalogViews.category(c);
    }
    public CategoryView editCategory(UUID id,CategoryInput input,Authentication auth) {
        guard.exclusive(auth);
        Category c=categories.locked(id).orElseThrow(CatalogProblem::missing);CatalogRules.expected(c,input.version());
        c.revise(input.name(),input.slug(),input.active());products.flush();record(auth,"CATEGORY_UPDATED",id,input.reason());return CatalogViews.category(c);
    }
    public StaffProduct createProduct(CreateProduct input,Authentication auth) {
        guard.exclusive(auth);
        Product p=products.saveAndFlush(new Product(category(input.categoryId()),input.name(),input.slug(),input.description(),input.type(),permissions.actor(auth),clock.instant()));
        record(auth,"PRODUCT_CREATED",p.getId(),input.reason());return staff(p);
    }
    public StaffProduct editProduct(UUID id,EditProduct input,Authentication auth) {
        guard.exclusive(auth);
        Product p=locked(id,input.version());p.revise(category(input.categoryId()),input.name(),input.slug(),input.description());
        if (input.deliveryEnabled()!=null) {
            if (input.deliveryEnabled()) {
                if (p.getType()!=ProductType.MADE_TO_ORDER_DRINK || p.getStatus()!=ProductStatus.PUBLISHED)
                    throw CatalogProblem.conflict();
                rules.validate(p,true);
            }
            p.setDeliveryEnabled(input.deliveryEnabled());
        }
        return finish(p,auth,"PRODUCT_UPDATED",id,input.reason());
    }
    public StaffProduct publish(UUID id,Transition input,Authentication auth) {
        guard.exclusive(auth);
        Product p=locked(id,input.version());if(p.getStatus()==ProductStatus.PUBLISHED) throw CatalogProblem.conflict();
        rules.validate(p,true);p.publish();return finish(p,auth,"PRODUCT_PUBLISHED",id,input.reason());
    }
    public StaffProduct unpublish(UUID id,Transition input,Authentication auth) {
        guard.exclusive(auth);
        Product p=locked(id,input.version());if(p.getStatus()!=ProductStatus.PUBLISHED) throw CatalogProblem.conflict();
        p.unpublish();return finish(p,auth,"PRODUCT_UNPUBLISHED",id,input.reason());
    }
    public StaffProduct createVariant(UUID productId,VariantInput input,Authentication auth) {
        guard.exclusive(auth);
        Product p=locked(productId,input.version());if(p.getVariants().size()>=50) throw CatalogProblem.invalid();
        Variant v=new Variant(p,input.sku(),input.name(),CatalogRules.money(input.priceVnd()),input.active(),clock.instant());em.persist(v);p.addVariant(v);
        return finish(p,auth,"VARIANT_CREATED",v.getId(),input.reason());
    }
    public StaffProduct editVariant(UUID variantId,VariantInput input,Authentication auth) {
        guard.exclusive(auth);
        Product p=forVariant(variantId,input.version());Variant v=variant(p,variantId);v.revise(input.sku(),input.name(),CatalogRules.money(input.priceVnd()),input.active());
        return finish(p,auth,"VARIANT_UPDATED",v.getId(),input.reason());
    }
    public StaffProduct createGroup(UUID variantId,GroupInput input,Authentication auth) {
        guard.exclusive(auth);
        Product p=forVariant(variantId,input.version());Variant v=variant(p,variantId);if(v.getGroups().size()>=10) throw CatalogProblem.invalid();
        groupInput(p,input);OptionGroup group=new OptionGroup(v,input.name(),input.mode(),input.minSelections(),input.maxSelections(),input.maxTextLength(),CatalogRules.money(input.textSurchargeVnd()),input.active(),input.sortOrder());
        em.persist(group);v.addGroup(group);return finish(p,auth,"OPTION_GROUP_CREATED",group.getId(),input.reason());
    }
    public StaffProduct editGroup(UUID variantId,UUID groupId,GroupInput input,Authentication auth) {
        guard.exclusive(auth);
        Product p=forVariant(variantId,input.version());OptionGroup group=group(variant(p,variantId),groupId);groupInput(p,input);
        group.revise(input.name(),input.mode(),input.minSelections(),input.maxSelections(),input.maxTextLength(),CatalogRules.money(input.textSurchargeVnd()),input.active(),input.sortOrder());
        return finish(p,auth,"OPTION_GROUP_UPDATED",groupId,input.reason());
    }
    public StaffProduct createValue(UUID variantId,UUID groupId,ValueInput input,Authentication auth) {
        guard.exclusive(auth);
        Product p=forVariant(variantId,input.version());OptionGroup g=group(variant(p,variantId),groupId);
        if(g.getMode()==OptionMode.TEXT||g.getValues().size()>=50||g.getMode()==OptionMode.SINGLE_CHOICE&&input.maxQuantity()!=1) throw CatalogProblem.invalid();
        OptionValue value=new OptionValue(g,input.name(),CatalogRules.money(input.surchargeVnd()),input.maxQuantity(),input.active(),input.sortOrder());em.persist(value);g.addValue(value);
        return finish(p,auth,"OPTION_VALUE_CREATED",value.getId(),input.reason());
    }
    public StaffProduct editValue(UUID variantId,UUID groupId,UUID valueId,ValueInput input,Authentication auth) {
        guard.exclusive(auth);
        Product p=forVariant(variantId,input.version());OptionGroup g=group(variant(p,variantId),groupId);
        if(g.getMode()==OptionMode.TEXT||g.getMode()==OptionMode.SINGLE_CHOICE&&input.maxQuantity()!=1) throw CatalogProblem.invalid();
        OptionValue value=g.getValues().stream().filter(v->v.getId().equals(valueId)).findFirst().orElseThrow(CatalogProblem::missing);
        value.revise(input.name(),CatalogRules.money(input.surchargeVnd()),input.maxQuantity(),input.active(),input.sortOrder());return finish(p,auth,"OPTION_VALUE_UPDATED",valueId,input.reason());
    }
    public StaffProduct exclusions(UUID variantId,ExclusionsInput input,Authentication auth) {
        guard.exclusive(auth);
        Product p=forVariant(variantId,input.version());Variant v=variant(p,variantId);Set<UUID> ids=new HashSet<>();v.getGroups().forEach(g->g.getValues().forEach(value->ids.add(value.getId())));
        List<OptionExclusion> requested=new ArrayList<>();Set<String> unique=new HashSet<>();
        for(ExcludedPair pair:input.pairs()) {
            if(pair.firstValueId().equals(pair.secondValueId())||!ids.contains(pair.firstValueId())||!ids.contains(pair.secondValueId())) throw CatalogProblem.invalid();
            OptionExclusion exclusion=new OptionExclusion(v,pair.firstValueId(),pair.secondValueId());
            if(!unique.add(exclusion.getFirstValueId()+":"+exclusion.getSecondValueId())) throw CatalogProblem.invalid();requested.add(exclusion);
        }
        v.replaceExclusions(List.of());products.flush();v.replaceExclusions(requested);return finish(p,auth,"OPTION_EXCLUSIONS_UPDATED",variantId,input.reason());
    }
    public StaffProduct images(UUID productId,ImagesInput input,Authentication auth) {
        guard.exclusive(auth);
        Product p=locked(productId,input.version());
        if(!input.images().isEmpty()&&input.images().stream().filter(ImageInput::primaryImage).count()!=1) throw CatalogProblem.invalid();
        input.images().forEach(i->CatalogRules.image(i.url(),i.storageKey()));
        p.getImages().forEach(ProductImage::retire);products.flush();
        input.images().forEach(i->{ProductImage image=new ProductImage(p,i.url(),i.storageKey(),i.altText(),i.sortOrder(),i.primaryImage());em.persist(image);p.addImage(image);});
        return finish(p,auth,"PRODUCT_IMAGES_UPDATED",productId,input.reason());
    }
    private StaffProduct finish(Product p,Authentication auth,String action,UUID target,String reason) {
        if(p.getStatus()==ProductStatus.PUBLISHED) rules.validate(p,false);
        p.touch(permissions.actor(auth),clock.instant());products.flush();record(auth,action,target,reason);return staff(p);
    }
    static String auditNote(String reason,String action) {
        if(reason==null||reason.isBlank())return action;
        if(reason.length()>500||reason.codePoints().anyMatch(cp->Character.isISOControl(cp)||Character.getType(cp)==Character.FORMAT))
            throw CatalogProblem.invalid();
        return reason.strip();
    }
    private void record(Authentication auth,String action,UUID target,String reason) {audit.record(permissions.actor(auth),"CATALOG_"+action,"CATALOG",target,auditNote(reason,"CATALOG_"+action));}
    private Category category(UUID id) {return categories.findById(id).orElseThrow(CatalogProblem::missing);}
    private Product locked(UUID id,Long version) {Product p=products.locked(id).orElseThrow(CatalogProblem::missing);CatalogRules.expected(p,version);return p;}
    private Product forVariant(UUID id,Long version) {return locked(variants.productId(id).orElseThrow(CatalogProblem::missing),version);}
    private Variant variant(Product p,UUID id) {return p.getVariants().stream().filter(v->v.getId().equals(id)).findFirst().orElseThrow(CatalogProblem::missing);}
    private OptionGroup group(Variant v,UUID id) {return v.getGroups().stream().filter(g->g.getId().equals(id)).findFirst().orElseThrow(CatalogProblem::missing);}
    private void groupInput(Product p,GroupInput input) {
        CatalogRules.groupShape(input.mode(),input.minSelections(),input.maxSelections(),input.maxTextLength(),CatalogRules.money(input.textSurchargeVnd()));
        if(input.mode()==OptionMode.TEXT&&p.getType()!=ProductType.SCHEDULED_CUSTOM_CAKE) throw CatalogProblem.invalid();
    }
}
