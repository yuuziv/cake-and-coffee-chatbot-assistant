/** Preserve BigDecimal line quantities before JSON.parse can round NUMERIC(18,6).
 * Tokenize strings as whole tokens, so text containing JSON-like content is untouched.
 * JSON.parse remains responsible for validating the complete document.
 */
export function decodeRecipeJson(source: string): unknown {
  let quantityValue = false;
  let quantityKey = false;
  const exact = source.replace(
    /"(?:[^"\\]|\\(?:["\\/bfnrt]|u[0-9a-fA-F]{4}))*"|-?(?:0|[1-9][0-9]*)(?:\.[0-9]+)?(?:[eE][+-]?[0-9]+)?|[^\s]/g,
    (token) => {
      if (quantityValue) {
        quantityValue = false;
        if (/^-?[0-9]/.test(token)) return JSON.stringify(token);
      }
      quantityValue = quantityKey && token === ":";
      quantityKey = token.startsWith('"') && JSON.parse(token) === "quantity";
      return token;
    },
  );
  return JSON.parse(exact);
}
