package vn.doancnpm.catalog.domain;

import jakarta.persistence.*;
import java.time.Instant;
import java.util.*;
import static vn.doancnpm.catalog.domain.CatalogTypes.*;

@Entity @Table(name="recipe_versions")
public class RecipeVersion extends VersionedEntity {
    @ManyToOne(fetch=FetchType.LAZY,optional=false) @JoinColumn(name="recipe_id",updatable=false) private Recipe recipe;
    @Column(nullable=false,updatable=false) private int number;
    @Enumerated(EnumType.STRING) @Column(nullable=false,length=16) private RecipeStatus status=RecipeStatus.DRAFT;
    @Column(nullable=false,length=500) private String reason;
    @Column(name="change_sequence",nullable=false) private long changeSequence;
    @Column(name="created_by",nullable=false,updatable=false) private UUID createdBy;
    @Column(name="published_by") private UUID publishedBy;
    @Column(name="published_at") private Instant publishedAt;
    @OneToMany(mappedBy="recipeVersion",cascade=CascadeType.ALL,orphanRemoval=true) private List<RecipeLine> lines=new ArrayList<>();
    protected RecipeVersion() {}
    public RecipeVersion(Recipe recipe,int number,String reason,UUID actor,Instant now) {super(now);this.recipe=recipe;this.number=number;this.reason=reason.strip();createdBy=actor;}
    public void revise(String reason,List<RecipeLine> replacement) {
        if(status!=RecipeStatus.DRAFT) throw new IllegalStateException("Published recipe is immutable");
        this.reason=reason.strip();lines.clear();lines.addAll(replacement);changeSequence=Math.incrementExact(changeSequence);
    }
    public void publish(UUID actor,Instant now) {
        if(status!=RecipeStatus.DRAFT || lines.isEmpty()) throw new IllegalStateException("Recipe cannot publish");
        status=RecipeStatus.PUBLISHED;publishedBy=actor;publishedAt=now;
    }
    public Recipe getRecipe() {return recipe;}
    public int getNumber() {return number;}
    public RecipeStatus getStatus() {return status;}
    public String getReason() {return reason;}
    public UUID getCreatedBy() {return createdBy;}
    public UUID getPublishedBy() {return publishedBy;}
    public Instant getPublishedAt() {return publishedAt;}
    public List<RecipeLine> getLines() {return List.copyOf(lines);}
}
