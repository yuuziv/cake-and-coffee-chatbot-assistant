export function storeDisplayName(name: string) {
  return /\bdemo cách ly\b/i.test(name) ? "Cake & Coffee" : name;
}
