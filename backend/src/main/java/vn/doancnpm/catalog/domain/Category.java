package vn.doancnpm.catalog.domain;

import jakarta.persistence.*;
import java.time.Instant;

@Entity @Table(name="categories")
public class Category extends VersionedEntity {
    @Column(nullable=false, length=120) private String name;
    @Column(nullable=false, unique=true, length=160) private String slug;
    @Column(nullable=false) private boolean active;
    protected Category() {}
    public Category(String name, String slug, boolean active, Instant now) { super(now); revise(name,slug,active); }
    public void revise(String name, String slug, boolean active) { this.name=name.strip(); this.slug=slug; this.active=active; }
    public String getName() { return name; }
    public String getSlug() { return slug; }
    public boolean isActive() { return active; }
}
