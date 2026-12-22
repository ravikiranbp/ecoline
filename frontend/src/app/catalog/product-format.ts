import { Channel, Product, ProductImage } from './catalog-api';

/** Shared storefront formatting for catalog cards, the product page and recommendation tiles. */
export function unitPrice(product: Product, channel: Channel): string | null {
  return product.prices.find(price => price.channel === channel && price.minQuantity === 1)?.unitPrice ?? null;
}

/** Quantity-one price with its list price (MRP) and rounded "% off" when a discount applies. */
export interface PriceInfo { price: string; listPrice: string | null; percentOff: number | null; label: string | null }
export function priceInfo(product: Product, channel: Channel): PriceInfo | null {
  const tier = product.prices.find(price => price.channel === channel && price.minQuantity === 1);
  if (!tier) return null;
  const list = tier.listPrice ? Number(tier.listPrice) : 0;
  const percent = list > 0 ? Math.round((1 - Number(tier.unitPrice) / list) * 100) : 0;
  return {
    price: tier.unitPrice,
    listPrice: tier.listPrice ?? null,
    percentOff: tier.listPrice && percent > 0 ? percent : null,
    label: tier.discountLabel ?? null,
  };
}

export function visibleImages(product: Product): ProductImage[] {
  return product.images.filter(image => image.active).sort((a, b) => a.sortOrder - b.sortOrder);
}

export function publicImageUrl(product: Product, imageId: string): string {
  return `/api/products/${encodeURIComponent(product.id)}/images/${encodeURIComponent(imageId)}`;
}

/** "Key: value" specification lines as rows; empty when any line has no key (shown as plain text instead). */
export function specRows(product: Product): { key: string; value: string }[] {
  const lines = product.specifications.split('\n').map(line => line.trim()).filter(Boolean);
  const rows = lines.map(line => {
    const separator = line.indexOf(':');
    return separator > 0 ? { key: line.slice(0, separator).trim(), value: line.slice(separator + 1).trim() } : null;
  });
  return rows.every(row => row !== null) ? rows as { key: string; value: string }[] : [];
}

/** Router link + query params for a storefront product page. */
export function productLink(product: Product, channel: Channel): { link: string[]; query: Record<string, string> } {
  return { link: ['/products', product.id], query: channel === 'CORPORATE' ? { channel: 'corporate' } : {} };
}
