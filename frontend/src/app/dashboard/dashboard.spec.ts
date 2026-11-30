import { ComponentFixture, TestBed } from '@angular/core/testing';
import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { Subject } from 'rxjs';

import { Dashboard } from './dashboard';
import { DeviceDTO } from '../services/device.service';
import { MetricDTO } from '../services/metric.service';
import { WebsocketService } from '../services/websocket.service';

const DEVICES_URL = 'http://localhost:8080/api/devices';

function createDevice(id: number, type: string, simulated: boolean = false): DeviceDTO {
  return { id: id, name: 'device-' + id, type: type, location: 'DC1', status: 'ONLINE', simulated: simulated };
}

function createMetric(deviceId: number, cpu: number): MetricDTO {
  return {
    id: 1,
    deviceId: deviceId,
    timestamp: '2026-11-16T12:00:00',
    disk: 30,
    ram: 40,
    latencyMs: 20,
    cpu: cpu,
    networkInMbps: 5,
    networkOutMbps: 6,
  };
}

describe('Dashboard', () => {
  let fixture: ComponentFixture<Dashboard>;
  let component: Dashboard;
  let http: HttpTestingController;
  let metrics$: Subject<MetricDTO>;
  let devices$: Subject<DeviceDTO>;
  let deletedDevices$: Subject<number>;
  let connect: ReturnType<typeof vi.fn>;

  beforeEach(async () => {
    metrics$ = new Subject<MetricDTO>();
    devices$ = new Subject<DeviceDTO>();
    deletedDevices$ = new Subject<number>();
    connect = vi.fn();

    await TestBed.configureTestingModule({
      imports: [Dashboard],
      providers: [
        provideHttpClient(),
        provideHttpClientTesting(),
        { provide: WebsocketService, useValue: { connect: connect, metrics$: metrics$, devices$: devices$, deletedDevices$: deletedDevices$ } },
      ],
    }).compileComponents();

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

  function loadLatestMetric(metric: MetricDTO): void {
    http.expectOne(`${DEVICES_URL}/${metric.deviceId}/metrics/latest`).flush(metric);
  }

  it('connects the websocket when it starts', () => {
    loadDevices([]);

    expect(connect).toHaveBeenCalledTimes(1);
  });

  it('selects the first computer and loads its latest metric', () => {
    loadDevices([createDevice(1, 'Laptop'), createDevice(2, 'Server')]);
    loadLatestMetric(createMetric(1, 42));

    expect(component.selectedCategory()).toBe('computers');
    expect(component.visibleDevices().map((device) => device.id)).toEqual([1]);
    expect(component.selectedDeviceId()).toBe(1);
    expect(component.cpuUsage()).toBe(42);
    expect(component.ramUsage()).toBe(40);
    expect(component.networkOutUsage()).toBe(6);
  });

  it('switches category and loads the metric of the first device there', () => {
    loadDevices([createDevice(1, 'Laptop'), createDevice(2, 'Server')]);
    loadLatestMetric(createMetric(1, 42));

    component.selectCategory('servers');
    loadLatestMetric(createMetric(2, 77));

    expect(component.selectedDeviceId()).toBe(2);
    expect(component.cpuUsage()).toBe(77);
  });

  it('clears the selection and the metrics for a category without devices', () => {
    loadDevices([createDevice(1, 'Laptop')]);
    loadLatestMetric(createMetric(1, 42));

    component.selectCategory('routers');

    expect(component.selectedDeviceId()).toBeNull();
    expect(component.cpuUsage()).toBeNull();
    expect(component.selectedDevice()).toBeNull();
  });

  it('applies websocket metrics only for the selected device', () => {
    loadDevices([createDevice(1, 'Laptop')]);
    loadLatestMetric(createMetric(1, 10));

    metrics$.next(createMetric(2, 99));
    expect(component.cpuUsage()).toBe(10);

    metrics$.next(createMetric(1, 55));
    expect(component.cpuUsage()).toBe(55);
  });

  it('adds a device announced over the websocket and selects it', () => {
    loadDevices([]);

    devices$.next(createDevice(7, 'Laptop'));
    loadLatestMetric(createMetric(7, 33));

    expect(component.devices().length).toBe(1);
    expect(component.selectedDeviceId()).toBe(7);
  });

  it('replaces a known device instead of adding it twice', () => {
    loadDevices([createDevice(1, 'Laptop')]);
    loadLatestMetric(createMetric(1, 10));

    devices$.next({ ...createDevice(1, 'Laptop'), status: 'CRITICAL' });

    expect(component.devices().length).toBe(1);
    expect(component.devices()[0].status).toBe('CRITICAL');
  });

  it('removes a deleted device and selects the next one', () => {
    loadDevices([createDevice(1, 'Laptop'), createDevice(2, 'Laptop')]);
    loadLatestMetric(createMetric(1, 10));

    deletedDevices$.next(1);
    loadLatestMetric(createMetric(2, 20));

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
  });

  it('maps device types to categories', () => {
    loadDevices([]);

    expect(component.getCategory(createDevice(1, 'Server'))).toBe('servers');
    expect(component.getCategory(createDevice(1, 'Database'))).toBe('servers');
    expect(component.getCategory(createDevice(1, 'Storage'))).toBe('servers');
    expect(component.getCategory(createDevice(1, 'Router'))).toBe('routers');
    expect(component.getCategory(createDevice(1, 'Laptop'))).toBe('computers');
  });

  it('maps statuses to css classes', () => {
    loadDevices([]);

    expect(component.getStatusClass('ONLINE')).toBe('online');
    expect(component.getStatusClass('WARNING')).toBe('warning');
    expect(component.getStatusClass('CRITICAL')).toBe('critical');
    expect(component.getStatusClass('OFFLINE')).toBe('offline');
  });

  it('labels the source of a device', () => {
    loadDevices([]);

    expect(component.getSourceLabel(createDevice(1, 'Server', true))).toBe('Simulated');
    expect(component.getSourceClass(createDevice(1, 'Server', true))).toBe('simulated');
    expect(component.getSourceLabel(createDevice(1, 'Server', false))).toBe('Live agent');
    expect(component.getSourceClass(createDevice(1, 'Server', false))).toBe('agent');
  });

  it('formats network values', () => {
    loadDevices([]);

    expect(component.formatNetwork(null)).toBe('–');
    expect(component.formatNetwork(12)).toBe('12 Mbps');
  });
});
