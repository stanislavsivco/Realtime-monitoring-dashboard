import { Injectable } from '@angular/core';
import { HttpClient, HttpParams } from '@angular/common/http';
import { Observable } from 'rxjs';
import { environment } from '../../environments/environment';

export interface MetricDTO {
    id: number;
    deviceId: number;
    timestamp: string;
    disk: number;
    ram: number;
    latencyMs: number;
    cpu: number;
    networkInMbps: number | null;
    networkOutMbps: number | null;
}

export interface MetricPage {
    content: MetricDTO[];
}

@Injectable({
    providedIn: 'root'
})
export class MetricService {
    private readonly baseUrl = `${environment.apiUrl}/api/devices`;

    constructor(private http: HttpClient) { }

    getLatestMetric(deviceId: number): Observable<MetricDTO> {
        return this.http.get<MetricDTO>(`${this.baseUrl}/${deviceId}/metrics/latest`);
    }

    getMetricHistory(deviceId: number, startDate: string): Observable<MetricPage> {
        const params = new HttpParams().set('startDate', startDate).set('size', '1000');
        return this.http.get<MetricPage>(`${this.baseUrl}/${deviceId}/metrics`, { params: params });
    }
}
