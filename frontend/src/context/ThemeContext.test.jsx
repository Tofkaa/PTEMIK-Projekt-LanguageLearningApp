import { act, cleanup, fireEvent, render, screen } from '@testing-library/react';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { ThemeProvider, useTheme } from './ThemeContext';
import ThemeToggle from '../components/ThemeToggle';

let media;
let listeners;

function Preview() {
    const { theme } = useTheme();
    return <><ThemeToggle /><output aria-label="Aktuális téma">{theme}</output>
        <input aria-label="Válasz" defaultValue="alma" /></>;
}

function openPreview() {
    return render(<ThemeProvider><Preview /></ThemeProvider>);
}

const picker = () => screen.getByRole('button', { name: /Megjelenési téma/ });

function selectTheme(label) {
    fireEvent.click(picker());
    fireEvent.click(screen.getByRole('button', { name: label }));
}

function setSystemDark(matches) {
    act(() => {
        media.matches = matches;
        listeners.forEach(listener => listener());
    });
}

describe('theme preferences', () => {
    beforeEach(() => {
        localStorage.clear();
        listeners = new Set();
        media = {
            matches: false,
            addEventListener: vi.fn((type, listener) => listeners.add(listener)),
            removeEventListener: vi.fn((type, listener) => listeners.delete(listener)),
        };
        vi.stubGlobal('matchMedia', vi.fn(() => media));
    });

    afterEach(() => {
        cleanup();
        vi.restoreAllMocks();
        vi.unstubAllGlobals();
        localStorage.clear();
        document.documentElement.removeAttribute('data-bs-theme');
        document.documentElement.style.colorScheme = '';
        document.body.className = '';
    });

    it('follows system changes by default without losing the current answer or focus', () => {
        openPreview();
        expect(picker()).toHaveAccessibleName('Megjelenési téma, jelenleg Rendszer');
        expect(document.documentElement).toHaveAttribute('data-bs-theme', 'light');
        const answer = screen.getByRole('textbox', { name: 'Válasz' });
        fireEvent.change(answer, { target: { value: 'körte' } });
        answer.focus();
        setSystemDark(true);
        expect(document.documentElement).toHaveAttribute('data-bs-theme', 'dark');
        expect(document.documentElement.style.colorScheme).toBe('dark');
        expect(answer).toHaveValue('körte');
        expect(answer).toHaveFocus();
        expect(localStorage.getItem('app-theme')).toBe('system');
    });

    it.each(['light', 'dark'])('preserves an existing %s choice across system changes and remounts', saved => {
        localStorage.setItem('app-theme', saved);
        const view = openPreview();
        setSystemDark(true);
        setSystemDark(false);
        expect(document.documentElement).toHaveAttribute('data-bs-theme', saved);
        view.unmount();
        openPreview();
        expect(picker()).toHaveAccessibleName('Megjelenési téma, jelenleg ' + (saved === 'light' ? 'Világos' : 'Sötét'));
    });

    it('persists manual selection and allows returning to the current system preference', () => {
        openPreview();
        selectTheme('Sötét');
        expect(localStorage.getItem('app-theme')).toBe('dark');
        expect(document.body).toHaveClass('bg-dark', 'text-light');
        selectTheme('Rendszer');
        expect(document.documentElement).toHaveAttribute('data-bs-theme', 'light');
        expect(document.body).not.toHaveClass('bg-dark', 'text-light');
        setSystemDark(true);
        expect(document.documentElement).toHaveAttribute('data-bs-theme', 'dark');
    });

    it('ignores an invalid saved preference', () => {
        localStorage.setItem('app-theme', 'invalid');
        media.matches = true;
        openPreview();
        expect(picker()).toHaveAccessibleName('Megjelenési téma, jelenleg Rendszer');
        expect(document.documentElement).toHaveAttribute('data-bs-theme', 'dark');
    });

    it('still allows switching when browser storage is blocked', () => {
        vi.spyOn(Storage.prototype, 'getItem').mockImplementation(() => { throw new Error('blocked'); });
        vi.spyOn(Storage.prototype, 'setItem').mockImplementation(() => { throw new Error('blocked'); });
        openPreview();
        selectTheme('Sötét');
        expect(document.documentElement).toHaveAttribute('data-bs-theme', 'dark');
    });

    it('keeps labels in the opened menu and exposes the selected choice', () => {
        openPreview();
        expect(picker()).toHaveAttribute('aria-expanded', 'false');
        expect(picker()).toHaveClass('btn-outline-info');
        expect(picker()).not.toHaveTextContent('Rendszer');
        fireEvent.click(picker());
        expect(picker()).toHaveAttribute('aria-expanded', 'true');
        expect(screen.getByRole('button', { name: 'Rendszer' })).toHaveAttribute('aria-pressed', 'true');
        expect(screen.getByRole('button', { name: 'Világos' })).toBeVisible();
        expect(screen.getByRole('button', { name: 'Sötét' })).toBeVisible();
    });

    it('cleans up the system preference listener', () => {
        const view = openPreview();
        expect(listeners.size).toBe(1);
        view.unmount();
        expect(listeners.size).toBe(0);
    });
});
