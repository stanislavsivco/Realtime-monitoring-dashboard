import { Component, OnDestroy, OnInit, signal } from '@angular/core';
import { DatePipe } from '@angular/common';
import { Subscription } from 'rxjs';
import { AlertDTO, AlertService } from '../services/alert.service';
import { WebsocketService } from '../services/websocket.service';
import { AuthService } from '../services/auth.service';
import { getErrorMessage } from '../services/error-message';

const PAGE_SIZE = 10;

@Component({
  selector: 'app-alerts',
  imports: [DatePipe],
  templateUrl: './alerts.html',
  styleUrl: './alerts.scss',
})
export class Alerts implements OnInit, OnDestroy {
  alerts = signal<AlertDTO[]>([]);
  errorMessage = signal<string>('');
  actionError = signal<string>('');
  busyAlertId = signal<number | null>(null);
  private alertsSubscription?: Subscription;

  constructor(private alertService: AlertService, private websocketService: WebsocketService, private authService: AuthService) { }

  ngOnInit(): void {
    this.loadAlerts();
    this.alertsSubscription = this.websocketService.alerts$.subscribe((alert) => {
      this.updateAlert(alert);
    });
  }

  loadAlerts(): void {
    this.alertService.getAlerts(0, PAGE_SIZE, '', '').subscribe({
      next: (page) => {
        this.alerts.set(page.content);
        this.errorMessage.set('');
      },
      error: () => {
        this.errorMessage.set('Could not load alerts');
      }
    });
  }

  getSeverityClass(severity: string): string {
    return severity.toLowerCase();
  }

  isAdmin(): boolean {
    return this.authService.getRole() === 'ADMIN';
  }

  acknowledge(alert: AlertDTO): void {
    this.busyAlertId.set(alert.id);
    this.actionError.set('');
    this.alertService.acknowledgeAlert(alert.id).subscribe({
      next: (updated) => {
        this.updateAlert(updated);
        this.busyAlertId.set(null);
      },
      error: (err) => {
        this.actionError.set(getErrorMessage(err));
        this.busyAlertId.set(null);
      }
    });
  }

  resolve(alert: AlertDTO): void {
    this.busyAlertId.set(alert.id);
    this.actionError.set('');
    this.alertService.resolveAlert(alert.id).subscribe({
      next: (updated) => {
        this.updateAlert(updated);
        this.busyAlertId.set(null);
      },
      error: (err) => {
        this.actionError.set(getErrorMessage(err));
        this.busyAlertId.set(null);
      }
    });
  }

  private updateAlert(alert: AlertDTO): void {
    const list: AlertDTO[] = [];
    let found = false;
    for (const existing of this.alerts()) {
      if (existing.id === alert.id) {
        list.push(alert);
        found = true;
      } else {
        list.push(existing);
      }
    }
    if (!found) {
      if (alert.acknowledged || alert.resolved) {
        return;
      }
      list.unshift(alert);
      if (list.length > PAGE_SIZE) {
        list.pop();
      }
    }
    this.alerts.set(list);
  }

  ngOnDestroy(): void {
    this.alertsSubscription?.unsubscribe();
  }
}