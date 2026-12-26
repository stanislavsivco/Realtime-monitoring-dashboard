import { TestBed } from '@angular/core/testing';
import { provideHttpClient } from '@angular/common/http';
import { provideHttpClientTesting } from '@angular/common/http/testing';

import { AuthService } from './auth.service';

describe('AuthService', () => {
    beforeEach(() => {
        TestBed.configureTestingModule({
            providers: [provideHttpClient(), provideHttpClientTesting()],
        });
    });

    afterEach(() => {
        localStorage.clear();
    });

    it('removes the old session keys from localStorage', () => {
        localStorage.setItem('token', 'old');
        localStorage.setItem('username', 'admin');
        localStorage.setItem('role', 'ADMIN');
        localStorage.setItem('other', 'keep');

        TestBed.inject(AuthService).clearOldStorage();

        expect(localStorage.getItem('token')).toBeNull();
        expect(localStorage.getItem('username')).toBeNull();
        expect(localStorage.getItem('role')).toBeNull();
        expect(localStorage.getItem('other')).toBe('keep');
    });
});