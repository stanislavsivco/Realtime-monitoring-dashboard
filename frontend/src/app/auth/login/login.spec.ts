import { ComponentFixture, TestBed } from '@angular/core/testing';
import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { Router, provideRouter } from '@angular/router';

import { Login } from './login';

const LOGIN_URL = 'http://localhost:8080/api/auth/login';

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
    const fixture = createLogin();

    submit(fixture, 'admin', '');

    expect(await errorText(fixture)).toContain('Enter username and password');
  });

  it('stores the session and opens the dashboard after a successful login', () => {
    const fixture = createLogin();

    submit(fixture, 'admin', 'test-password');
    const request = http.expectOne(LOGIN_URL);
    expect(request.request.method).toBe('POST');
    expect(request.request.body).toEqual({ username: 'admin', password: 'test-password' });
    request.flush({ token: 'jwt-token', username: 'admin', role: 'ADMIN' });

    expect(localStorage.getItem('token')).toBe('jwt-token');
    expect(localStorage.getItem('username')).toBe('admin');
    expect(localStorage.getItem('role')).toBe('ADMIN');
    expect(navigate).toHaveBeenCalledWith(['/dashboard']);
  });

  it('shows a wrong credentials message on 401', async () => {
    const fixture = createLogin();

    submit(fixture, 'admin', 'wrong-password');
    http.expectOne(LOGIN_URL).flush({}, { status: 401, statusText: 'Unauthorized' });

    expect(await errorText(fixture)).toContain('Wrong username or password');
    expect(localStorage.getItem('token')).toBeNull();
  });

  it('shows a generic message on other errors', async () => {
    const fixture = createLogin();

    submit(fixture, 'admin', 'test-password');
    http.expectOne(LOGIN_URL).flush({}, { status: 500, statusText: 'Server Error' });

    expect(await errorText(fixture)).toContain('Login failed, try again later');
  });

  it('redirects to the dashboard when the user is already logged in', () => {
    localStorage.setItem('token', 'existing-token');

    createLogin();

    expect(navigate).toHaveBeenCalledWith(['/dashboard']);
  });

  it('does not redirect when the user is not logged in', () => {
    createLogin();

    expect(navigate).not.toHaveBeenCalled();
  });
});
