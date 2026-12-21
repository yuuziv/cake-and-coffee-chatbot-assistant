package vn.doancnpm.catalog.domain;

import jakarta.persistence.*;
import java.time.Instant;
import java.util.UUID;

@Entity @Table(name="recipes")
public class Recipe extends VersionedEntity {
    @OneToOne(fetch=FetchType.LAZY,optional=false) @JoinColumn(name="variant_id",unique=true,updatable=false) private Variant variant;
    @Column(nullable=false,length=160) private String name;
    @Column(name="current_version_id") private UUID currentVersionId;
    @Column(name="next_number",nullable=false) private int nextNumber=1;
    @Column(name="change_sequence",nullable=false) private long changeSequence;
    protected Recipe() {}
    public Recipe(Variant variant,String name,Instant now) {super(now);this.variant=variant;this.name=name.strip();}
    public int allocateNumber() {int result=nextNumber;nextNumber=Math.incrementExact(nextNumber);touch();return result;}
    public void touch() {changeSequence=Math.incrementExact(changeSequence);}
    public void makeCurrent(UUID publishedVersionId) {currentVersionId=publishedVersionId;touch();}
    public Variant getVariant() {return variant;}
    public String getName() {return name;}
    public UUID getCurrentVersionId() {return currentVersionId;}
}
