// Keep numeric keys for existing stores, decimal strings outside the safe range.
// Skip whole JSON strings (including escapes), fractions and exponents.
export function parseInazuma(text: string) {
  return JSON.parse(text.replace(/"(?:[^"\\]|\\.)*"|-?\d+(?:\.\d+)?(?:[eE][+-]?\d+)?/g, token =>
    /^-?\d{16,}$/.test(token) && !Number.isSafeInteger(Number(token)) ? '"' + token + '"' : token
  ));
}

export function exactId(value: unknown) {
  const text = String(value);
  if (!/^[1-9]\d*$/.test(text)) return undefined;
  return Number.isSafeInteger(Number(text)) ? Number(text) : text;
}

export const canSpend = (balance: number | string, price: number | string) =>
  BigInt(balance) >= BigInt(price);
