import { TestBed } from '@angular/core/testing';

import { DeviceDetail } from './device-detail';

describe('DeviceDetail', () => {
  beforeEach(async () => {
    await TestBed.configureTestingModule({
      imports: [DeviceDetail],
    }).compileComponents();
  });

  it('should create', async () => {
    const fixture = TestBed.createComponent(DeviceDetail);
    await fixture.whenStable();
    expect(fixture.componentInstance).toBeTruthy();
  });
});
