import { TestBed } from '@angular/core/testing';
import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { provideRouter } from '@angular/router';
import { RouterTestingHarness } from '@angular/router/testing';
import { DeviceDetail } from './device-detail';
import { DeviceDetailsDTO, DeviceDTO } from '../services/device.service';
import { ThresholdDTO } from '../services/threshold.service';

const DEVICES_URL = 'http://localhost:8080/api/devices';
const GB = 1024 * 1024 * 1024;
const HOUR = 60 * 60 * 1000;

function createDevice(id: number, simulated: boolean = false, status: string = 'ONLINE'): DeviceDTO {
  return { id: id, name: 'device-' + id, type: 'Windows', location: 'Office', status: status, simulated: simulated };
}

function createDetails(id: number): DeviceDetailsDTO {
  return {
    deviceId: id,
    osName: 'Windows',
    osRelease: '11',
    osVersion: '10.0.26100',
    architecture: 'AMD64',
    cpuLogicalCores: 8,
    cpuPhysicalCores: 4,
    ramTotalBytes: 16 * GB,
    disks: [{ mountpoint: 'C:\\', totalBytes: 512 * GB }],
    bootTime: new Date(Date.now() - 51 * HOUR).toISOString(),
    ipAddress: '192.168.1.20',
    agentVersion: '1.2.0',
    pythonVersion: '3.12.1',
    updatedAt: new Date().toISOString(),
  };
}

function createThresholds(id: number): ThresholdDTO {
  return {
    id: null,
    deviceId: id,
    cpuWarning: 75,
    cpuCritical: 90,
    ramWarning: 75,
    ramCritical: 90,
    diskWarning: 75,
    diskCritical: 90,
    latencyWarningMs: 200,
    latencyCriticalMs: 500,
  };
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

  function answer(id: number, device: DeviceDTO, details: DeviceDetailsDTO | null): void {
    http.expectOne(`${DEVICES_URL}/${id}`).flush(device);
    const detailsRequest = http.expectOne(`${DEVICES_URL}/${id}/details`);
    if (details === null) {
      detailsRequest.flush({ message: 'Not reported yet' }, { status: 404, statusText: 'Not Found' });
    } else {
      detailsRequest.flush(details);
    }
    http.expectOne(`${DEVICES_URL}/${id}/thresholds`).flush(createThresholds(id));
    harness.detectChanges();
  }

  function pageText(): string {
    const page = harness.routeNativeElement as HTMLElement;
    return page.textContent;
  }

  function errorBox(): HTMLElement | null {
    const page = harness.routeNativeElement as HTMLElement;
    return page.querySelector('[role="alert"]');
  }

  it('shows the device, its details and its limits', async () => {
    await openPage('/devices/1');
    answer(1, createDevice(1), createDetails(1));

    const text = pageText();
    expect(text).toContain('device-1');
    expect(text).toContain('Healthy');
    expect(text).toContain('Windows 11');
    expect(text).toContain('4 physical / 8 logical');
    expect(text).toContain('16.0 GB');
    expect(text).toContain('C:\\ – 512.0 GB');
    expect(text).toContain('192.168.1.20');
    expect(text).toContain('2 d 3 h');
    expect(text).toContain('75 % / 90 %');
    expect(text).toContain('200 ms / 500 ms');
    expect(text).not.toContain('3.12.1');
    expect(errorBox()).toBeNull();
  });

  it('shows dashes and a short note when the device has not reported its details', async () => {
    await openPage('/devices/2');
    answer(2, createDevice(2), null);

    expect(pageText()).toContain('This device has not reported its details yet.');
    expect(component.getOperatingSystem()).toBe('–');
    expect(component.getCpuCores()).toBe('–');
    expect(errorBox()).toBeNull();
  });

  it('explains that simulated devices have no details', async () => {
    await openPage('/devices/3');
    answer(3, createDevice(3, true), null);

    expect(pageText()).toContain('Simulated devices do not report hardware details.');
  });

  it('shows a readable error when the server fails', async () => {
    await openPage('/devices/4');
    http.expectOne(`${DEVICES_URL}/4`).flush(createDevice(4));
    http.expectOne(`${DEVICES_URL}/4/details`).flush({}, { status: 500, statusText: 'Server Error' });
    http.expectOne(`${DEVICES_URL}/4/thresholds`).flush(createThresholds(4));
    harness.detectChanges();

    expect(errorBox()?.textContent).toContain('Something went wrong on the server');
  });

  it('shows Device not found for a device that does not exist', async () => {
    await openPage('/devices/99999');
    http.expectOne(`${DEVICES_URL}/99999`).flush({}, { status: 404, statusText: 'Not Found' });
    http.expectOne(`${DEVICES_URL}/99999/details`).flush({}, { status: 404, statusText: 'Not Found' });
    http.expectOne(`${DEVICES_URL}/99999/thresholds`).flush({}, { status: 404, statusText: 'Not Found' });
    harness.detectChanges();

    expect(pageText()).toContain('Device not found');
    expect(errorBox()).toBeNull();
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
    http.expectOne(`${DEVICES_URL}/1/details`);
    http.expectOne(`${DEVICES_URL}/1/thresholds`);

    await openPage('/devices/2');
    expect(component).toBe(first);
    expect(oldRequest.cancelled).toBe(true);

    answer(2, createDevice(2), createDetails(2));
    expect(pageText()).toContain('device-2');
  });

  it('shows no uptime for an offline device', async () => {
    await openPage('/devices/5');
    answer(5, createDevice(5, false, 'OFFLINE'), createDetails(5));

    expect(component.getUptime()).toBe('–');
  });

  it('formats sizes and uptime', async () => {
    await openPage('/devices/abc');
    const now = Date.now();

    expect(component.formatBytes(null)).toBe('–');
    expect(component.formatBytes(8 * GB)).toBe('8.0 GB');
    expect(component.formatBytes(2048 * GB)).toBe('2.0 TB');
    expect(component.formatUptime(null, now)).toBe('–');
    expect(component.formatUptime(new Date(now - 76 * HOUR).toISOString(), now)).toBe('3 d 4 h');
    expect(component.formatUptime(new Date(now - 2 * HOUR - 5 * 60 * 1000).toISOString(), now)).toBe('2 h 5 min');
    expect(component.formatUptime(new Date(now + HOUR).toISOString(), now)).toBe('–');
  });
});