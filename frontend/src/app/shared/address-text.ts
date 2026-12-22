/** Order address text split into display lines plus the shared-location map link, if the customer added one. */
export interface AddressView { lines: string[]; mapUrl: string | null }

const LOCATION = /^Location: (https:\/\/www\.google\.com\/maps\?q=-?\d{1,3}\.\d+,-?\d{1,3}\.\d+)$/;

export function addressView(text: string): AddressView {
  let mapUrl: string | null = null;
  const lines = text.split('\n').map(line => line.trim()).filter(line => {
    const match = LOCATION.exec(line);
    if (match) mapUrl = match[1];
    return line && !match;
  });
  return { lines, mapUrl };
}
