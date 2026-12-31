import { Injectable } from '@angular/core';
import { HttpClient } from '@angular/common/http';
import { Observable } from 'rxjs';
import { environment } from '../../environments/environment';

export interface DeviceDTO {
    id: number;
    name: string;
    type: string;
    location: string;
    status: string;
    simulated: boolean;
}

export interface DiskDTO {
    mountpoint: string;
    totalBytes: number;
}

export interface DeviceDetailsDTO {
    deviceId: number;
    osName: string;
    osRelease: string | null;
    osVersion: string | null;
    architecture: string | null;
    cpuLogicalCores: number;
    cpuPhysicalCores: number | null;
    ramTotalBytes: number;
    disks: DiskDTO[];
    bootTime: string;
    ipAddress: string | null;
    agentVersion: string | null;
    pythonVersion: string | null;
    updatedAt: string;
}

export interface DeviceInput {
    name: string;
    type: string;
    location: string;
}

@Injectable({
    providedIn: 'root'
})
export class DeviceService {
    private readonly baseUrl = `${environment.apiUrl}/api/devices`;

    constructor(private http: HttpClient) { }

    getDevices(): Observable<DeviceDTO[]> {
        return this.http.get<DeviceDTO[]>(this.baseUrl);
    }

    getDevice(id: number): Observable<DeviceDTO> {
        return this.http.get<DeviceDTO>(`${this.baseUrl}/${id}`);
    }

    getDeviceDetails(id: number): Observable<DeviceDetailsDTO> {
        return this.http.get<DeviceDetailsDTO>(`${this.baseUrl}/${id}/details`);
    }

    deleteDevice(id: number): Observable<void> {
        return this.http.delete<void>(`${this.baseUrl}/${id}`);
    }

    createDevice(input: DeviceInput): Observable<DeviceDTO> {
        return this.http.post<DeviceDTO>(this.baseUrl, input);
    }

    updateDevice(id: number, input: DeviceInput): Observable<DeviceDTO> {
        return this.http.put<DeviceDTO>(`${this.baseUrl}/${id}`, input);
    }
}