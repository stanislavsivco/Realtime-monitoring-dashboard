import { Injectable } from '@angular/core';
import { HttpClient } from '@angular/common/http';
import { Observable } from 'rxjs';
import { environment } from '../../environments/environment';

export interface ThresholdDTO {
    id: number | null;
    deviceId: number;
    cpuWarning: number;
    cpuCritical: number;
    ramWarning: number;
    ramCritical: number;
    diskWarning: number;
    diskCritical: number;
    latencyWarningMs: number;
    latencyCriticalMs: number;
}

@Injectable({
    providedIn: 'root'
})
export class ThresholdService {
    private readonly baseUrl = `${environment.apiUrl}/api/devices`;

    constructor(private http: HttpClient) { }

    getThresholds(deviceId: number): Observable<ThresholdDTO> {
        return this.http.get<ThresholdDTO>(`${this.baseUrl}/${deviceId}/thresholds`);
    }
}
