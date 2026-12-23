import { ComponentFixture, TestBed } from '@angular/core/testing';
import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { Subject } from 'rxjs';

import { Alerts } from './alerts';
import { AlertDTO, AlertPage } from '../services/alert.service';
import { WebsocketService } from '../services/websocket.service';
import { AuthService } from '../services/auth.service';

const ALERTS_URL = 'http://localhost:8080/api/alerts';

function createAlert(id: number, severity: string, acknowledged: boolean, resolved: boolean): AlertDTO {
  return {
    id: id,
    deviceId: 1,
    deviceName: 'server-' + id,
    severity: severity,
    message: 'message ' + id,
    timestamp: '2026-11-16T12:00:00',
    acknowledged: acknowledged,
    resolved: resolved,
  };
}

function createPage(content: AlertDTO[]): AlertPage {
  return { content: content, totalPages: 1, totalElements: content.length, number: 0 };
}

describe('Alerts', () => {
  let fixture: ComponentFixture<Alerts>;
  let http: HttpTestingController;
  let alerts$: Subject<AlertDTO>;

  beforeEach(async () => {
    alerts$ = new Subject<AlertDTO>();

    await TestBed.configureTestingModule({
      imports: [Alerts],
      providers: [
        provideHttpClient(),
        provideHttpClientTesting(),
        { provide: WebsocketService, useValue: { alerts$: alerts$ } },
      ],
    }).compileComponents();

    http = TestBed.inject(HttpTestingController);
    fixture = TestBed.createComponent(Alerts);
    fixture.detectChanges();
  });

  afterEach(() => {
    http.verify();
  });

  async function respondWith(page: AlertPage): Promise<HTMLElement> {
    http.expectOne((request) => request.url === ALERTS_URL).flush(page);
    await fixture.whenStable();
    fixture.detectChanges();
    return fixture.nativeElement as HTMLElement;
  }

  it('requests the first page of ten alerts without filters', () => {
    const request = http.expectOne((req) => req.url === ALERTS_URL);

    expect(request.request.method).toBe('GET');
    expect(request.request.params.get('page')).toBe('0');
    expect(request.request.params.get('size')).toBe('10');
    expect(request.request.params.has('severity')).toBe(false);
    expect(request.request.params.has('resolved')).toBe(false);
    request.flush(createPage([]));
  });

  it('renders one row per alert', async () => {
    const element = await respondWith(createPage([
      createAlert(1, 'CRITICAL', false, false),
      createAlert(2, 'WARNING', false, false),
    ]));

    expect(element.querySelectorAll('.alert-row').length).toBe(2);
    expect(element.textContent).toContain('message 1');
    expect(element.textContent).toContain('server-2');
  });

  it('puts the lower case severity into the css class', async () => {
    const element = await respondWith(createPage([createAlert(1, 'CRITICAL', false, false)]));

    expect(element.querySelector('.alert-severity')?.classList.contains('critical')).toBe(true);
    expect(fixture.componentInstance.getSeverityClass('WARNING')).toBe('warning');
  });

  it('shows the state of every alert', async () => {
    const element = await respondWith(createPage([
      createAlert(1, 'CRITICAL', false, true),
      createAlert(2, 'WARNING', true, false),
      createAlert(3, 'WARNING', false, false),
    ]));

    const states = Array.from(element.querySelectorAll('.alert-state')).map((item) => item.textContent?.trim());
    expect(states).toEqual(['Resolved', 'Acknowledged', 'New']);
  });

  it('shows a message when there are no alerts', async () => {
    const element = await respondWith(createPage([]));

    expect(element.querySelector('.alerts-empty')?.textContent).toContain('No alerts found');
  });

  it('shows an error when the alerts cannot be loaded', async () => {
    http.expectOne((request) => request.url === ALERTS_URL)
      .flush('failure', { status: 500, statusText: 'Server Error' });
    await fixture.whenStable();
    fixture.detectChanges();

    const element = fixture.nativeElement as HTMLElement;
    expect(element.querySelector('.alerts-error')?.textContent).toContain('Could not load alerts');
  });


  it('adds a new alert from the websocket to the top', async () => {
    const element = await respondWith(createPage([createAlert(1, 'WARNING', false, false)]));

    alerts$.next(createAlert(2, 'CRITICAL', false, false));
    fixture.detectChanges();

    const messages = Array.from(element.querySelectorAll('.alert-message')).map((item) => item.textContent?.trim());
    expect(messages).toEqual(['message 2', 'message 1']);
  });

  it('updates a known alert instead of adding it again', async () => {
    const element = await respondWith(createPage([createAlert(1, 'WARNING', false, false)]));

    alerts$.next(createAlert(1, 'WARNING', true, false));
    fixture.detectChanges();

    expect(element.querySelectorAll('.alert-row').length).toBe(1);
    expect(element.querySelector('.alert-state')?.textContent?.trim()).toBe('Acknowledged');
  });

  it('ignores changes of alerts that are not on the page', async () => {
    const element = await respondWith(createPage([createAlert(1, 'WARNING', false, false)]));

    alerts$.next(createAlert(9, 'WARNING', false, true));
    fixture.detectChanges();

    expect(element.querySelectorAll('.alert-row').length).toBe(1);
  });

  it('keeps at most ten alerts', async () => {
    const list: AlertDTO[] = [];
    for (let i = 1; i <= 10; i++) {
      list.push(createAlert(i, 'WARNING', false, false));
    }
    const element = await respondWith(createPage(list));

    alerts$.next(createAlert(11, 'CRITICAL', false, false));
    fixture.detectChanges();

    expect(element.querySelectorAll('.alert-row').length).toBe(10);
    expect(element.querySelector('.alert-message')?.textContent?.trim()).toBe('message 11');
  });

  it('does not show the action buttons to a viewer', async () => {
    TestBed.inject(AuthService).setCurrentUser({ username: 'viewer', role: 'VIEWER' });
    const element = await respondWith(createPage([createAlert(1, 'WARNING', false, false)]));

    expect(element.querySelectorAll('.alert-btn').length).toBe(0);
  });

  it('lets an admin acknowledge an alert', async () => {
    TestBed.inject(AuthService).setCurrentUser({ username: 'admin', role: 'ADMIN' });
    const element = await respondWith(createPage([createAlert(1, 'WARNING', false, false)]));
    expect(element.querySelectorAll('.alert-btn').length).toBe(2);

    (element.querySelector('.alert-btn') as HTMLButtonElement).click();
    const request = http.expectOne(ALERTS_URL + '/1/acknowledge');
    expect(request.request.method).toBe('PATCH');
    request.flush(createAlert(1, 'WARNING', true, false));
    fixture.detectChanges();

    expect(element.querySelector('.alert-state')?.textContent?.trim()).toBe('Acknowledged');
  });

  it('shows an error when an action fails', async () => {
    TestBed.inject(AuthService).setCurrentUser({ username: 'admin', role: 'ADMIN' });
    const element = await respondWith(createPage([createAlert(1, 'WARNING', true, false)]));

    (element.querySelector('.alert-btn') as HTMLButtonElement).click();
    http.expectOne(ALERTS_URL + '/1/resolve').flush('failure', { status: 403, statusText: 'Forbidden' });
    fixture.detectChanges();

    expect(element.querySelector('.alerts-error')?.textContent).toContain('permission');
  });
});
