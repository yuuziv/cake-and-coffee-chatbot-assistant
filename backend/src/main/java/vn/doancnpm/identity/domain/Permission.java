package vn.doancnpm.identity.domain;

import jakarta.persistence.*;
import org.hibernate.annotations.Immutable;
import java.util.UUID;

@Entity @Table(name = "permissions") @Immutable
public class Permission {
    @Id private UUID id;
    @Column(nullable = false, unique = true, length = 64) private String code;
    protected Permission() {}
    public UUID getId() { return id; }
    public String getCode() { return code; }
}
