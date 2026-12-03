import { ComponentFixture, TestBed } from '@angular/core/testing';
import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';

import { Alerts } from './alerts';
import { AlertDTO, AlertPage } from '../services/alert.service';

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

  beforeEach(async () => {
    await TestBed.configureTestingModule({
      imports: [Alerts],
      providers: [provideHttpClient(), provideHttpClientTesting()],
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
});
