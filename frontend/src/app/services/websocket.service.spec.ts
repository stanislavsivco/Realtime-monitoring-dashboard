import { TestBed } from '@angular/core/testing';
import { Client, IFrame, IMessage } from '@stomp/stompjs';
import { WebsocketService } from './websocket.service';
import { AlertDTO } from './alert.service';

function clientOf(service: WebsocketService): Client {
  return (service as unknown as { client: Client }).client;
}

const ALERT: AlertDTO = {
  id: 5,
  deviceId: 1,
  deviceName: 'device-1',
  severity: 'CRITICAL',
  message: 'CPU is too high',
  timestamp: '2026-12-22T10:00:00',
  acknowledged: false,
  resolved: false,
};

describe('WebsocketService', () => {
  let service: WebsocketService;

  beforeEach(() => {
    TestBed.configureTestingModule({});
    service = TestBed.inject(WebsocketService);
  });

  it('should be created', () => {
    expect(service).toBeTruthy();
  });

  it('connects when connect is called', () => {
    const activate = vi.spyOn(clientOf(service), 'activate').mockImplementation(() => undefined);

    service.connect();

    expect(activate).toHaveBeenCalledTimes(1);
  });

  it('does not send a token in the connect headers', () => {
    expect(clientOf(service).connectHeaders).toEqual({});
  });

  it('closes the connection on disconnect', () => {
    const deactivate = vi.spyOn(clientOf(service), 'deactivate').mockResolvedValue(undefined);

    service.disconnect();

    expect(deactivate).toHaveBeenCalledTimes(1);
  });

  it('passes alerts from /topic/alerts to alerts$', () => {
    const client = clientOf(service);
    const subscribe = vi.spyOn(client, 'subscribe').mockReturnValue({ id: 'sub-0', unsubscribe: () => undefined });
    const received: AlertDTO[] = [];
    service.alerts$.subscribe((alert) => {
      received.push(alert);
    });

    client.onConnect({} as IFrame);
    for (const call of subscribe.mock.calls) {
      if (call[0] === '/topic/alerts') {
        call[1]({ body: JSON.stringify(ALERT) } as IMessage);
      }
    }

    expect(received).toEqual([ALERT]);
  });
});