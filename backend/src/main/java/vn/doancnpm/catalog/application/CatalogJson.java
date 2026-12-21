package vn.doancnpm.catalog.application;

import tools.jackson.core.JsonParser;
import tools.jackson.core.JsonToken;
import tools.jackson.databind.DeserializationContext;
import tools.jackson.databind.ValueDeserializer;
import vn.doancnpm.catalog.domain.CatalogTypes.*;

/** Explicitly opted-in Catalog request fields only; no global mapper or Identity coercion changes. */
public final class CatalogJson {
    private CatalogJson() {}
    public static final class RevisionNumber extends ValueDeserializer<Long> {
        @Override public Long deserialize(JsonParser parser,DeserializationContext context) {
            if(!parser.hasToken(JsonToken.VALUE_NUMBER_INT)) return context.reportInputMismatch(Long.class,"Expected an integer revision");
            return parser.getLongValue();
        }
    }
    public static final class IntegerNumber extends ValueDeserializer<Integer> {
        @Override public Integer deserialize(JsonParser parser,DeserializationContext context) {
            if(!parser.hasToken(JsonToken.VALUE_NUMBER_INT)) return context.reportInputMismatch(Integer.class,"Expected an integer count");
            return parser.getIntValue();
        }
    }
    public static final class BooleanToken extends ValueDeserializer<Boolean> {
        @Override public Boolean deserialize(JsonParser parser,DeserializationContext context) {
            if(!parser.hasToken(JsonToken.VALUE_TRUE) && !parser.hasToken(JsonToken.VALUE_FALSE))
                return context.reportInputMismatch(Boolean.class,"Expected a JSON boolean");
            return parser.getBooleanValue();
        }
    }
    public static final class StringToken extends ValueDeserializer<String> {
        @Override public String deserialize(JsonParser parser,DeserializationContext context) {
            if(!parser.hasToken(JsonToken.VALUE_STRING))
                return context.reportInputMismatch(String.class,"Expected a JSON string");
            return parser.getString();
        }
    }
    public static final class VndString extends ValueDeserializer<String> {
        @Override public String deserialize(JsonParser parser,DeserializationContext context) {
            if(!parser.hasToken(JsonToken.VALUE_STRING)) return context.reportInputMismatch(String.class,"VND requires a JSON digit string");
            return parser.getString(); // Existing validation/Money.parse enforce syntax and BIGINT range.
        }
    }
    private abstract static class NamedEnum<E extends Enum<E>> extends ValueDeserializer<E> {
        private final Class<E> type;
        protected NamedEnum(Class<E> type) {this.type=type;}
        @Override public E deserialize(JsonParser parser,DeserializationContext context) {
            if(!parser.hasToken(JsonToken.VALUE_STRING)) return context.reportInputMismatch(type,"Expected a named enum string");
            try {return Enum.valueOf(type,parser.getString());}
            catch(IllegalArgumentException invalid) {return context.reportInputMismatch(type,"Expected a supported named enum string");}
        }
    }
    public static final class ProductTypeString extends NamedEnum<ProductType> {
        public ProductTypeString() {super(ProductType.class);}
    }
    public static final class OptionModeString extends NamedEnum<OptionMode> {
        public OptionModeString() {super(OptionMode.class);}
    }
    public static final class DimensionString extends NamedEnum<Dimension> {
        public DimensionString() {super(Dimension.class);}
    }
}
