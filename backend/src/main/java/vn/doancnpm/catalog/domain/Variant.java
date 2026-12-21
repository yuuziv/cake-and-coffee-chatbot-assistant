package vn.doancnpm.catalog.domain;

import jakarta.persistence.*;
import org.hibernate.annotations.BatchSize;
import java.time.Instant;
import java.util.*;

@Entity @Table(name="product_variants")
public class Variant extends VersionedEntity {
    @ManyToOne(fetch=FetchType.LAZY,optional=false) @JoinColumn(name="product_id",updatable=false) private Product product;
    @Column(nullable=false,unique=true,length=80) private String sku;
    @Column(nullable=false,length=120) private String name;
    @Column(name="price_vnd",nullable=false) private long priceVnd;
    @Column(nullable=false) private boolean active;
    @OneToMany(mappedBy="variant") @BatchSize(size=100) private List<OptionGroup> groups=new ArrayList<>();
    @OneToMany(mappedBy="variant",orphanRemoval=true,cascade=CascadeType.ALL) @BatchSize(size=100) private List<OptionExclusion> exclusions=new ArrayList<>();
    protected Variant() {}
    public Variant(Product product,String sku,String name,long price,boolean active,Instant now) { super(now);this.product=product;revise(sku,name,price,active); }
    public void revise(String sku,String name,long price,boolean active) { this.sku=sku;this.name=name.strip();this.priceVnd=price;this.active=active; }
    public void addGroup(OptionGroup group) { groups.add(group); }
    public void replaceExclusions(List<OptionExclusion> requested) { exclusions.clear();exclusions.addAll(requested); }
    public Product getProduct() { return product; }
    public String getSku() { return sku; }
    public String getName() { return name; }
    public long getPriceVnd() { return priceVnd; }
    public boolean isActive() { return active; }
    public List<OptionGroup> getGroups() { return List.copyOf(groups); }
    public List<OptionExclusion> getExclusions() { return List.copyOf(exclusions); }
}
