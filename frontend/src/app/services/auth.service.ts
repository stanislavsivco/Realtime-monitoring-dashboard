import { Injectable } from '@angular/core';
import { HttpClient } from '@angular/common/http';
import { Observable, tap } from 'rxjs';
import { environment } from '../../environments/environment';

export interface LoginResponse {
    username: string;
    role: string;
}

export interface CurrentUser {
    username: string;
    role: string;
}

export interface CsrfResponse {
    headerName: string;
    token: string;
}

@Injectable({
    providedIn: 'root'
})
export class AuthService {
    private readonly baseUrl = `${environment.apiUrl}/api/auth`;
    private currentUser: CurrentUser | null = null;
    private csrfToken: string | null = null;

    constructor(private http: HttpClient) { }

    login(username: string, password: string): Observable<LoginResponse> {
        return this.http.post<LoginResponse>(`${this.baseUrl}/login`, { username: username, password: password });
    }

    logoutOnServer(): Observable<void> {
        return this.http.post<void>(`${this.baseUrl}/logout`, {});
    }

    me(): Observable<CurrentUser> {
        return this.http.get<CurrentUser>(`${this.baseUrl}/me`);
    }

    loadCsrfToken(): void {
        this.fetchCsrfToken().subscribe({
            error: () => {
                this.csrfToken = null;
            }
        });
    }

    fetchCsrfToken(): Observable<CsrfResponse> {
        return this.http.get<CsrfResponse>(`${this.baseUrl}/csrf`).pipe(
            tap((response) => {
                this.csrfToken = response.token;
            })
        );
    }

    clearOldStorage(): void {
        localStorage.removeItem('token');
        localStorage.removeItem('username');
        localStorage.removeItem('role');
    }

    getCsrfToken(): string | null {
        return this.csrfToken;
    }

    setCurrentUser(user: CurrentUser): void {
        this.currentUser = user;
    }

    getRole(): string | null {
        if (this.currentUser === null) {
            return null;
        }
        return this.currentUser.role;
    }

    // zobrazenie mena v dashboarde
    getUsername(): string | null {
        if (this.currentUser === null) {
            return null;
        }
        return this.currentUser.username;
    }

    // zmaze hodnoty co uklada saveSession
    logout(): void {
        this.currentUser = null;
    }
}