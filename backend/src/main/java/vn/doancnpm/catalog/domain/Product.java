package vn.doancnpm.catalog.domain;

import jakarta.persistence.*;
import org.hibernate.annotations.BatchSize;
import org.hibernate.annotations.SQLRestriction;
import java.time.Instant;
import java.util.*;
import static vn.doancnpm.catalog.domain.CatalogTypes.*;

@Entity @Table(name="products")
public class Product extends VersionedEntity {
    @ManyToOne(fetch=FetchType.LAZY, optional=false) @JoinColumn(name="category_id") private Category category;
    @Column(nullable=false,length=160) private String name;
    @Column(nullable=false,unique=true,length=180) private String slug;
    @Column(nullable=false,length=4000) private String description;
    @Enumerated(EnumType.STRING) @Column(nullable=false,length=32,updatable=false) private ProductType type;
    @Enumerated(EnumType.STRING) @Column(nullable=false,length=16) private ProductStatus status;
    @Column(name="delivery_enabled",nullable=false) private boolean deliveryEnabled;
    public boolean isDeliveryEnabled() { return deliveryEnabled; }
    public void setDeliveryEnabled(boolean enabled) { deliveryEnabled=enabled; }
    @Column(name="change_sequence",nullable=false) private long changeSequence;
    @Column(name="updated_at",nullable=false) private Instant updatedAt;
    @Column(name="created_by",nullable=false,updatable=false) private UUID createdBy;
    @Column(name="updated_by",nullable=false) private UUID updatedBy;
    @OneToMany(mappedBy="product") @BatchSize(size=100) private List<Variant> variants=new ArrayList<>();
    @OneToMany(mappedBy="product") @BatchSize(size=100) @SQLRestriction("active=true") private List<ProductImage> images=new ArrayList<>();
    protected Product() {}
    public Product(Category category,String name,String slug,String description,ProductType type,UUID actor,Instant now) {
        super(now); revise(category,name,slug,description); this.type=type; status=ProductStatus.DRAFT; createdBy=actor; touch(actor,now);
    }
    public void revise(Category category,String name,String slug,String description) {
        this.category=category; this.name=name.strip(); this.slug=slug; this.description=description==null?"":description.strip();
    }
    public void touch(UUID actor,Instant now) { updatedBy=actor; updatedAt=now; changeSequence=Math.incrementExact(changeSequence); }
    public void publish() { status=ProductStatus.PUBLISHED; }
    public void unpublish() { status=ProductStatus.UNPUBLISHED; }
    public void addVariant(Variant variant) { variants.add(variant); }
    public void addImage(ProductImage image) { images.add(image); }
    public Category getCategory() { return category; }
    public String getName() { return name; }
    public String getSlug() { return slug; }
    public String getDescription() { return description; }
    public ProductType getType() { return type; }
    public ProductStatus getStatus() { return status; }
    public UUID getCreatedBy() { return createdBy; }
    public UUID getUpdatedBy() { return updatedBy; }
    public Instant getUpdatedAt() { return updatedAt; }
    public List<Variant> getVariants() { return List.copyOf(variants); }
    public List<ProductImage> getImages() { return List.copyOf(images); }
}
