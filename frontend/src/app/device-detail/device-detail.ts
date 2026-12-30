import { Component, OnDestroy, OnInit, signal } from '@angular/core';
import { HttpErrorResponse } from '@angular/common/http';
import { ActivatedRoute, RouterLink } from '@angular/router';
import { Subscription } from 'rxjs';
import { DeviceDTO, DeviceService } from '../services/device.service';
import { getErrorMessage } from '../services/error-message';
import { sourceClass, sourceLabel, statusClass, statusLabel } from '../services/device-labels';

@Component({
  selector: 'app-device-detail',
  imports: [RouterLink],
  templateUrl: './device-detail.html',
  styleUrl: './device-detail.scss',
})
export class DeviceDetail implements OnInit, OnDestroy {
  device = signal<DeviceDTO | null>(null);
  isLoading = signal<boolean>(true);
  notFound = signal<boolean>(false);
  errorMessage = signal<string>('');
  private requests: Subscription[] = [];
  private routeSubscription?: Subscription;

  constructor(private route: ActivatedRoute, private deviceService: DeviceService) { }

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

  formatText(value: string | null | undefined): string {
    if (value === null || value === undefined || value.trim() === '') {
      return '–';
    }
    return value;
  }

  private loadPage(idText: string | null): void {
    this.cancelRequests();
    this.device.set(null);
    this.notFound.set(false);
    this.errorMessage.set('');

    const id = this.parseId(idText);
    if (id === null) {
      this.notFound.set(true);
      this.isLoading.set(false);
      return;
    }

    this.isLoading.set(true);
    this.loadDevice(id);
  }

  private loadDevice(id: number): void {
    const request = this.deviceService.getDevice(id).subscribe({
      next: (device) => {
        this.device.set(device);
        this.isLoading.set(false);
      },
      error: (err: HttpErrorResponse) => {
        if (err.status === 404) {
          this.notFound.set(true);
        } else {
          this.errorMessage.set(getErrorMessage(err));
        }
        this.isLoading.set(false);
      }
    });
    this.requests.push(request);
  }

  private cancelRequests(): void {
    for (const request of this.requests) {
      request.unsubscribe();
    }
    this.requests = [];
  }
}