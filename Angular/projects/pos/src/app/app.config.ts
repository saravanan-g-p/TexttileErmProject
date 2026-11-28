import { provideHttpClient, withFetch, withInterceptors } from '@angular/common/http';
import { ApplicationConfig, provideBrowserGlobalErrorListeners } from '@angular/core';
import { provideRouter } from '@angular/router';
import { ChangePasswordPage, LoginPage, authInterceptor, signedInGuard } from '@erp/shared';
import { routes } from './app.routes';

/**
 * Standalone POS app (a counter PC that only bills). Inside the shell these providers are not used:
 * the shell signs in and its HTTP client and interceptors serve the remote.
 */
export const appConfig: ApplicationConfig = {
  providers: [
    provideBrowserGlobalErrorListeners(),
    provideHttpClient(withFetch(), withInterceptors([authInterceptor])),
    provideRouter([
      { path: 'login', title: 'Sign in · Textile ERP', component: LoginPage },
      {
        path: 'change-password',
        title: 'Change password · Textile ERP',
        component: ChangePasswordPage,
        canActivate: [signedInGuard],
      },
      { path: 'forbidden', redirectTo: 'login' },
      { path: '', canActivate: [signedInGuard], children: routes },
      { path: '**', redirectTo: '' },
    ]),
  ],
};
