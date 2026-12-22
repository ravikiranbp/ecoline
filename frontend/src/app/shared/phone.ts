/** Replaces Arabic-Indic (٠-٩) and Eastern Arabic (۰-۹) digits with 0-9. */
export function asciiDigits(value: string): string {
  return value.replace(/[\u0660-\u0669]/g, d => String(d.charCodeAt(0) - 0x0660))
    .replace(/[\u06F0-\u06F9]/g, d => String(d.charCodeAt(0) - 0x06F0));
}

/**
 * E.164 form of a typed phone number ("+96599991234"), mirroring the server: spaces, dashes, dots, slashes and
 * brackets are ignored; "00" and "965" prefixes are accepted; 8 digits are a Kuwait number. Null when invalid.
 */
export function normalizePhone(raw: string): string | null {
  let digits = asciiDigits(raw).replace(/[\s\u00A0\u200E\u200F().\-/]/g, '');
  const international = digits.startsWith('+');
  if (international) digits = digits.slice(1);
  if (!/^[0-9]+$/.test(digits)) return null;
  if (!international) {
    if (digits.startsWith('00')) digits = digits.slice(2);
    else if (digits.length === 8) digits = '965' + digits;
  }
  if (digits.startsWith('965') && digits.length !== 11) return null;
  return /^[1-9][0-9]{7,14}$/.test(digits) ? '+' + digits : null;
}

/** Phone fields start with the Kuwait prefix; customers can delete or change it. */
export const PHONE_PREFIX = '+965 ';
