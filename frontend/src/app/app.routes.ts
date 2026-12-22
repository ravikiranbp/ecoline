import { Routes } from '@angular/router';
import { staffGuard } from './core/staff-session';

export const routes: Routes = [
  {
    path: '',
    loadComponent: () => import('./catalog/catalog').then((module) => module.Catalog),
  },
  {
    path: 'cart',
    loadComponent: () => import('./cart/cart').then((module) => module.CartPage),
  },
  {
    path: 'products/:id',
    loadComponent: () => import('./catalog/product-page').then((module) => module.ProductPage),
  },
  {
    path: 'account/login',
    loadComponent: () => import('./customer/login').then((module) => module.CustomerLogin),
  },
  {
    path: 'account',
    loadComponent: () => import('./customer/account').then((module) => module.CustomerAccount),
  },
  {
    path: 'admin/login',
    loadComponent: () => import('./admin/login').then((module) => module.Login),
  },
  // Guards mirror the backend's @PreAuthorize rules for navigation; the API enforces them regardless.
  {
    path: 'admin',
    canActivate: [staffGuard()],
    loadComponent: () => import('./admin/dashboard').then((module) => module.Dashboard),
  },
  {
    path: 'admin/orders',
    canActivate: [staffGuard('ADMIN', 'MANAGER', 'ASSOCIATE')],
    loadComponent: () => import('./admin/orders').then((module) => module.Orders),
  },
  {
    path: 'admin/inventory',
    canActivate: [staffGuard('ADMIN', 'MANAGER', 'ASSOCIATE')],
    loadComponent: () => import('./admin/inventory').then((module) => module.Inventory),
  },
  {
    path: 'admin/inquiries',
    canActivate: [staffGuard('ADMIN', 'MANAGER', 'ASSOCIATE')],
    loadComponent: () => import('./corporate/inquiries').then((module) => module.Inquiries),
  },
  {
    path: 'admin/notifications',
    canActivate: [staffGuard('ADMIN', 'MANAGER')],
    loadComponent: () => import('./admin/notifications').then((module) => module.Notifications),
  },
  {
    path: 'admin/reviews',
    canActivate: [staffGuard('ADMIN', 'MANAGER')],
    loadComponent: () => import('./admin/review-moderation').then((module) => module.ReviewModeration),
  },
  {
    path: 'admin/catalog',
    canActivate: [staffGuard('ADMIN')],
    loadComponent: () => import('./catalog/catalog').then((module) => module.Catalog),
    data: { admin: true },
  },
  {
    path: 'admin/discounts',
    canActivate: [staffGuard('ADMIN')],
    loadComponent: () => import('./admin/discounts').then((module) => module.Discounts),
  },
  {
    path: 'admin/manager-sync',
    canActivate: [staffGuard('ADMIN')],
    loadComponent: () => import('./admin/manager-sync').then((module) => module.ManagerSync),
  },
  {
    path: 'admin/staff',
    canActivate: [staffGuard('ADMIN')],
    loadComponent: () => import('./admin/staff').then((module) => module.Staff),
  },
];
