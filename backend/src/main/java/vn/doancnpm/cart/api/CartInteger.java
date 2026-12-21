package vn.doancnpm.cart.api;

import tools.jackson.core.JsonParser;
import tools.jackson.core.JsonToken;
import tools.jackson.databind.DeserializationContext;
import tools.jackson.databind.ValueDeserializer;

/** Cart quantities require an integer JSON token; do not truncate fractions/coerce strings. */
public final class CartInteger extends ValueDeserializer<Integer> {
    @Override public Integer deserialize(JsonParser parser,DeserializationContext context) {
        if(!parser.hasToken(JsonToken.VALUE_NUMBER_INT)) return context.reportInputMismatch(Integer.class,"Integer quantity required");
        return parser.getIntValue();
    }
}
