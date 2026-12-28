import { Injectable, signal } from '@angular/core';

const STORAGE_KEY = 'theme';

@Injectable({
    providedIn: 'root'
})
export class ThemeService {
    theme = signal<string>('light');

    loadTheme(): void {
        const saved = localStorage.getItem(STORAGE_KEY);
        if (saved === 'light' || saved === 'dark') {
            this.applyTheme(saved);
            return;
        }
        if (this.prefersDark()) {
            this.applyTheme('dark');
        } else {
            this.applyTheme('light');
        }
    }

    setTheme(theme: string): void {
        localStorage.setItem(STORAGE_KEY, theme);
        this.applyTheme(theme);
    }

    isDark(): boolean {
        return this.theme() === 'dark';
    }

    private applyTheme(theme: string): void {
        if (theme === 'dark') {
            document.documentElement.setAttribute('data-theme', 'dark');
        } else {
            document.documentElement.removeAttribute('data-theme');
        }
        this.theme.set(theme);
    }

    private prefersDark(): boolean {
        if (typeof window.matchMedia !== 'function') {
            return false;
        }
        return window.matchMedia('(prefers-color-scheme: dark)').matches;
    }
}