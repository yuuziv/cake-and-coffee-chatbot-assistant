package vn.doancnpm.catalog.domain;

import jakarta.persistence.*;
import org.hibernate.annotations.BatchSize;
import java.util.*;
import static vn.doancnpm.catalog.domain.CatalogTypes.*;

@Entity @Table(name="option_groups")
public class OptionGroup {
    @Id private UUID id=UUID.randomUUID();
    @ManyToOne(fetch=FetchType.LAZY,optional=false) @JoinColumn(name="variant_id",updatable=false) private Variant variant;
    @Column(nullable=false,length=120) private String name;
    @Enumerated(EnumType.STRING) @Column(nullable=false,length=16) private OptionMode mode;
    @Column(name="min_selections",nullable=false) private int minSelections;
    @Column(name="max_selections",nullable=false) private int maxSelections;
    @Column(name="max_text_length") private Integer maxTextLength;
    @Column(name="text_surcharge_vnd",nullable=false) private long textSurchargeVnd;
    @Column(nullable=false) private boolean active;
    @Column(name="sort_order",nullable=false) private int sortOrder;
    @OneToMany(mappedBy="group") @BatchSize(size=100) private List<OptionValue> values=new ArrayList<>();
    protected OptionGroup() {}
    public OptionGroup(Variant variant,String name,OptionMode mode,int min,int max,Integer textLength,long textPrice,boolean active,int sort) {
        this.variant=variant; revise(name,mode,min,max,textLength,textPrice,active,sort);
    }
    public void revise(String name,OptionMode mode,int min,int max,Integer textLength,long textPrice,boolean active,int sort) {
        this.name=name.strip();this.mode=mode;minSelections=min;maxSelections=max;maxTextLength=textLength;textSurchargeVnd=textPrice;this.active=active;sortOrder=sort;
    }
    public void addValue(OptionValue value) { values.add(value); }
    public UUID getId() { return id; }
    public Variant getVariant() { return variant; }
    public String getName() { return name; }
    public OptionMode getMode() { return mode; }
    public int getMinSelections() { return minSelections; }
    public int getMaxSelections() { return maxSelections; }
    public Integer getMaxTextLength() { return maxTextLength; }
    public long getTextSurchargeVnd() { return textSurchargeVnd; }
    public boolean isActive() { return active; }
    public int getSortOrder() { return sortOrder; }
    public List<OptionValue> getValues() { return List.copyOf(values); }
}
