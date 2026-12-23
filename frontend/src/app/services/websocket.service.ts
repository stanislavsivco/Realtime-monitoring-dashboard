import { Injectable } from '@angular/core';
import { Client } from '@stomp/stompjs';
import { Subject } from 'rxjs';
import { MetricDTO } from './metric.service';
import { DeviceDTO } from './device.service';
import { AlertDTO } from './alert.service';
import { environment } from '../../environments/environment';

@Injectable({
  providedIn: 'root'
})
export class WebsocketService {
  private client: Client;
  private metricsSubject = new Subject<MetricDTO>();
  metrics$ = this.metricsSubject.asObservable();
  private devicesSubject = new Subject<DeviceDTO>();
  devices$ = this.devicesSubject.asObservable();
  private deletedDevicesSubject = new Subject<number>();
  deletedDevices$ = this.deletedDevicesSubject.asObservable();
  private alertsSubject = new Subject<AlertDTO>();
  alerts$ = this.alertsSubject.asObservable();

  constructor() {
    this.client = new Client({
      brokerURL: environment.wsUrl,
      onConnect: () => {
        this.client.subscribe('/topic/metrics', (message) => {
          this.metricsSubject.next(JSON.parse(message.body));
        });
        this.client.subscribe('/topic/devices', (message) => {
          this.devicesSubject.next(JSON.parse(message.body));
        });
        this.client.subscribe('/topic/devices/delete', (message) => {
          this.deletedDevicesSubject.next(JSON.parse(message.body));
        });
        this.client.subscribe('/topic/alerts', (message) => {
          this.alertsSubject.next(JSON.parse(message.body));
        });
      }
    });
  }

  connect(): void {
    this.client.activate();
  }

  // Ukonci websocket spojenie pri odhlaseni, aby spojenie neostalo otvorene
  disconnect(): void {
    this.client.deactivate();
  }
}