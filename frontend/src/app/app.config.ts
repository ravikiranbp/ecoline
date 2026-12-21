import { ApplicationConfig, LOCALE_ID, provideBrowserGlobalErrorListeners } from '@angular/core';
import { registerLocaleData } from '@angular/common';
import localeArKw from '@angular/common/locales/ar-KW';
import { provideRouter } from '@angular/router';
import { provideHttpClient } from '@angular/common/http';
import { routes } from './app.routes';
import { storedLanguage } from './core/i18n/page-translator';

registerLocaleData(localeArKw);

export const appConfig: ApplicationConfig = {
  providers: [
    provideBrowserGlobalErrorListeners(),
    provideRouter(routes),
    provideHttpClient(),
    // Dates follow the chosen language; switching language reloads the page.
    { provide: LOCALE_ID, useFactory: () => storedLanguage() === 'ar' ? 'ar-KW' : 'en-US' },
  ]
};
