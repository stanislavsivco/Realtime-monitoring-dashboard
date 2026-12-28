import { ComponentFixture, TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';
import { provideHttpClient } from '@angular/common/http';
import { provideHttpClientTesting } from '@angular/common/http/testing';

import { Navbar } from './navbar';

describe('Navbar', () => {
    let fixture: ComponentFixture<Navbar>;
    let element: HTMLElement;

    beforeEach(async () => {
        localStorage.clear();
        document.documentElement.removeAttribute('data-theme');

        await TestBed.configureTestingModule({
            imports: [Navbar],
            providers: [provideRouter([]), provideHttpClient(), provideHttpClientTesting()],
        }).compileComponents();

        fixture = TestBed.createComponent(Navbar);
        fixture.detectChanges();
        element = fixture.nativeElement as HTMLElement;
    });

    afterEach(() => {
        localStorage.clear();
        document.documentElement.removeAttribute('data-theme');
    });

    it('switches to the dark theme and back', () => {
        const light = element.querySelector('.theme-option.light') as HTMLButtonElement;
        const dark = element.querySelector('.theme-option.dark') as HTMLButtonElement;
        expect(light.getAttribute('aria-pressed')).toBe('true');
        expect(dark.getAttribute('aria-pressed')).toBe('false');

        dark.click();
        fixture.detectChanges();

        expect(document.documentElement.getAttribute('data-theme')).toBe('dark');
        expect(dark.getAttribute('aria-pressed')).toBe('true');
        expect(light.getAttribute('aria-pressed')).toBe('false');

        light.click();
        fixture.detectChanges();

        expect(document.documentElement.hasAttribute('data-theme')).toBe(false);
        expect(light.getAttribute('aria-pressed')).toBe('true');
        expect(dark.getAttribute('aria-pressed')).toBe('false');
    });
});