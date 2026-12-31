import { Component, OnDestroy, OnInit, signal } from '@angular/core';
import { formatDate } from '@angular/common';
import { HttpErrorResponse } from '@angular/common/http';
import { ActivatedRoute, RouterLink } from '@angular/router';
import { Subscription } from 'rxjs';
import { DeviceDetailsDTO, DeviceDTO, DeviceService, DiskDTO } from '../services/device.service';
import { ThresholdDTO, ThresholdService } from '../services/threshold.service';
import { getErrorMessage } from '../services/error-message';
import { sourceClass, sourceLabel, statusClass, statusLabel } from '../services/device-labels';

const BYTES_IN_GB = 1024 * 1024 * 1024;
const MINUTE = 60 * 1000;
const HOUR = 60 * MINUTE;
const DAY = 24 * HOUR;

@Component({
  selector: 'app-device-detail',
  imports: [RouterLink],
  templateUrl: './device-detail.html',
  styleUrl: './device-detail.scss',
})
export class DeviceDetail implements OnInit, OnDestroy {
  device = signal<DeviceDTO | null>(null);
  details = signal<DeviceDetailsDTO | null>(null);
  thresholds = signal<ThresholdDTO | null>(null);
  isLoading = signal<boolean>(true);
  notFound = signal<boolean>(false);
  detailsMissing = signal<boolean>(false);
  errorMessage = signal<string>('');
  private pendingRequests = 0;
  private requests: Subscription[] = [];
  private routeSubscription?: Subscription;

  constructor(private route: ActivatedRoute, private deviceService: DeviceService, private thresholdService: ThresholdService) { }

  ngOnInit(): void {
    this.routeSubscription = this.route.paramMap.subscribe((params) => {
      this.loadPage(params.get('id'));
    });
  }

  ngOnDestroy(): void {
    this.routeSubscription?.unsubscribe();
    this.cancelRequests();
  }

  parseId(idText: string | null): number | null {
    if (idText === null || !/^[1-9][0-9]*$/.test(idText)) {
      return null;
    }
    const id = Number(idText);
    if (!Number.isSafeInteger(id)) {
      return null;
    }
    return id;
  }

  getStatusClass(status: string): string {
    return statusClass(status);
  }

  getStatusLabel(status: string): string {
    return statusLabel(status);
  }

  getSourceClass(device: DeviceDTO): string {
    return sourceClass(device);
  }

  getSourceLabel(device: DeviceDTO): string {
    return sourceLabel(device);
  }

  getMissingDetailsText(): string {
    const device = this.device();
    if (device !== null && device.simulated) {
      return 'Simulated devices do not report hardware details.';
    }
    return 'This device has not reported its details yet.';
  }

  formatText(value: string | null | undefined): string {
    if (value === null || value === undefined || value.trim() === '') {
      return '–';
    }
    return value;
  }

  getOperatingSystem(): string {
    const details = this.details();
    if (details === null) {
      return '–';
    }
    if (details.osRelease === null || details.osRelease.trim() === '') {
      return details.osName;
    }
    return details.osName + ' ' + details.osRelease;
  }

  getCpuCores(): string {
    const details = this.details();
    if (details === null) {
      return '–';
    }
    if (details.cpuPhysicalCores === null) {
      return details.cpuLogicalCores + ' logical';
    }
    return details.cpuPhysicalCores + ' physical / ' + details.cpuLogicalCores + ' logical';
  }

  getDisks(): DiskDTO[] {
    const details = this.details();
    if (details === null) {
      return [];
    }
    return details.disks;
  }

  getUptime(): string {
    const device = this.device();
    const details = this.details();
    if (device === null || details === null || device.status === 'OFFLINE') {
      return '–';
    }
    return this.formatUptime(details.bootTime, Date.now());
  }

  formatBytes(bytes: number | null | undefined): string {
    if (bytes === null || bytes === undefined) {
      return '–';
    }
    const gigabytes = bytes / BYTES_IN_GB;
    if (gigabytes >= 1024) {
      return (gigabytes / 1024).toFixed(1) + ' TB';
    }
    return gigabytes.toFixed(1) + ' GB';
  }

  formatDateTime(value: string | null | undefined): string {
    if (value === null || value === undefined) {
      return '–';
    }
    return formatDate(value, 'dd.MM.yyyy HH:mm', 'en-US');
  }

  formatUptime(bootTime: string | null | undefined, now: number): string {
    if (bootTime === null || bootTime === undefined) {
      return '–';
    }
    const uptime = now - new Date(bootTime).getTime();
    if (isNaN(uptime) || uptime < 0) {
      return '–';
    }
    const days = Math.floor(uptime / DAY);
    const hours = Math.floor((uptime % DAY) / HOUR);
    const minutes = Math.floor((uptime % HOUR) / MINUTE);
    if (days > 0) {
      return days + ' d ' + hours + ' h';
    }
    if (hours > 0) {
      return hours + ' h ' + minutes + ' min';
    }
    return minutes + ' min';
  }

  formatLimit(parameter: string): string {
    const thresholds = this.thresholds();
    if (thresholds === null) {
      return '–';
    }
    if (parameter === 'cpu') {
      return thresholds.cpuWarning + ' % / ' + thresholds.cpuCritical + ' %';
    }
    if (parameter === 'ram') {
      return thresholds.ramWarning + ' % / ' + thresholds.ramCritical + ' %';
    }
    if (parameter === 'disk') {
      return thresholds.diskWarning + ' % / ' + thresholds.diskCritical + ' %';
    }
    if (parameter === 'ping') {
      return thresholds.latencyWarningMs + ' ms / ' + thresholds.latencyCriticalMs + ' ms';
    }
    return '–';
  }

  private loadPage(idText: string | null): void {
    this.cancelRequests();
    this.device.set(null);
    this.details.set(null);
    this.thresholds.set(null);
    this.notFound.set(false);
    this.detailsMissing.set(false);
    this.errorMessage.set('');

    const id = this.parseId(idText);
    if (id === null) {
      this.notFound.set(true);
      this.isLoading.set(false);
      return;
    }

    this.isLoading.set(true);
    this.pendingRequests = 3;
    this.loadDevice(id);
    this.loadDetails(id);
    this.loadThresholds(id);
  }

  private loadDevice(id: number): void {
    const request = this.deviceService.getDevice(id).subscribe({
      next: (device) => {
        this.device.set(device);
        this.finishRequest();
      },
      error: (err: HttpErrorResponse) => {
        if (err.status === 404) {
          this.notFound.set(true);
        } else {
          this.errorMessage.set(getErrorMessage(err));
        }
        this.finishRequest();
      }
    });
    this.requests.push(request);
  }

  private loadDetails(id: number): void {
    const request = this.deviceService.getDeviceDetails(id).subscribe({
      next: (details) => {
        this.details.set(details);
        this.finishRequest();
      },
      error: (err: HttpErrorResponse) => {
        if (err.status === 404) {
          this.detailsMissing.set(true);
        } else {
          this.errorMessage.set(getErrorMessage(err));
        }
        this.finishRequest();
      }
    });
    this.requests.push(request);
  }

  private loadThresholds(id: number): void {
    const request = this.thresholdService.getThresholds(id).subscribe({
      next: (thresholds) => {
        this.thresholds.set(thresholds);
        this.finishRequest();
      },
      error: (err: HttpErrorResponse) => {
        if (err.status !== 404) {
          this.errorMessage.set(getErrorMessage(err));
        }
        this.finishRequest();
      }
    });
    this.requests.push(request);
  }

  private finishRequest(): void {
    this.pendingRequests--;
    if (this.pendingRequests === 0) {
      this.isLoading.set(false);
    }
  }

  private cancelRequests(): void {
    for (const request of this.requests) {
      request.unsubscribe();
    }
    this.requests = [];
  }
}