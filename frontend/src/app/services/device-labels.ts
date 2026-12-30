import { DeviceDTO } from './device.service';

export function statusClass(status: string): string {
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

export function statusLabel(status: string): string {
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

export function sourceLabel(device: DeviceDTO): string {
    if (device.simulated) {
        return 'Simulated';
    }
    return 'Agent';
}

export function sourceClass(device: DeviceDTO): string {
    if (device.simulated) {
        return 'simulated';
    }
    return 'agent';
}