import { TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';
import { provideHttpClient } from '@angular/common/http';
import { provideHttpClientTesting } from '@angular/common/http/testing';

import { Layout } from './layout';
import { WebsocketService } from '../services/websocket.service';

describe('Layout', () => {
    it('connects the websocket when it starts', async () => {
        const connect = vi.fn();

        await TestBed.configureTestingModule({
            imports: [Layout],
            providers: [
                provideRouter([]),
                provideHttpClient(),
                provideHttpClientTesting(),
                { provide: WebsocketService, useValue: { connect: connect, disconnect: vi.fn() } },
            ],
        }).compileComponents();

        const fixture = TestBed.createComponent(Layout);
        fixture.detectChanges();

        expect(connect).toHaveBeenCalledTimes(1);
    });
});