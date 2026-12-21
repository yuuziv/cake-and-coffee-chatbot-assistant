package vn.doancnpm.catalog.domain;

import jakarta.persistence.*;
import java.time.Instant;
import java.util.UUID;

@MappedSuperclass
public abstract class VersionedEntity {
    @Id protected UUID id = UUID.randomUUID();
    @Version protected Long version;
    @Column(name="created_at", nullable=false, updatable=false) protected Instant createdAt;
    protected VersionedEntity() {}
    protected VersionedEntity(Instant now) { createdAt = now; }
    public UUID getId() { return id; }
    public Long getVersion() { return version; }
    public Instant getCreatedAt() { return createdAt; }
}
