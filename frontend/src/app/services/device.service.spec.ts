import { TestBed } from '@angular/core/testing';
import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { DeviceDetailsDTO, DeviceDTO, DeviceService } from './device.service';

const DEVICES_URL = 'http://localhost:8080/api/devices';

describe('DeviceService', () => {
    let service: DeviceService;
    let http: HttpTestingController;

    beforeEach(() => {
        TestBed.configureTestingModule({
            providers: [provideHttpClient(), provideHttpClientTesting()],
        });
        service = TestBed.inject(DeviceService);
        http = TestBed.inject(HttpTestingController);
    });

    afterEach(() => {
        http.verify();
    });

    it('loads one device', () => {
        let result: DeviceDTO | null = null;
        service.getDevice(3).subscribe((device) => {
            result = device;
        });

        const request = http.expectOne(`${DEVICES_URL}/3`);
        expect(request.request.method).toBe('GET');
        const device = { id: 3, name: 'pc', type: 'Windows', location: 'Office', status: 'ONLINE', simulated: false };
        request.flush(device);
        expect(result).toEqual(device);
    });

    it('loads the details of one device', () => {
        let result: DeviceDetailsDTO | null = null;
        service.getDeviceDetails(3).subscribe((details) => {
            result = details;
        });

        const request = http.expectOne(`${DEVICES_URL}/3/details`);
        expect(request.request.method).toBe('GET');
        request.flush({ deviceId: 3, osName: 'Linux' });
        expect(result).toEqual({ deviceId: 3, osName: 'Linux' });
    });
});