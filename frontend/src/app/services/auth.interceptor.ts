import { Router } from '@angular/router';
import { catchError, switchMap, throwError } from 'rxjs';
import { WebsocketService } from './websocket.service';
import { HttpInterceptorFn } from '@angular/common/http';
import { inject } from '@angular/core';
import { AuthService } from './auth.service';
import { environment } from '../../environments/environment';

export const authInterceptor: HttpInterceptorFn = (req, next) => {
    const authService = inject(AuthService);
    const router = inject(Router);
    const websocketService = inject(WebsocketService);
    if (!req.url.startsWith(environment.apiUrl)) {
        return next(req);
    }
    const send = () => {
        let authReq = req.clone({ withCredentials: true });
        const csrfToken = authService.getCsrfToken();
        if (req.method !== 'GET' && csrfToken !== null) {
            authReq = authReq.clone({
                setHeaders: { 'X-XSRF-TOKEN': csrfToken }
            });
        }
        if (req.url.includes('/api/auth/')) {
            return next(authReq);
        }
        return next(authReq).pipe(
            catchError((err) => {
                if (err.status === 401) {
                    authService.logout();
                    websocketService.disconnect();
                    router.navigate(['/login']);
                }
                return throwError(() => err);
            })
        );
    };

    if (req.method !== 'GET' && authService.getCsrfToken() === null) {
        return authService.fetchCsrfToken().pipe(
            switchMap(() => send())
        );
    }
    return send();
};