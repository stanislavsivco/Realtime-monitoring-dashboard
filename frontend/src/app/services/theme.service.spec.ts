import { TestBed } from '@angular/core/testing';

import { ThemeService } from './theme.service';

describe('ThemeService', () => {
    let service: ThemeService;

    beforeEach(() => {
        localStorage.clear();
        document.documentElement.removeAttribute('data-theme');
        TestBed.configureTestingModule({});
        service = TestBed.inject(ThemeService);
    });

    afterEach(() => {
        vi.unstubAllGlobals();
        localStorage.clear();
        document.documentElement.removeAttribute('data-theme');
    });

    it('starts with the light theme when nothing is saved', () => {
        service.loadTheme();

        expect(service.theme()).toBe('light');
        expect(document.documentElement.hasAttribute('data-theme')).toBe(false);
    });

    it('follows the system setting when nothing is saved', () => {
        vi.stubGlobal('matchMedia', vi.fn(() => ({ matches: true })));

        service.loadTheme();

        expect(service.theme()).toBe('dark');
        expect(document.documentElement.getAttribute('data-theme')).toBe('dark');
    });

    it('prefers the saved theme over the system setting', () => {
        vi.stubGlobal('matchMedia', vi.fn(() => ({ matches: true })));
        localStorage.setItem('theme', 'light');

        service.loadTheme();

        expect(service.theme()).toBe('light');
    });

    it('ignores an unknown saved value', () => {
        localStorage.setItem('theme', 'purple');

        service.loadTheme();

        expect(service.theme()).toBe('light');
    });

    it('saves and applies the selected theme', () => {
        service.setTheme('dark');

        expect(localStorage.getItem('theme')).toBe('dark');
        expect(document.documentElement.getAttribute('data-theme')).toBe('dark');
        expect(service.isDark()).toBe(true);

        service.setTheme('light');

        expect(localStorage.getItem('theme')).toBe('light');
        expect(document.documentElement.hasAttribute('data-theme')).toBe(false);
        expect(service.isDark()).toBe(false);
    });
});