import { TestBed } from '@angular/core/testing';
import { HttpClient, provideHttpClient, withInterceptors } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { provideRouter } from '@angular/router';

import { authInterceptor } from './auth.interceptor';
import { WebsocketService } from './websocket.service';
import { environment } from '../../environments/environment';

const CSRF_URL = environment.apiUrl + '/api/auth/csrf';
const DEVICES_URL = environment.apiUrl + '/api/devices';

describe('authInterceptor', () => {
    let http: HttpClient;
    let httpTesting: HttpTestingController;

    beforeEach(() => {
        TestBed.configureTestingModule({
            providers: [
                provideHttpClient(withInterceptors([authInterceptor])),
                provideHttpClientTesting(),
                provideRouter([]),
                { provide: WebsocketService, useValue: { disconnect: vi.fn() } },
            ],
        });
        http = TestBed.inject(HttpClient);
        httpTesting = TestBed.inject(HttpTestingController);
    });

    afterEach(() => {
        httpTesting.verify();
    });

    it('loads the CSRF token first when it is missing', () => {
        http.post(DEVICES_URL, {}).subscribe();

        httpTesting.expectOne(CSRF_URL).flush({ headerName: 'X-XSRF-TOKEN', token: 'abc' });
        const request = httpTesting.expectOne(DEVICES_URL);
        expect(request.request.headers.get('X-XSRF-TOKEN')).toBe('abc');
        expect(request.request.withCredentials).toBe(true);
        request.flush({});
    });

    it('does not send the request when the CSRF token cannot be loaded', () => {
        let failed = false;
        http.post(DEVICES_URL, {}).subscribe({
            error: () => {
                failed = true;
            }
        });

        httpTesting.expectOne(CSRF_URL).flush('failure', { status: 503, statusText: 'Service Unavailable' });

        httpTesting.expectNone(DEVICES_URL);
        expect(failed).toBe(true);
    });

    it('uses the token it already has', () => {
        http.post(DEVICES_URL, {}).subscribe();
        httpTesting.expectOne(CSRF_URL).flush({ headerName: 'X-XSRF-TOKEN', token: 'abc' });
        httpTesting.expectOne(DEVICES_URL).flush({});

        http.delete(DEVICES_URL + '/1').subscribe();

        httpTesting.expectNone(CSRF_URL);
        const request = httpTesting.expectOne(DEVICES_URL + '/1');
        expect(request.request.headers.get('X-XSRF-TOKEN')).toBe('abc');
        request.flush(null);
    });

    it('does not load a token for GET requests', () => {
        http.get(DEVICES_URL).subscribe();

        httpTesting.expectNone(CSRF_URL);
        const request = httpTesting.expectOne(DEVICES_URL);
        expect(request.request.headers.has('X-XSRF-TOKEN')).toBe(false);
        request.flush([]);
    });

    it('sends no cookie and no token to another server', () => {
        http.post('https://example.com/api', {}).subscribe();

        httpTesting.expectNone(CSRF_URL);
        const request = httpTesting.expectOne('https://example.com/api');
        expect(request.request.withCredentials).toBe(false);
        expect(request.request.headers.has('X-XSRF-TOKEN')).toBe(false);
        request.flush({});
    });
});