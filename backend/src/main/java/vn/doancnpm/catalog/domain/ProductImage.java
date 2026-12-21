package vn.doancnpm.catalog.domain;

import jakarta.persistence.*;
import java.util.UUID;

@Entity @Table(name="product_images")
public class ProductImage {
    @Id private UUID id=UUID.randomUUID();
    @ManyToOne(fetch=FetchType.LAZY,optional=false) @JoinColumn(name="product_id",updatable=false) private Product product;
    @Column(length=1000) private String url;
    @Column(name="storage_key",length=256) private String storageKey;
    @Column(name="alt_text",nullable=false,length=240) private String altText;
    @Column(name="sort_order",nullable=false) private int sortOrder;
    @Column(name="primary_image",nullable=false) private boolean primaryImage;
    @Column(nullable=false) private boolean active=true;
    protected ProductImage() {}
    public ProductImage(Product product,String url,String key,String alt,int sort,boolean primary) {this.product=product;this.url=url;storageKey=key;altText=alt.strip();sortOrder=sort;primaryImage=primary;}
    public void retire() { active=false; }
    public UUID getId() {return id;}
    public String getUrl() {return url;}
    public String getStorageKey() {return storageKey;}
    public String getAltText() {return altText;}
    public int getSortOrder() {return sortOrder;}
    public boolean isPrimaryImage() {return primaryImage;}
    public boolean isActive() {return active;}
}
