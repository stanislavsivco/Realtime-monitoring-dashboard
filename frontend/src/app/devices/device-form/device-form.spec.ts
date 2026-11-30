import { ComponentFixture, TestBed } from '@angular/core/testing';

import { DeviceForm } from './device-form';
import { DeviceInput } from '../../services/device.service';

describe('DeviceForm', () => {
  beforeEach(async () => {
    await TestBed.configureTestingModule({
      imports: [DeviceForm],
    }).compileComponents();
  });

  function createForm(initialValue: DeviceInput | null = null): ComponentFixture<DeviceForm> {
    const fixture = TestBed.createComponent(DeviceForm);
    if (initialValue !== null) {
      fixture.componentRef.setInput('initialValue', initialValue);
    }
    fixture.detectChanges();
    return fixture;
  }

  function errorKinds(errors: readonly { kind: string }[]): string[] {
    return errors.map((error) => error.kind);
  }

  it('shows the add title and an empty model without an initial value', () => {
    const fixture = createForm();
    const element = fixture.nativeElement as HTMLElement;

    expect(element.querySelector('.form-title')?.textContent).toContain('Add device');
    expect(fixture.componentInstance.model()).toEqual({ name: '', type: '', location: '' });
  });

  it('shows the edit title and fills the model from the initial value', () => {
    const fixture = createForm({ name: 'db-1', type: 'Database', location: 'Rack 4' });
    const element = fixture.nativeElement as HTMLElement;

    expect(element.querySelector('.form-title')?.textContent).toContain('Edit device');
    expect(fixture.componentInstance.model()).toEqual({ name: 'db-1', type: 'Database', location: 'Rack 4' });
  });

  it('offers a type that is not in the default list when editing', () => {
    const fixture = createForm({ name: 'sw-1', type: 'Switch', location: 'Rack 1' });

    expect(fixture.componentInstance.deviceTypes).toContain('Switch');
  });

  it('requires name, type and location', () => {
    const fixture = createForm();
    const component = fixture.componentInstance;

    expect(errorKinds(component.deviceForm.name().errors())).toContain('required');
    expect(errorKinds(component.deviceForm.type().errors())).toContain('required');
    expect(errorKinds(component.deviceForm.location().errors())).toContain('required');
  });

  it('accepts a complete device', () => {
    const fixture = createForm();
    const component = fixture.componentInstance;

    component.model.set({ name: 'web-1', type: 'Server', location: 'DC1' });

    expect(component.deviceForm.name().errors().length).toBe(0);
    expect(component.deviceForm.type().errors().length).toBe(0);
    expect(component.deviceForm.location().errors().length).toBe(0);
  });

  it('rejects names and locations longer than 255 characters', () => {
    const fixture = createForm();
    const component = fixture.componentInstance;

    component.model.set({ name: 'x'.repeat(256), type: 'Server', location: 'y'.repeat(256) });

    expect(errorKinds(component.deviceForm.name().errors())).toContain('maxLength');
    expect(errorKinds(component.deviceForm.location().errors())).toContain('maxLength');
  });

  it('shows the error message passed from the parent', () => {
    const fixture = TestBed.createComponent(DeviceForm);
    fixture.componentRef.setInput('errorMessage', 'Device name already exists');
    fixture.detectChanges();
    const element = fixture.nativeElement as HTMLElement;

    expect(element.querySelector('.form-error')?.textContent).toContain('Device name already exists');
  });

  it('emits cancelled when cancel is clicked', () => {
    const fixture = createForm();
    let cancelled = 0;
    fixture.componentInstance.cancelled.subscribe(() => cancelled++);

    (fixture.nativeElement as HTMLElement).querySelector<HTMLButtonElement>('.btn-cancel')?.click();

    expect(cancelled).toBe(1);
  });

  it('disables both buttons while saving', () => {
    const fixture = TestBed.createComponent(DeviceForm);
    fixture.componentRef.setInput('isSaving', true);
    fixture.detectChanges();
    const element = fixture.nativeElement as HTMLElement;

    expect(element.querySelector<HTMLButtonElement>('.btn-save')?.disabled).toBe(true);
    expect(element.querySelector<HTMLButtonElement>('.btn-cancel')?.disabled).toBe(true);
  });
});
