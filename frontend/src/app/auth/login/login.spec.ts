import { ComponentFixture, TestBed } from '@angular/core/testing';
import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { Router, provideRouter } from '@angular/router';

import { Login } from './login';

const LOGIN_URL = 'http://localhost:8080/api/auth/login';
const ME_URL = 'http://localhost:8080/api/auth/me';
const CSRF_URL = 'http://localhost:8080/api/auth/csrf';

describe('Login', () => {
  let http: HttpTestingController;
  let navigate: ReturnType<typeof vi.spyOn>;

  beforeEach(async () => {
    localStorage.clear();
    await TestBed.configureTestingModule({
      imports: [Login],
      providers: [provideHttpClient(), provideHttpClientTesting(), provideRouter([])],
    }).compileComponents();

    http = TestBed.inject(HttpTestingController);
    navigate = vi.spyOn(TestBed.inject(Router), 'navigate').mockResolvedValue(true);
  });

  afterEach(() => {
    http.verify();
    localStorage.clear();
  });

  function createLogin(): ComponentFixture<Login> {
    const fixture = TestBed.createComponent(Login);
    fixture.detectChanges();
    return fixture;
  }

  function createLoggedOutLogin(): ComponentFixture<Login> {
    const fixture = createLogin();
    http.expectOne(ME_URL).flush({}, { status: 401, statusText: 'Unauthorized' });
    return fixture;
  }

  function submit(fixture: ComponentFixture<Login>, username: string, password: string): void {
    const element = fixture.nativeElement as HTMLElement;
    (element.querySelector('#username') as HTMLInputElement).value = username;
    (element.querySelector('#password') as HTMLInputElement).value = password;
    (element.querySelector('.login-button') as HTMLButtonElement).click();
  }

  async function errorText(fixture: ComponentFixture<Login>): Promise<string | null | undefined> {
    await fixture.whenStable();
    fixture.detectChanges();
    return (fixture.nativeElement as HTMLElement).querySelector('.login-error')?.textContent;
  }

  it('asks for both fields and sends nothing when one is empty', async () => {
    const fixture = createLoggedOutLogin();

    submit(fixture, 'admin', '');

    expect(await errorText(fixture)).toContain('Enter username and password');
  });

  it('loads the CSRF token and opens the dashboard after a successful login', () => {
    const fixture = createLoggedOutLogin();

    submit(fixture, 'admin', 'test-password');
    const request = http.expectOne(LOGIN_URL);
    expect(request.request.method).toBe('POST');
    expect(request.request.body).toEqual({ username: 'admin', password: 'test-password' });
    request.flush({ token: 'jwt-token', username: 'admin', role: 'ADMIN' });
    http.expectOne(CSRF_URL).flush({ headerName: 'X-XSRF-TOKEN', token: 'csrf-token' });

    expect(navigate).toHaveBeenCalledWith(['/dashboard']);
  });

  it('does not store the token in localStorage', () => {
    const fixture = createLoggedOutLogin();

    submit(fixture, 'admin', 'test-password');
    http.expectOne(LOGIN_URL).flush({ token: 'jwt-token', username: 'admin', role: 'ADMIN' });
    http.expectOne(CSRF_URL).flush({ headerName: 'X-XSRF-TOKEN', token: 'csrf-token' });

    expect(localStorage.getItem('token')).toBeNull();
  });

  it('shows a wrong credentials message on 401', async () => {
    const fixture = createLoggedOutLogin();

    submit(fixture, 'admin', 'wrong-password');
    http.expectOne(LOGIN_URL).flush({}, { status: 401, statusText: 'Unauthorized' });

    expect(await errorText(fixture)).toContain('Wrong username or password');
    expect(navigate).not.toHaveBeenCalled();
  });

  it('shows a generic message on other errors', async () => {
    const fixture = createLoggedOutLogin();

    submit(fixture, 'admin', 'test-password');
    http.expectOne(LOGIN_URL).flush({}, { status: 500, statusText: 'Server Error' });

    expect(await errorText(fixture)).toContain('Login failed, try again later');
  });

  it('redirects to the dashboard when the user is already logged in', () => {
    createLogin();
    http.expectOne(ME_URL).flush({ username: 'admin', role: 'ADMIN' });

    expect(navigate).toHaveBeenCalledWith(['/dashboard']);
  });

  it('does not redirect when the user is not logged in', () => {
    createLoggedOutLogin();

    expect(navigate).not.toHaveBeenCalled();
  });
});