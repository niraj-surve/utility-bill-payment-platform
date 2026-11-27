import { provideHttpClient, withInterceptors } from '@angular/common/http';
import { ApplicationConfig, inject, provideAppInitializer, provideBrowserGlobalErrorListeners } from '@angular/core';
import { provideRouter, withComponentInputBinding } from '@angular/router';
import { provideApiConfiguration } from 'api-client';
import { firstValueFrom } from 'rxjs';
import { routes } from './app.routes';
import { authInterceptor } from './core/auth.interceptor';
import { Session } from './core/session';

export const appConfig: ApplicationConfig = {
  providers: [
    provideBrowserGlobalErrorListeners(),
    // Query parameters such as ?returnUrl= arrive as component inputs.
    provideRouter(routes, withComponentInputBinding()),
    // Every API call gets the bearer token and the refresh-once-on-401 rule.
    provideHttpClient(withInterceptors([authInterceptor])),
    // Same-origin path: the dev server (and nginx later) forward /api to the back end.
    provideApiConfiguration('/api/v1'),
    // Before the first screen: sign back in quietly if the refresh cookie is still valid.
    provideAppInitializer(() => firstValueFrom(inject(Session).restore())),
  ],
};
