package vn.doancnpm.catalog.domain;

import jakarta.persistence.*;
import java.util.UUID;

@Entity @Table(name="option_values")
public class OptionValue {
    @Id private UUID id=UUID.randomUUID();
    @ManyToOne(fetch=FetchType.LAZY,optional=false) @JoinColumn(name="group_id",updatable=false) private OptionGroup group;
    @Column(name="variant_id",nullable=false,updatable=false) private UUID variantId;
    @Column(nullable=false,length=120) private String name;
    @Column(name="surcharge_vnd",nullable=false) private long surchargeVnd;
    @Column(name="max_quantity",nullable=false) private int maxQuantity;
    @Column(nullable=false) private boolean active;
    @Column(name="sort_order",nullable=false) private int sortOrder;
    protected OptionValue() {}
    public OptionValue(OptionGroup group,String name,long price,int max,boolean active,int sort) {this.group=group;variantId=group.getVariant().getId();revise(name,price,max,active,sort);}
    public void revise(String name,long price,int max,boolean active,int sort) {this.name=name.strip();surchargeVnd=price;maxQuantity=max;this.active=active;sortOrder=sort;}
    public UUID getId() {return id;}
    public OptionGroup getGroup() {return group;}
    public String getName() {return name;}
    public long getSurchargeVnd() {return surchargeVnd;}
    public int getMaxQuantity() {return maxQuantity;}
    public boolean isActive() {return active;}
    public int getSortOrder() {return sortOrder;}
}
