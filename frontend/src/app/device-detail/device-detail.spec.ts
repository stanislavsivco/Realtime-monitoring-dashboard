import { TestBed } from '@angular/core/testing';
import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { provideRouter } from '@angular/router';
import { RouterTestingHarness } from '@angular/router/testing';
import { DeviceDetail } from './device-detail';
import { DeviceDTO } from '../services/device.service';

const DEVICES_URL = 'http://localhost:8080/api/devices';

function createDevice(id: number, simulated: boolean = false): DeviceDTO {
  return { id: id, name: 'device-' + id, type: 'Windows', location: 'Office', status: 'ONLINE', simulated: simulated };
}

describe('DeviceDetail', () => {
  let harness: RouterTestingHarness;
  let http: HttpTestingController;
  let component: DeviceDetail;

  beforeEach(async () => {
    TestBed.configureTestingModule({
      providers: [
        provideHttpClient(),
        provideHttpClientTesting(),
        provideRouter([{ path: 'devices/:id', component: DeviceDetail }]),
      ],
    });
    http = TestBed.inject(HttpTestingController);
    harness = await RouterTestingHarness.create();
  });

  afterEach(() => {
    http.verify();
  });

  async function openPage(url: string): Promise<void> {
    component = await harness.navigateByUrl(url, DeviceDetail);
  }

  function pageText(): string {
    const page = harness.routeNativeElement as HTMLElement;
    return page.textContent;
  }

  function errorBox(): HTMLElement | null {
    const page = harness.routeNativeElement as HTMLElement;
    return page.querySelector('[role="alert"]');
  }

  it('shows the name, status, source, type and location of the device', async () => {
    await openPage('/devices/1');
    http.expectOne(`${DEVICES_URL}/1`).flush(createDevice(1, true));
    harness.detectChanges();

    const text = pageText();
    expect(text).toContain('device-1');
    expect(text).toContain('Healthy');
    expect(text).toContain('Simulated');
    expect(text).toContain('Windows');
    expect(text).toContain('Office');
    expect(errorBox()).toBeNull();
  });

  it('shows Device not found for a device that does not exist', async () => {
    await openPage('/devices/99999');
    http.expectOne(`${DEVICES_URL}/99999`).flush({}, { status: 404, statusText: 'Not Found' });
    harness.detectChanges();

    expect(pageText()).toContain('Device not found');
    expect(errorBox()).toBeNull();
  });

  it('shows a readable error when the server fails', async () => {
    await openPage('/devices/4');
    http.expectOne(`${DEVICES_URL}/4`).flush({}, { status: 500, statusText: 'Server Error' });
    harness.detectChanges();

    expect(errorBox()?.textContent).toContain('Something went wrong on the server');
  });

  it('sends no request for an invalid id', async () => {
    await openPage('/devices/abc');
    harness.detectChanges();

    expect(pageText()).toContain('Device not found');
    expect(component.parseId('0')).toBeNull();
    expect(component.parseId('-1')).toBeNull();
    expect(component.parseId('1.5')).toBeNull();
    expect(component.parseId('99999999999999999999')).toBeNull();
    expect(component.parseId('12')).toBe(12);
  });

  it('loads the new device when the id in the address changes', async () => {
    await openPage('/devices/1');
    const first = component;
    const oldRequest = http.expectOne(`${DEVICES_URL}/1`);

    await openPage('/devices/2');
    expect(component).toBe(first);
    expect(oldRequest.cancelled).toBe(true);

    http.expectOne(`${DEVICES_URL}/2`).flush(createDevice(2));
    harness.detectChanges();
    expect(pageText()).toContain('device-2');
  });
});