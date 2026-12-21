import { bootstrapApplication } from '@angular/platform-browser';
import { appConfig } from './app/app.config';
import { App } from './app/app';
import { applyDocumentLanguage, storedLanguage } from './app/core/i18n/page-translator';

// Set direction before the first render so Arabic pages do not flash left-to-right.
applyDocumentLanguage(storedLanguage());

bootstrapApplication(App, appConfig)
  .catch((err) => console.error(err));
