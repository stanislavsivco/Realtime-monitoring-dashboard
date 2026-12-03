import { TestBed } from '@angular/core/testing';

import { Admin } from './admin';

describe('Admin', () => {
  beforeEach(async () => {
    await TestBed.configureTestingModule({
      imports: [Admin],
    }).compileComponents();
  });

  it('should create', async () => {
    const fixture = TestBed.createComponent(Admin);
    await fixture.whenStable();
    expect(fixture.componentInstance).toBeTruthy();
  });
});
