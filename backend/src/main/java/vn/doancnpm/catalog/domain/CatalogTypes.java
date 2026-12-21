package vn.doancnpm.catalog.domain;

public final class CatalogTypes {
    private CatalogTypes() {}
    public enum ProductType { MADE_TO_ORDER_DRINK, FINISHED_STOCK_CAKE, SCHEDULED_CUSTOM_CAKE }
    public enum ProductStatus { DRAFT, PUBLISHED, UNPUBLISHED }
    public enum OptionMode { SINGLE_CHOICE, MULTI_CHOICE, TEXT }
    public enum Dimension { MASS, VOLUME, COUNT }
    public enum RecipeStatus { DRAFT, PUBLISHED }
    public enum MaterialHandling { RECIPE_AT_PRODUCTION, FINISHED_GOODS }
}
