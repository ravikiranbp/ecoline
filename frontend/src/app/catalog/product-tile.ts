import { NgOptimizedImage } from '@angular/common';
import { Component, computed, input } from '@angular/core';
import { RouterLink } from '@angular/router';
import { Channel, Product } from './catalog-api';
import { priceInfo, productLink, publicImageUrl, visibleImages } from './product-format';
import { PriceTag } from './price-tag';

/** Compact product card used in "Similar products" and "Customers also bought" rows. */
@Component({
  selector: 'app-product-tile',
  imports: [NgOptimizedImage, RouterLink, PriceTag],
  template: `
    @let target = link();
    <a class="tile" [routerLink]="target.link" [queryParams]="target.query">
      <span class="media">
        @if (image(); as img) {
          <img [ngSrc]="imageUrl(img.id)" [alt]="img.altText" width="240" height="180" loading="lazy">
        } @else { <span class="no-image">No image</span> }
      </span>
      <span class="name" data-mt>{{ product().name }}</span>
      @if (channel() === 'CORPORATE') { <span class="price muted">Contact us for a quote</span> }
      @else if (price(); as info) { <app-price-tag class="price" [info]="info" size="sm" /> }
    </a>
  `,
  styles: [`
    :host { display: block; }
    .tile { display: grid; gap: .45rem; block-size: 100%; padding: .75rem; border: 1px solid var(--border-hairline);
      border-radius: var(--radius-lg); background: var(--bg-surface); color: var(--text-primary); text-decoration: none;
      transition: var(--transition-interactive); }
    .tile:hover { border-color: var(--border-strong); transform: translateY(calc(-3px * var(--motion))); }
    .tile:focus-visible { outline: 2px solid var(--accent-coral); outline-offset: 2px; }
    .media { display: grid; place-items: center; aspect-ratio: 4 / 3; overflow: hidden; border-radius: var(--radius-md);
      background: var(--pedestal); }
    .media img { inline-size: 100%; block-size: 100%; object-fit: contain; transition: transform var(--duration-slow) var(--ease-out); }
    .tile:hover .media img { transform: scale(calc(1 + .04 * var(--motion))); }
    .no-image { color: var(--text-muted); font-size: .8rem; }
    .name { display: -webkit-box; -webkit-line-clamp: 2; -webkit-box-orient: vertical; overflow: hidden;
      font-size: .9rem; font-weight: 600; line-height: 1.3; }
    .price { font-size: .9rem; }
    .muted { color: var(--text-secondary); font-size: .8rem; }
  `],
})
export class ProductTile {
  readonly product = input.required<Product>();
  readonly channel = input<Channel>('RETAIL');
  readonly image = computed(() => visibleImages(this.product())[0]);
  readonly price = computed(() => priceInfo(this.product(), this.channel()));
  readonly link = computed(() => productLink(this.product(), this.channel()));

  imageUrl(imageId: string): string { return publicImageUrl(this.product(), imageId); }
}
