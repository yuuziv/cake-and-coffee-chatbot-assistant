package vn.doancnpm.catalog.domain;

import jakarta.persistence.*;
import java.util.UUID;

@Entity @Table(name="option_exclusions")
public class OptionExclusion {
    @Id private UUID id=UUID.randomUUID();
    @ManyToOne(fetch=FetchType.LAZY,optional=false) @JoinColumn(name="variant_id",updatable=false) private Variant variant;
    @Column(name="first_value_id",nullable=false,updatable=false) private UUID firstValueId;
    @Column(name="second_value_id",nullable=false,updatable=false) private UUID secondValueId;
    protected OptionExclusion() {}
    public OptionExclusion(Variant variant,UUID first,UUID second) {
        this.variant=variant;
        if(first.toString().compareTo(second.toString())<0) {firstValueId=first;secondValueId=second;} else {firstValueId=second;secondValueId=first;}
    }
    public UUID getId() {return id;}
    public UUID getFirstValueId() {return firstValueId;}
    public UUID getSecondValueId() {return secondValueId;}
}
