package vn.doancnpm.catalog.domain;

import jakarta.persistence.*;
import java.time.Instant;

@Entity @Table(name="ingredients")
public class Ingredient extends VersionedEntity {
    @ManyToOne(fetch=FetchType.LAZY,optional=false) @JoinColumn(name="unit_id",updatable=false) private MeasurementUnit unit;
    @Column(nullable=false,unique=true,length=40,updatable=false) private String code;
    @Column(nullable=false,length=120) private String name;
    @Column(nullable=false) private boolean active;
    protected Ingredient() {}
    public Ingredient(MeasurementUnit unit,String code,String name,boolean active,Instant now) {super(now);this.unit=unit;this.code=code;revise(name,active);}
    public void revise(String name,boolean active) {this.name=name.strip();this.active=active;}
    public MeasurementUnit getUnit() {return unit;}
    public String getCode() {return code;}
    public String getName() {return name;}
    public boolean isActive() {return active;}
}
