package vn.doancnpm.catalog.domain;

import jakarta.persistence.*;
import java.math.BigDecimal;
import java.util.UUID;

@Entity @Table(name="recipe_lines")
public class RecipeLine {
    @Id private UUID id=UUID.randomUUID();
    @ManyToOne(fetch=FetchType.LAZY,optional=false) @JoinColumn(name="recipe_version_id",updatable=false) private RecipeVersion recipeVersion;
    @ManyToOne(fetch=FetchType.LAZY,optional=false) @JoinColumn(name="ingredient_id",updatable=false) private Ingredient ingredient;
    @Column(nullable=false,precision=18,scale=6) private BigDecimal quantity;
    @Column(name="ingredient_name",nullable=false,length=120) private String ingredientName;
    @Column(name="unit_code",nullable=false,length=24) private String unitCode;
    @Column(name="unit_name",nullable=false,length=80) private String unitName;
    protected RecipeLine() {}
    public RecipeLine(RecipeVersion version,Ingredient ingredient,BigDecimal quantity) {
        recipeVersion=version;this.ingredient=ingredient;this.quantity=quantity;
        ingredientName=ingredient.getName();unitCode=ingredient.getUnit().getCode();unitName=ingredient.getUnit().getName();
    }
    public UUID getId() {return id;}
    public Ingredient getIngredient() {return ingredient;}
    public BigDecimal getQuantity() {return quantity;}
    public String getIngredientName() {return ingredientName;}
    public String getUnitCode() {return unitCode;}
    public String getUnitName() {return unitName;}
}
