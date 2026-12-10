import { inject } from "@angular/core";
import { CanActivateFn, Router } from "@angular/router";
import { catchError, map, of } from "rxjs";
import { AuthService } from "../../services/auth.service";

export const authGuard: CanActivateFn = () => {
    const authService = inject(AuthService);
    const router = inject(Router);
    return authService.me().pipe(
        map((user) => {
            authService.setCurrentUser(user);
            return true;
        }),
        catchError(() => {
            return of(router.parseUrl('/login'));
        })
    );
}

export const adminGuard: CanActivateFn = () => {
    const authService = inject(AuthService);
    const router = inject(Router);
    if (authService.getRole() === 'ADMIN') {
        return true;
    }
    return router.parseUrl('/dashboard');
}