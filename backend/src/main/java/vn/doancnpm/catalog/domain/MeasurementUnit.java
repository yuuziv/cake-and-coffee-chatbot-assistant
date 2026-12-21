package vn.doancnpm.catalog.domain;

import jakarta.persistence.*;
import java.time.Instant;
import static vn.doancnpm.catalog.domain.CatalogTypes.*;

@Entity @Table(name="measurement_units")
public class MeasurementUnit extends VersionedEntity {
    @Column(nullable=false,unique=true,length=24,updatable=false) private String code;
    @Column(nullable=false,length=80,updatable=false) private String name;
    @Enumerated(EnumType.STRING) @Column(nullable=false,length=16,updatable=false) private Dimension dimension;
    protected MeasurementUnit() {}
    public MeasurementUnit(String code,String name,Dimension dimension,Instant now) {super(now);this.code=code;this.name=name.strip();this.dimension=dimension;}
    public String getCode() {return code;}
    public String getName() {return name;}
    public Dimension getDimension() {return dimension;}
}
