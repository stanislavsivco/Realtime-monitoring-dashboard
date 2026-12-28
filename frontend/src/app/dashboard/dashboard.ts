import { Component, OnDestroy, OnInit, computed, effect, signal } from '@angular/core';
import { Subscription, interval } from 'rxjs';
import { Chart, ChartConfiguration, ChartData, ChartDataset } from 'chart.js';
import { BaseChartDirective, provideCharts, withDefaultRegisterables } from 'ng2-charts';
import { MetricService, MetricDTO } from '../services/metric.service';
import { WebsocketService } from '../services/websocket.service';
import { DeviceService, DeviceDTO } from '../services/device.service';
import { ThresholdService, ThresholdDTO } from '../services/threshold.service';
import { getErrorMessage } from '../services/error-message';
import { ThemeService } from '../services/theme.service';

type LineData = ChartData<'line', (number | null)[], string>;
type RadarData = ChartData<'radar', number[], string>;
type LineDataset = ChartDataset<'line', (number | null)[]>;
type RadarDataset = ChartDataset<'radar', number[]>;

const ONE_HOUR = 60 * 60 * 1000;
const SPARKLINE_LENGTH = 30;
const RADAR_PARAMETERS = ['cpu', 'ram', 'disk', 'ping'];
const NUMBER_ANIMATION_MS = 600;
const SHOWN_PARAMETERS = ['cpu', 'ram', 'disk', 'ping', 'networkIn', 'networkOut'];

@Component({
  selector: 'app-dashboard',
  imports: [BaseChartDirective],
  providers: [provideCharts(withDefaultRegisterables())],
  templateUrl: './dashboard.html',
  styleUrl: './dashboard.scss',
})
export class Dashboard implements OnInit, OnDestroy {
  diskUsage = signal<number | null>(null);
  ramUsage = signal<number | null>(null);
  latencyMs = signal<number | null>(null);
  cpuUsage = signal<number | null>(null);
  networkInUsage = signal<number | null>(null);
  networkOutUsage = signal<number | null>(null);
  shownValues = signal<Map<string, number | null>>(new Map());
  selectedFilter = signal<string>('all');
  searchText = signal<string>('');
  selectedDeviceId = signal<number | null>(null);
  devices = signal<DeviceDTO[]>([]);
  devicesError = signal<string>('');
  metricError = signal<string>('');
  isLoading = signal<boolean>(true);
  history = signal<MetricDTO[]>([]);
  thresholds = signal<ThresholdDTO | null>(null);
  cpuHistory = signal<Map<number, number[]>>(new Map());
  private metricsSubscription?: Subscription;
  private devicesSubscription?: Subscription;
  private deletedDevicesSubscription?: Subscription;
  private refreshSubscription?: Subscription;
  private animationFrameId: number | null = null;
  private animationStart = 0;
  private animationFrom = new Map<string, number | null>();
  private animationTo = new Map<string, number | null>();

  private accentColor = this.cssColor('--accent');
  private cpuColor = this.cssColor('--cpu-color');
  private ramColor = this.cssColor('--ram-color');
  private diskColor = this.cssColor('--disk-color');
  private netInColor = this.cssColor('--net-in-color');
  private netOutColor = this.cssColor('--net-out-color');
  private pingColor = this.cssColor('--ping-color');
  private warningColor = this.cssColor('--warning');
  private offlineColor = this.cssColor('--offline');

  private cpuDataset = this.lineDataset('CPU', this.cpuColor);
  private ramDataset = this.lineDataset('RAM', this.ramColor);
  private diskDataset = this.lineDataset('Disk', this.diskColor);
  private pingDataset = this.lineDataset('Ping', this.pingColor);
  private networkInDataset = this.lineDataset('In', this.netInColor);
  private networkOutDataset = this.lineDataset('Out', this.netOutColor);
  private cpuLimitDataset = this.limitDataset();
  private ramLimitDataset = this.limitDataset();
  private diskLimitDataset = this.limitDataset();

  private radarNowDataset: RadarDataset = {
    label: 'Now',
    data: [],
    borderColor: this.accentColor,
    backgroundColor: this.accentColor + '26',
    pointBackgroundColor: this.accentColor,
    borderWidth: 2,
    pointRadius: 3,
    fill: true
  };

  private radarHourAgoDataset: RadarDataset = {
    label: '1h ago',
    data: [],
    borderColor: this.offlineColor,
    borderDash: [2, 3],
    borderWidth: 1.5,
    pointRadius: 0,
    fill: false
  };

  private radarLimitDataset: RadarDataset = {
    label: 'Limit',
    data: [],
    borderColor: this.warningColor,
    borderDash: [10, 4],
    borderWidth: 1.5,
    pointRadius: 0,
    fill: false
  };

  bigChartOptions = computed(() => {
    this.themeService.theme();
    return this.lineOptions(100, '%', 7);
  });

  smallChartOptions = computed(() => {
    this.themeService.theme();
    return this.lineOptions(100, '%', 3);
  });

  networkChartOptions = computed(() => {
    this.themeService.theme();
    return this.lineOptions(10, '', 3);
  });

  pingChartOptions = computed(() => {
    this.themeService.theme();
    return this.lineOptions(10, '', 3);
  });

  radarChartOptions = computed(() => {
    this.themeService.theme();
    return this.radarOptions();
  });

  visibleDevices = computed(() => {
    const result: DeviceDTO[] = [];
    for (const device of this.devices()) {
      if (this.matchesFilter(device, this.selectedFilter()) && this.matchesSearch(device)) {
        result.push(device);
      }
    }
    return result;
  });

  selectedDevice = computed(() => {
    for (const device of this.devices()) {
      if (device.id === this.selectedDeviceId()) {
        return device;
      }
    }
    return null;
  });

  chartLabels = computed(() => {
    const labels: string[] = [];
    for (const metric of this.history()) {
      labels.push(this.formatTime(metric.timestamp));
    }
    return labels;
  });

  cpuChartData = computed<LineData>(() => {
    return this.makeLineData('cpu', this.cpuDataset, this.cpuLimitDataset);
  });

  ramChartData = computed<LineData>(() => {
    return this.makeLineData('ram', this.ramDataset, this.ramLimitDataset);
  });

  diskChartData = computed<LineData>(() => {
    return this.makeLineData('disk', this.diskDataset, this.diskLimitDataset);
  });

  pingChartData = computed<LineData>(() => {
    return this.makeLineData('ping', this.pingDataset, null);
  });

  networkChartData = computed<LineData>(() => {
    this.networkInDataset.data = this.getHistoryValues('networkIn');
    this.networkOutDataset.data = this.getHistoryValues('networkOut');
    return { labels: this.chartLabels(), datasets: [this.networkInDataset, this.networkOutDataset] };
  });

  radarChartData = computed<RadarData>(() => {
    const now: number[] = [];
    const hourAgo: number[] = [];
    const limit: number[] = [];
    for (const parameter of RADAR_PARAMETERS) {
      now.push(this.getLimitPercent(parameter, this.getCurrentValue(parameter)));
      hourAgo.push(this.getLimitPercent(parameter, this.getOldestValue(parameter)));
      limit.push(100);
    }
    this.radarNowDataset.data = now;
    this.radarHourAgoDataset.data = hourAgo;
    this.radarLimitDataset.data = limit;
    return {
      labels: ['CPU', 'RAM', 'Disk', 'Ping'],
      datasets: [this.radarNowDataset, this.radarHourAgoDataset, this.radarLimitDataset]
    };
  });

  constructor(private metricService: MetricService, private websocketService: WebsocketService, private deviceService: DeviceService,
    private thresholdService: ThresholdService, private themeService: ThemeService) {
    this.setChartDefaults();
    this.networkOutDataset.borderDash = [6, 4];
    effect(() => {
      this.themeService.theme();
      this.updateChartColors();
    });
  }

  ngOnInit(): void {

    this.deviceService.getDevices().subscribe({
      next: (deviceList) => {
        this.devices.set(deviceList);
        this.devicesError.set('');
        this.selectFirstVisible();
        if (this.selectedDeviceId() === null) {
          this.isLoading.set(false);
        }
      },
      error: (err) => {
        this.devicesError.set(getErrorMessage(err));
        this.isLoading.set(false);
      }
    });

    this.metricsSubscription = this.websocketService.metrics$.subscribe((metric) => {
      this.addSparklineValue(metric);
      if (metric.deviceId === this.selectedDeviceId()) {
        this.applyMetric(metric);
        this.addToHistory(metric);
      }
    });

    this.devicesSubscription = this.websocketService.devices$.subscribe((device) => {
      this.updateDevice(device);
    });

    this.deletedDevicesSubscription = this.websocketService.deletedDevices$.subscribe((deviceId) => {
      this.removeDevice(deviceId);
    });

    this.refreshSubscription = interval(10000).subscribe(() => {
      this.reloadDevices();
    });
  }

  getCategory(device: DeviceDTO): string {
    if (device.type === 'Server' || device.type === 'Database' || device.type === 'Storage') {
      return 'servers';
    }
    if (device.type === 'Router') {
      return 'routers';
    }
    return 'computers';
  }

  getStatusClass(status: string): string {
    if (status === 'ONLINE') {
      return 'ok';
    }
    if (status === 'WARNING') {
      return 'warning';
    }
    if (status === 'CRITICAL') {
      return 'critical';
    }
    return 'offline';
  }

  getStatusLabel(status: string): string {
    if (status === 'ONLINE') {
      return 'Healthy';
    }
    if (status === 'WARNING') {
      return 'Warning';
    }
    if (status === 'CRITICAL') {
      return 'Critical';
    }
    return 'Offline';
  }

  getDeviceIcon(device: DeviceDTO): string {
    const category = this.getCategory(device);
    if (category === 'servers') {
      return 'bi-hdd-rack-fill';
    }
    if (category === 'routers') {
      return 'bi-router-fill';
    }
    return 'bi-pc-display';
  }

  getSourceLabel(device: DeviceDTO): string {
    if (device.simulated) {
      return 'Simulated';
    }
    return 'Agent';
  }

  getSourceClass(device: DeviceDTO): string {
    if (device.simulated) {
      return 'simulated';
    }
    return 'agent';
  }

  countDevices(filter: string): number {
    let count = 0;
    for (const device of this.devices()) {
      if (this.matchesFilter(device, filter)) {
        count++;
      }
    }
    return count;
  }

  selectFilter(filter: string): void {
    this.selectedFilter.set(filter);
    const selectedId = this.selectedDeviceId();
    for (const device of this.visibleDevices()) {
      if (device.id === selectedId) {
        return;
      }
    }
    this.selectFirstVisible();
  }

  selectDevice(deviceId: number): void {
    if (this.selectedDeviceId() === deviceId && this.metricError() === '') {
      return;
    }
    this.selectedDeviceId.set(deviceId);
    this.resetMetrics();
    this.loadLatestMetric(deviceId);
    this.loadHistory(deviceId);
    this.loadThresholds(deviceId);
  }

  formatValue(parameter: string): string {
    return this.formatAmount(parameter, this.getCurrentValue(parameter));
  }

  formatShownValue(parameter: string): string {
    return this.formatAmount(parameter, this.getMapValue(this.shownValues(), parameter));
  }

  getChange(parameter: string): number | null {
    const values = this.getHistoryValues(parameter);
    let first: number | null = null;
    let last: number | null = null;
    for (const value of values) {
      if (value !== null) {
        if (first === null) {
          first = value;
        }
        last = value;
      }
    }
    if (values.length < 2 || first === null || last === null) {
      return null;
    }
    return Math.round((last - first) * 10) / 10;
  }

  formatChange(parameter: string, unit: string): string {
    const change = this.getChange(parameter);
    if (change === null) {
      return '';
    }
    let text = String(change);
    if (change > 0) {
      text = '+' + text;
    }
    return text + ' ' + unit;
  }

  getChangeClass(parameter: string): string {
    const change = this.getChange(parameter);
    if (change !== null && change > 0) {
      return 'bad';
    }
    return 'good';
  }

  getChangeIcon(parameter: string): string {
    const change = this.getChange(parameter);
    if (change !== null && change > 0) {
      return 'bi-arrow-up';
    }
    if (change !== null && change < 0) {
      return 'bi-arrow-down';
    }
    return 'bi-dash';
  }

  getBarWidth(parameter: string): number {
    const percent = this.getLimitPercent(parameter, this.getCurrentValue(parameter));
    if (percent > 100) {
      return 100;
    }
    return percent;
  }

  getSparklinePoints(deviceId: number): string {
    const values = this.cpuHistory().get(deviceId);
    if (values === undefined) {
      return '';
    }
    let points = '';
    for (let i = 0; i < values.length; i++) {
      const x = 72 - (values.length - 1 - i) * 72 / (SPARKLINE_LENGTH - 1);
      const y = 28 - values[i] * 26 / 100;
      points = points + x + ',' + y + ' ';
    }
    return points;
  }

  getDeviceCpuText(deviceId: number): string {
    const values = this.cpuHistory().get(deviceId);
    if (values === undefined || values.length === 0) {
      return '–';
    }
    return Math.round(values[values.length - 1]) + '%';
  }

  private matchesFilter(device: DeviceDTO, filter: string): boolean {
    if (filter === 'all') {
      return true;
    }
    if (this.getStatusClass(device.status) === filter) {
      return true;
    }
    if (this.getCategory(device) === filter) {
      return true;
    }
    return false;
  }

  private matchesSearch(device: DeviceDTO): boolean {
    const text = this.searchText().trim().toLowerCase();
    if (text === '') {
      return true;
    }
    return device.name.toLowerCase().includes(text);
  }

  private selectFirstVisible(): void {
    const list = this.visibleDevices();
    if (list.length > 0) {
      this.selectDevice(list[0].id);
    } else {
      this.selectedDeviceId.set(null);
      this.resetMetrics();
    }
  }

  private loadLatestMetric(deviceId: number): void {
    this.metricService.getLatestMetric(deviceId).subscribe({
      next: (metric) => {
        if (this.selectedDeviceId() === deviceId) {
          this.applyMetric(metric);
        }
      },
      error: (err) => {
        if (this.selectedDeviceId() === deviceId) {
          if (err.status === 404) {
            this.metricError.set('No metrics from this device yet.');
          } else {
            this.metricError.set(getErrorMessage(err));
          }
        }
      }
    });
  }

  private loadHistory(deviceId: number): void {
    const startDate = new Date(Date.now() - ONE_HOUR).toISOString().substring(0, 19);
    this.metricService.getMetricHistory(deviceId, startDate).subscribe({
      next: (page) => {
        if (this.selectedDeviceId() !== deviceId) {
          return;
        }
        const list: MetricDTO[] = [];
        for (let i = page.content.length - 1; i >= 0; i--) {
          list.push(page.content[i]);
        }
        this.history.set(list);
        this.isLoading.set(false);
      },
      error: (err) => {
        if (this.selectedDeviceId() === deviceId) {
          this.metricError.set(getErrorMessage(err));
          this.isLoading.set(false);
        }
      }
    });
  }

  private loadThresholds(deviceId: number): void {
    this.thresholdService.getThresholds(deviceId).subscribe({
      next: (thresholds) => {
        if (this.selectedDeviceId() === deviceId) {
          this.thresholds.set(thresholds);
        }
      },
      error: (err) => {
        if (this.selectedDeviceId() === deviceId) {
          this.metricError.set(getErrorMessage(err));
        }
      }
    });
  }

  private resetMetrics(): void {
    this.diskUsage.set(null);
    this.ramUsage.set(null);
    this.latencyMs.set(null);
    this.cpuUsage.set(null);
    this.networkInUsage.set(null);
    this.networkOutUsage.set(null);
    this.metricError.set('');
    this.history.set([]);
    this.thresholds.set(null);
    this.showValues(false);
  }

  private applyMetric(metric: MetricDTO): void {
    this.diskUsage.set(metric.disk);
    this.ramUsage.set(metric.ram);
    this.latencyMs.set(metric.latencyMs);
    this.cpuUsage.set(metric.cpu);
    this.networkInUsage.set(metric.networkInMbps);
    this.networkOutUsage.set(metric.networkOutMbps);
    this.metricError.set('');
    this.showValues(true);
  }


  private showValues(animate: boolean): void {
    this.stopNumberAnimation();
    const target = new Map<string, number | null>();
    for (const parameter of SHOWN_PARAMETERS) {
      target.set(parameter, this.getCurrentValue(parameter));
    }
    if (!animate || this.prefersReducedMotion()) {
      this.shownValues.set(target);
      return;
    }
    this.animationFrom = this.shownValues();
    this.animationTo = target;
    this.animationStart = performance.now();
    this.animateNumbers();
  }

  private animateNumbers(): void {
    let progress = (performance.now() - this.animationStart) / NUMBER_ANIMATION_MS;
    if (progress > 1) {
      progress = 1;
    }
    const eased = 1 - (1 - progress) * (1 - progress);
    const shown = new Map<string, number | null>();
    for (const parameter of SHOWN_PARAMETERS) {
      const from = this.getMapValue(this.animationFrom, parameter);
      const to = this.getMapValue(this.animationTo, parameter);
      if (from === null || to === null) {
        shown.set(parameter, to);
      } else {
        shown.set(parameter, from + (to - from) * eased);
      }
    }
    this.shownValues.set(shown);
    if (progress < 1) {
      this.animationFrameId = requestAnimationFrame(() => {
        this.animateNumbers();
      });
    } else {
      this.animationFrameId = null;
    }
  }

  private stopNumberAnimation(): void {
    if (this.animationFrameId !== null) {
      cancelAnimationFrame(this.animationFrameId);
      this.animationFrameId = null;
    }
  }

  private prefersReducedMotion(): boolean {
    if (typeof window.matchMedia !== 'function') {
      return false;
    }
    return window.matchMedia('(prefers-reduced-motion: reduce)').matches;
  }

  private getMapValue(map: Map<string, number | null>, parameter: string): number | null {
    const value = map.get(parameter);
    if (value === undefined) {
      return null;
    }
    return value;
  }

  private addToHistory(metric: MetricDTO): void {
    const oldest = Date.now() - ONE_HOUR;
    const list: MetricDTO[] = [];
    for (const item of this.history()) {
      if (new Date(item.timestamp).getTime() >= oldest) {
        list.push(item);
      }
    }
    list.push(metric);
    this.history.set(list);
  }

  private addSparklineValue(metric: MetricDTO): void {
    const updated = new Map(this.cpuHistory());
    const values: number[] = [];
    const previous = updated.get(metric.deviceId);
    if (previous !== undefined) {
      for (const value of previous) {
        values.push(value);
      }
    }
    values.push(metric.cpu);
    if (values.length > SPARKLINE_LENGTH) {
      values.shift();
    }
    updated.set(metric.deviceId, values);
    this.cpuHistory.set(updated);
  }

  private updateDevice(device: DeviceDTO): void {
    const list: DeviceDTO[] = [];
    let found = false;
    for (const existing of this.devices()) {
      if (existing.id === device.id) {
        list.push(device);
        found = true;
      } else {
        list.push(existing);
      }
    }
    if (!found) {
      list.push(device);
    }
    this.devices.set(list);
    this.checkSelection();
  }

  private removeDevice(deviceId: number): void {
    const list: DeviceDTO[] = [];
    for (const existing of this.devices()) {
      if (existing.id !== deviceId) {
        list.push(existing);
      }
    }
    this.devices.set(list);
    if (this.selectedDeviceId() === deviceId) {
      this.selectFirstVisible();
    }
  }

  private reloadDevices(): void {
    this.deviceService.getDevices().subscribe({
      next: (deviceList) => {
        this.devices.set(deviceList);
        this.devicesError.set('');
        this.checkSelection();
      },
      error: (err) => {
        this.devicesError.set(getErrorMessage(err));
      }
    });
  }

  private checkSelection(): void {
    const selectedId = this.selectedDeviceId();
    if (selectedId === null) {
      this.selectFirstVisible();
      return;
    }
    for (const device of this.devices()) {
      if (device.id === selectedId) {
        return;
      }
    }
    this.selectFirstVisible();
  }

  private getMetricValue(metric: MetricDTO, parameter: string): number | null {
    if (parameter === 'cpu') {
      return metric.cpu;
    }
    if (parameter === 'ram') {
      return metric.ram;
    }
    if (parameter === 'disk') {
      return metric.disk;
    }
    if (parameter === 'ping') {
      return metric.latencyMs;
    }
    if (parameter === 'networkIn') {
      return metric.networkInMbps;
    }
    if (parameter === 'networkOut') {
      return metric.networkOutMbps;
    }
    return null;
  }

  private getCurrentValue(parameter: string): number | null {
    if (parameter === 'cpu') {
      return this.cpuUsage();
    }
    if (parameter === 'ram') {
      return this.ramUsage();
    }
    if (parameter === 'disk') {
      return this.diskUsage();
    }
    if (parameter === 'ping') {
      return this.latencyMs();
    }
    if (parameter === 'networkIn') {
      return this.networkInUsage();
    }
    if (parameter === 'networkOut') {
      return this.networkOutUsage();
    }
    return null;
  }

  private getHistoryValues(parameter: string): (number | null)[] {
    const values: (number | null)[] = [];
    for (const metric of this.history()) {
      values.push(this.getMetricValue(metric, parameter));
    }
    return values;
  }

  private getOldestValue(parameter: string): number | null {
    const list = this.history();
    if (list.length === 0) {
      return null;
    }
    return this.getMetricValue(list[0], parameter);
  }

  private getLimit(parameter: string): number | null {
    const thresholds = this.thresholds();
    if (thresholds === null) {
      return null;
    }
    if (parameter === 'cpu') {
      return thresholds.cpuWarning;
    }
    if (parameter === 'ram') {
      return thresholds.ramWarning;
    }
    if (parameter === 'disk') {
      return thresholds.diskWarning;
    }
    if (parameter === 'ping') {
      return thresholds.latencyWarningMs;
    }
    return null;
  }

  private getLimitPercent(parameter: string, value: number | null): number {
    const limit = this.getLimit(parameter);
    if (value === null || limit === null || limit === 0) {
      return 0;
    }
    let percent = value / limit * 100;
    if (percent > 110) {
      percent = 110;
    }
    return Math.round(percent);
  }

  private getRadarLabel(index: number): string {
    const parameter = RADAR_PARAMETERS[index];
    let text = this.formatValue(parameter);
    const limit = this.getLimit(parameter);
    if (limit !== null) {
      text = text + ' / ' + this.formatAmount(parameter, limit);
    }
    return text;
  }

  private formatAmount(parameter: string, value: number | null): string {
    if (value === null) {
      return '–';
    }
    if (parameter === 'ping') {
      return Math.round(value) + ' ms';
    }
    if (parameter === 'networkIn' || parameter === 'networkOut') {
      return Math.round(value * 10) / 10 + ' Mbps';
    }
    return Math.round(value) + ' %';
  }

  private formatTime(timestamp: string): string {
    return new Date(timestamp).toLocaleTimeString('en-GB', { hour: '2-digit', minute: '2-digit' });
  }

  private makeLineData(parameter: string, dataset: LineDataset, limitDataset: LineDataset | null): LineData {
    const values = this.getHistoryValues(parameter);
    dataset.data = values;
    const datasets: LineDataset[] = [dataset];
    const limit = this.getLimit(parameter);
    if (limit !== null && limitDataset !== null) {
      const limitValues: number[] = [];
      for (let i = 0; i < values.length; i++) {
        limitValues.push(limit);
      }
      limitDataset.data = limitValues;
      datasets.push(limitDataset);
    }
    return { labels: this.chartLabels(), datasets: datasets };
  }

  private lineDataset(label: string, color: string): LineDataset {
    return {
      label: label,
      data: [],
      borderColor: color,
      backgroundColor: color + '26',
      fill: true,
      borderWidth: 2,
      pointRadius: 0,
      tension: 0.2
    };
  }

  private limitDataset(): LineDataset {
    return {
      label: 'Limit',
      data: [],
      borderColor: this.warningColor,
      borderWidth: 1.5,
      borderDash: [5, 5],
      pointRadius: 0,
      pointHoverRadius: 0,
      fill: false
    };
  }

  private lineOptions(suggestedMax: number, unit: string, timeLabels: number): ChartConfiguration<'line'>['options'] {
    return {
      maintainAspectRatio: false,
      animation: false,
      interaction: {
        mode: 'index',
        intersect: false
      },
      plugins: {
        legend: {
          display: false
        },
        tooltip: {
          backgroundColor: this.cssColor('--surface'),
          titleColor: this.cssColor('--text'),
          bodyColor: this.cssColor('--text'),
          borderColor: this.cssColor('--border'),
          borderWidth: 1,
          filter: (item) => {
            return item.dataset.label !== 'Limit';
          }
        }
      },
      scales: {
        x: {
          grid: {
            display: false
          },
          ticks: {
            color: this.cssColor('--text-muted'),
            maxRotation: 0,
            autoSkip: true,
            maxTicksLimit: timeLabels
          }
        },
        y: {
          min: 0,
          suggestedMax: suggestedMax,
          border: {
            display: false
          },
          grid: {
            color: this.cssColor('--border-light')
          },
          ticks: {
            color: this.cssColor('--text-muted'),
            maxTicksLimit: 6,
            callback: (value) => {
              return value + unit;
            }
          }
        }
      }
    };
  }

  private radarOptions(): ChartConfiguration<'radar'>['options'] {
    return {
      maintainAspectRatio: false,
      plugins: {
        legend: {
          display: false
        },
        tooltip: {
          backgroundColor: this.cssColor('--surface'),
          titleColor: this.cssColor('--text'),
          bodyColor: this.cssColor('--text'),
          borderColor: this.cssColor('--border'),
          borderWidth: 1
        }
      },
      scales: {
        r: {
          min: 0,
          max: 110,
          ticks: {
            display: false,
            stepSize: 25
          },
          grid: {
            color: this.cssColor('--border')
          },
          angleLines: {
            color: this.cssColor('--border')
          },
          pointLabels: {
            color: this.cssColor('--text'),
            font: {
              size: 12,
              weight: 'bold'
            },
            callback: (label, index) => {
              return [label, this.getRadarLabel(index)];
            }
          }
        }
      }
    };
  }

  private updateChartColors(): void {
    this.accentColor = this.cssColor('--accent');
    this.cpuColor = this.cssColor('--cpu-color');
    this.ramColor = this.cssColor('--ram-color');
    this.diskColor = this.cssColor('--disk-color');
    this.netInColor = this.cssColor('--net-in-color');
    this.netOutColor = this.cssColor('--net-out-color');
    this.pingColor = this.cssColor('--ping-color');
    this.warningColor = this.cssColor('--warning');
    this.offlineColor = this.cssColor('--offline');
    this.setLineColor(this.cpuDataset, this.cpuColor);
    this.setLineColor(this.ramDataset, this.ramColor);
    this.setLineColor(this.diskDataset, this.diskColor);
    this.setLineColor(this.pingDataset, this.pingColor);
    this.setLineColor(this.networkInDataset, this.netInColor);
    this.setLineColor(this.networkOutDataset, this.netOutColor);
    this.cpuLimitDataset.borderColor = this.warningColor;
    this.ramLimitDataset.borderColor = this.warningColor;
    this.diskLimitDataset.borderColor = this.warningColor;
    this.radarNowDataset.borderColor = this.accentColor;
    this.radarNowDataset.backgroundColor = this.accentColor + '26';
    this.radarNowDataset.pointBackgroundColor = this.accentColor;
    this.radarHourAgoDataset.borderColor = this.offlineColor;
    this.radarLimitDataset.borderColor = this.warningColor;
  }

  private setLineColor(dataset: LineDataset, color: string): void {
    dataset.borderColor = color;
    dataset.backgroundColor = color + '26';
  }

  private setChartDefaults(): void {
    Chart.defaults.font.family = getComputedStyle(document.body).fontFamily;
    Chart.defaults.color = this.cssColor('--text-muted');
    if (this.prefersReducedMotion()) {
      Chart.defaults.animation = false;
    }
  }

  private cssColor(name: string): string {
    return getComputedStyle(document.documentElement).getPropertyValue(name).trim();
  }

  ngOnDestroy(): void {
    this.stopNumberAnimation();
    this.metricsSubscription?.unsubscribe();
    this.devicesSubscription?.unsubscribe();
    this.deletedDevicesSubscription?.unsubscribe();
    this.refreshSubscription?.unsubscribe();
  }
}
