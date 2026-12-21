package vn.doancnpm.catalog.application;

public class CatalogProblem extends RuntimeException {
    public enum Code { INVALID_REQUEST, NOT_FOUND, CONFLICT, NOT_SELLABLE, INVALID_SELECTION, PRICE_OVERFLOW, IMMUTABLE_RECIPE }
    private final Code code;
    public CatalogProblem(Code code) {super(code.name());this.code=code;}
    public Code code() {return code;}
    public static CatalogProblem invalid() {return new CatalogProblem(Code.INVALID_REQUEST);}
    public static CatalogProblem missing() {return new CatalogProblem(Code.NOT_FOUND);}
    public static CatalogProblem conflict() {return new CatalogProblem(Code.CONFLICT);}
}
