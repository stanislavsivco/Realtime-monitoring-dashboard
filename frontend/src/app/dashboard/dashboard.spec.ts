import { Directive, input } from '@angular/core';
import { ComponentFixture, TestBed } from '@angular/core/testing';
import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { provideRouter } from '@angular/router';
import { BaseChartDirective } from 'ng2-charts';
import { Subject } from 'rxjs';
import { Dashboard } from './dashboard';
import { DeviceDTO } from '../services/device.service';
import { MetricDTO } from '../services/metric.service';
import { ThresholdDTO } from '../services/threshold.service';
import { WebsocketService } from '../services/websocket.service';
import { ThemeService } from '../services/theme.service';

const DEVICES_URL = 'http://localhost:8080/api/devices';

@Directive({ selector: 'canvas[baseChart]' })
class FakeChart {
  type = input<string>();
  data = input<unknown>();
  options = input<unknown>();
}

function createDevice(id: number, type: string, status: string = 'ONLINE', simulated: boolean = false): DeviceDTO {
  return { id: id, name: 'device-' + id, type: type, location: 'DC1', status: status, simulated: simulated };
}

function createMetric(deviceId: number, cpu: number, minutesAgo: number = 0): MetricDTO {
  return {
    id: 1,
    deviceId: deviceId,
    timestamp: new Date(Date.now() - minutesAgo * 60 * 1000).toISOString(),
    disk: 30,
    ram: 40,
    latencyMs: 20,
    cpu: cpu,
    networkInMbps: 5,
    networkOutMbps: 6,
  };
}

function createThresholds(deviceId: number): ThresholdDTO {
  return {
    id: null,
    deviceId: deviceId,
    cpuWarning: 80,
    cpuCritical: 90,
    ramWarning: 80,
    ramCritical: 90,
    diskWarning: 75,
    diskCritical: 90,
    latencyWarningMs: 100,
    latencyCriticalMs: 250,
  };
}

describe('Dashboard', () => {
  let fixture: ComponentFixture<Dashboard>;
  let component: Dashboard;
  let http: HttpTestingController;
  let metrics$: Subject<MetricDTO>;
  let devices$: Subject<DeviceDTO>;
  let deletedDevices$: Subject<number>;

  beforeEach(async () => {
    metrics$ = new Subject<MetricDTO>();
    devices$ = new Subject<DeviceDTO>();
    deletedDevices$ = new Subject<number>();

    await TestBed.configureTestingModule({
      imports: [Dashboard],
      providers: [
        provideHttpClient(),
        provideHttpClientTesting(),
        provideRouter([]),
        { provide: WebsocketService, useValue: { metrics$: metrics$, devices$: devices$, deletedDevices$: deletedDevices$ } },
      ],
    })
      .overrideComponent(Dashboard, { remove: { imports: [BaseChartDirective] }, add: { imports: [FakeChart] } })
      .compileComponents();

    http = TestBed.inject(HttpTestingController);
    fixture = TestBed.createComponent(Dashboard);
    component = fixture.componentInstance;
    fixture.detectChanges();
  });

  afterEach(() => {
    http.verify();
  });

  function loadDevices(list: DeviceDTO[]): void {
    http.expectOne(DEVICES_URL).flush(list);
  }

  function loadDeviceData(metric: MetricDTO, history: MetricDTO[] = []): void {
    http.expectOne(`${DEVICES_URL}/${metric.deviceId}/metrics/latest`).flush(metric);
    http.expectOne((request) => request.url === `${DEVICES_URL}/${metric.deviceId}/metrics`).flush({ content: history });
    http.expectOne(`${DEVICES_URL}/${metric.deviceId}/thresholds`).flush(createThresholds(metric.deviceId));
  }

  it('shows all devices and selects the first one with its data', () => {
    loadDevices([createDevice(1, 'Laptop'), createDevice(2, 'Server')]);
    loadDeviceData(createMetric(1, 42));

    expect(component.selectedFilter()).toBe('all');
    expect(component.visibleDevices().map((device) => device.id)).toEqual([1, 2]);
    expect(component.selectedDeviceId()).toBe(1);
    expect(component.cpuUsage()).toBe(42);
    expect(component.thresholds()?.cpuWarning).toBe(80);
  });

  it('links the Details button to the page of the selected device', () => {
    loadDevices([createDevice(7, 'Laptop')]);
    loadDeviceData(createMetric(7, 10));
    fixture.detectChanges();

    const link = fixture.nativeElement.querySelector('.details-link') as HTMLAnchorElement;
    expect(link.getAttribute('href')).toBe('/devices/7');
  });

  it('asks for the last hour of history and keeps it from the oldest metric', () => {
    loadDevices([createDevice(1, 'Laptop')]);

    http.expectOne(`${DEVICES_URL}/1/metrics/latest`).flush(createMetric(1, 30));
    const request = http.expectOne((item) => item.url === `${DEVICES_URL}/1/metrics`);
    expect(request.request.params.get('size')).toBe('1000');
    expect(request.request.params.get('startDate')).toMatch(/^\d{4}-\d{2}-\d{2}T\d{2}:\d{2}:\d{2}$/);
    request.flush({ content: [createMetric(1, 30, 1), createMetric(1, 20, 10)] });
    http.expectOne(`${DEVICES_URL}/1/thresholds`).flush(createThresholds(1));

    expect(component.history().map((metric) => metric.cpu)).toEqual([20, 30]);
    expect(component.cpuChartData().datasets[0].data).toEqual([20, 30]);
    expect(component.getChange('cpu')).toBe(10);
    expect(component.formatChange('cpu', 'pp')).toBe('+10 pp');
  });

  it('filters by device type', () => {
    loadDevices([createDevice(1, 'Laptop'), createDevice(2, 'Server'), createDevice(3, 'Router')]);
    loadDeviceData(createMetric(1, 42));

    component.selectFilter('servers');
    loadDeviceData(createMetric(2, 77));

    expect(component.visibleDevices().map((device) => device.id)).toEqual([2]);
    expect(component.selectedDeviceId()).toBe(2);
    expect(component.cpuUsage()).toBe(77);
  });

  it('filters by status across all device types', () => {
    loadDevices([
      createDevice(1, 'Laptop', 'ONLINE'),
      createDevice(2, 'Server', 'CRITICAL'),
      createDevice(3, 'Router', 'CRITICAL'),
    ]);
    loadDeviceData(createMetric(1, 42));

    component.selectFilter('critical');
    loadDeviceData(createMetric(2, 95));

    expect(component.visibleDevices().map((device) => device.id)).toEqual([2, 3]);
    expect(component.selectedDeviceId()).toBe(2);
  });

  it('keeps the selected device when the new filter still shows it', () => {
    loadDevices([createDevice(1, 'Laptop'), createDevice(2, 'Server')]);
    loadDeviceData(createMetric(1, 42));

    component.selectFilter('computers');

    expect(component.selectedDeviceId()).toBe(1);
  });

  it('keeps the selected device when it changes status and leaves the filter', () => {
    loadDevices([createDevice(1, 'Laptop'), createDevice(2, 'Laptop')]);
    loadDeviceData(createMetric(1, 42));
    component.selectFilter('ok');

    devices$.next(createDevice(1, 'Laptop', 'CRITICAL'));

    expect(component.visibleDevices().map((device) => device.id)).toEqual([2]);
    expect(component.selectedDeviceId()).toBe(1);
  });

  it('clears the selection and the metrics for a filter without devices', () => {
    loadDevices([createDevice(1, 'Laptop')]);
    loadDeviceData(createMetric(1, 42));

    component.selectFilter('routers');

    expect(component.selectedDeviceId()).toBeNull();
    expect(component.cpuUsage()).toBeNull();
    expect(component.history().length).toBe(0);
    expect(component.selectedDevice()).toBeNull();
  });

  it('counts the devices of every filter', () => {
    loadDevices([
      createDevice(1, 'Laptop', 'ONLINE'),
      createDevice(2, 'Server', 'WARNING'),
      createDevice(3, 'Router', 'OFFLINE'),
    ]);
    loadDeviceData(createMetric(1, 42));

    expect(component.countDevices('all')).toBe(3);
    expect(component.countDevices('ok')).toBe(1);
    expect(component.countDevices('warning')).toBe(1);
    expect(component.countDevices('critical')).toBe(0);
    expect(component.countDevices('servers')).toBe(1);
    expect(component.countDevices('routers')).toBe(1);
  });

  it('searches devices by name', () => {
    loadDevices([createDevice(1, 'Laptop'), createDevice(12, 'Server'), createDevice(3, 'Router')]);
    loadDeviceData(createMetric(1, 42));

    component.searchText.set('DEVICE-1');

    expect(component.visibleDevices().map((device) => device.id)).toEqual([1, 12]);
  });

  it('applies websocket metrics only for the selected device and adds them to the history', () => {
    loadDevices([createDevice(1, 'Laptop')]);
    loadDeviceData(createMetric(1, 10));

    metrics$.next(createMetric(2, 99));
    expect(component.cpuUsage()).toBe(10);
    expect(component.history().length).toBe(0);

    metrics$.next(createMetric(1, 55));
    expect(component.cpuUsage()).toBe(55);
    expect(component.history().map((metric) => metric.cpu)).toEqual([55]);
  });

  it('drops metrics older than one hour from the history', () => {
    loadDevices([createDevice(1, 'Laptop')]);
    loadDeviceData(createMetric(1, 10), [createMetric(1, 10, 30), createMetric(1, 5, 70)]);

    metrics$.next(createMetric(1, 15));

    expect(component.history().map((metric) => metric.cpu)).toEqual([10, 15]);
  });

  it('collects the cpu values of every device for the small charts', () => {
    loadDevices([createDevice(1, 'Laptop'), createDevice(2, 'Server')]);
    loadDeviceData(createMetric(1, 10));

    metrics$.next(createMetric(2, 40));
    metrics$.next(createMetric(2, 60));

    expect(component.cpuHistory().get(2)).toEqual([40, 60]);
    expect(component.getDeviceCpuText(2)).toBe('60%');
    expect(component.getDeviceCpuText(1)).toBe('–');
    expect(component.getSparklinePoints(2)).not.toBe('');
  });

  it('computes the share of the warning limit', () => {
    loadDevices([createDevice(1, 'Laptop')]);
    loadDeviceData(createMetric(1, 40));

    expect(component.getBarWidth('cpu')).toBe(50);
    expect(component.radarChartData().datasets[0].data).toEqual([50, 50, 40, 20]);
    expect(component.formatValue('cpu')).toBe('40 %');
    expect(component.formatValue('ping')).toBe('20 ms');
    expect(component.formatValue('networkIn')).toBe('5 Mbps');
  });

  it('shows the first value of a device right away', () => {
    loadDevices([createDevice(1, 'Laptop')]);
    loadDeviceData(createMetric(1, 42));

    expect(component.formatShownValue('cpu')).toBe('42 %');
    expect(component.formatShownValue('networkOut')).toBe('6 Mbps');
  });

  it('moves a shown value smoothly to the new metric', async () => {
    loadDevices([createDevice(1, 'Laptop')]);
    loadDeviceData(createMetric(1, 42));

    metrics$.next(createMetric(1, 60));

    expect(component.formatValue('cpu')).toBe('60 %');
    expect(component.formatShownValue('cpu')).toBe('42 %');
    await new Promise((resolve) => setTimeout(resolve, 700));
    expect(component.formatShownValue('cpu')).toBe('60 %');
  });

  it('does not move the shown values from the previous device', () => {
    loadDevices([createDevice(1, 'Laptop'), createDevice(2, 'Laptop')]);
    loadDeviceData(createMetric(1, 42));

    component.selectDevice(2);
    expect(component.formatShownValue('cpu')).toBe('–');
    loadDeviceData(createMetric(2, 70));

    expect(component.formatShownValue('cpu')).toBe('70 %');
  });

  it('keeps the data when the selected device is clicked again', () => {
    loadDevices([createDevice(1, 'Laptop')]);
    loadDeviceData(createMetric(1, 42), [createMetric(1, 40, 5)]);

    component.selectDevice(1);

    http.expectNone(`${DEVICES_URL}/1/metrics/latest`);
    expect(component.cpuUsage()).toBe(42);
    expect(component.history().length).toBe(1);
  });

  it('loads the data again when the selected device is clicked after an error', () => {
    loadDevices([createDevice(1, 'Laptop')]);
    http.expectOne(`${DEVICES_URL}/1/metrics/latest`).flush('failure', { status: 500, statusText: 'Server Error' });
    http.expectOne((request) => request.url === `${DEVICES_URL}/1/metrics`).flush({ content: [] });
    http.expectOne(`${DEVICES_URL}/1/thresholds`).flush(createThresholds(1));
    expect(component.metricError()).not.toBe('');

    component.selectDevice(1);
    loadDeviceData(createMetric(1, 42));

    expect(component.metricError()).toBe('');
    expect(component.cpuUsage()).toBe(42);
  });

  it('shows the loading state until the first device has its data', () => {
    expect(component.isLoading()).toBe(true);

    loadDevices([createDevice(1, 'Laptop')]);
    expect(component.isLoading()).toBe(true);

    loadDeviceData(createMetric(1, 42));
    expect(component.isLoading()).toBe(false);
  });

  it('stops loading when there are no devices', () => {
    loadDevices([]);

    expect(component.isLoading()).toBe(false);
  });

  it('reads the chart colors again when the theme changes', () => {
    loadDevices([]);
    const optionsBefore = component.bigChartOptions();
    document.documentElement.style.setProperty('--cpu-color', '#111111');

    TestBed.inject(ThemeService).setTheme('dark');
    fixture.detectChanges();

    expect(component.cpuChartData().datasets[0].borderColor).toBe('#111111');
    expect(component.bigChartOptions()).not.toBe(optionsBefore);
    document.documentElement.style.removeProperty('--cpu-color');
    document.documentElement.removeAttribute('data-theme');
    localStorage.clear();
  });

  it('adds a device announced over the websocket and selects it', () => {
    loadDevices([]);

    devices$.next(createDevice(7, 'Laptop'));
    loadDeviceData(createMetric(7, 33));

    expect(component.devices().length).toBe(1);
    expect(component.selectedDeviceId()).toBe(7);
  });

  it('replaces a known device instead of adding it twice', () => {
    loadDevices([createDevice(1, 'Laptop')]);
    loadDeviceData(createMetric(1, 10));

    devices$.next(createDevice(1, 'Laptop', 'CRITICAL'));

    expect(component.devices().length).toBe(1);
    expect(component.devices()[0].status).toBe('CRITICAL');
  });

  it('removes a deleted device and selects the next one', () => {
    loadDevices([createDevice(1, 'Laptop'), createDevice(2, 'Laptop')]);
    loadDeviceData(createMetric(1, 10));

    deletedDevices$.next(1);
    loadDeviceData(createMetric(2, 20));

    expect(component.devices().map((device) => device.id)).toEqual([2]);
    expect(component.selectedDeviceId()).toBe(2);
    expect(component.cpuUsage()).toBe(20);
  });

  it('stays empty when the devices cannot be loaded', () => {
    vi.spyOn(console, 'error').mockImplementation(() => undefined);

    http.expectOne(DEVICES_URL).flush('failure', { status: 500, statusText: 'Server Error' });

    expect(component.devices().length).toBe(0);
    expect(component.visibleDevices().length).toBe(0);
    expect(component.selectedDeviceId()).toBeNull();
    expect(component.devicesError()).not.toBe('');
    expect(component.isLoading()).toBe(false);
  });

  it('maps device types to categories', () => {
    loadDevices([]);

    expect(component.getCategory(createDevice(1, 'Server'))).toBe('servers');
    expect(component.getCategory(createDevice(1, 'Database'))).toBe('servers');
    expect(component.getCategory(createDevice(1, 'Storage'))).toBe('servers');
    expect(component.getCategory(createDevice(1, 'Router'))).toBe('routers');
    expect(component.getCategory(createDevice(1, 'Laptop'))).toBe('computers');
  });

  it('maps statuses to css classes and labels', () => {
    loadDevices([]);

    expect(component.getStatusClass('ONLINE')).toBe('ok');
    expect(component.getStatusClass('WARNING')).toBe('warning');
    expect(component.getStatusClass('CRITICAL')).toBe('critical');
    expect(component.getStatusClass('OFFLINE')).toBe('offline');
    expect(component.getStatusLabel('ONLINE')).toBe('Healthy');
    expect(component.getStatusLabel('OFFLINE')).toBe('Offline');
  });

  it('labels the source of a device', () => {
    loadDevices([]);

    expect(component.getSourceLabel(createDevice(1, 'Server', 'ONLINE', true))).toBe('Simulated');
    expect(component.getSourceClass(createDevice(1, 'Server', 'ONLINE', true))).toBe('simulated');
    expect(component.getSourceLabel(createDevice(1, 'Server', 'ONLINE', false))).toBe('Agent');
    expect(component.getSourceClass(createDevice(1, 'Server', 'ONLINE', false))).toBe('agent');
  });
});
