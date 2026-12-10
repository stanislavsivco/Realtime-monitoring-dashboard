import { TestBed } from '@angular/core/testing';
import { Client } from '@stomp/stompjs';

import { WebsocketService } from './websocket.service';

function clientOf(service: WebsocketService): Client {
  return (service as unknown as { client: Client }).client;
}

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
});