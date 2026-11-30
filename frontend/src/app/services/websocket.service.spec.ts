import { TestBed } from '@angular/core/testing';
import { provideHttpClient } from '@angular/common/http';
import { Client } from '@stomp/stompjs';

import { WebsocketService } from './websocket.service';

function clientOf(service: WebsocketService): Client {
  return (service as unknown as { client: Client }).client;
}

describe('WebsocketService', () => {
  let service: WebsocketService;

  beforeEach(() => {
    localStorage.clear();
    TestBed.configureTestingModule({
      providers: [provideHttpClient()],
    });
    service = TestBed.inject(WebsocketService);
  });

  afterEach(() => {
    localStorage.clear();
  });

  it('should be created', () => {
    expect(service).toBeTruthy();
  });

  it('does not connect without a token', () => {
    const activate = vi.spyOn(clientOf(service), 'activate').mockImplementation(() => undefined);

    service.connect();

    expect(activate).not.toHaveBeenCalled();
  });

  it('connects when a token is stored', () => {
    localStorage.setItem('token', 'jwt-token');
    const activate = vi.spyOn(clientOf(service), 'activate').mockImplementation(() => undefined);

    service.connect();

    expect(activate).toHaveBeenCalledTimes(1);
  });

  it('closes the connection on disconnect', () => {
    const deactivate = vi.spyOn(clientOf(service), 'deactivate').mockResolvedValue(undefined);

    service.disconnect();

    expect(deactivate).toHaveBeenCalledTimes(1);
  });
});
