import { cleanup, render, screen } from '@testing-library/react';
import { afterEach, expect, it, vi } from 'vitest';
import App from '../../App';
import { useAuth } from '../../context/AuthContext';

const { loadAdminPage } = vi.hoisted(() => ({ loadAdminPage: vi.fn() }));

vi.mock('../../pages/AdminDashboard', () => {
    loadAdminPage();
    return { default: () => <h1>Admin tesztoldal</h1> };
});
vi.mock('../../context/AuthContext', () => ({
    AuthProvider: ({ children }) => children,
    useAuth: vi.fn(),
}));
vi.mock('../../context/NotificationContext', () => ({
    NotificationProvider: ({ children }) => children,
    useNotifications: () => ({ notifications: {} }),
}));
vi.mock('../../context/ThemeContext', () => ({
    ThemeProvider: ({ children }) => children,
    useTheme: () => ({ theme: 'light' }),
}));
vi.mock('../NavigationBar', () => ({ default: () => null }));

afterEach(() => {
    cleanup();
    window.history.replaceState({}, '', '/');
});

it('loads the admin page only after the role and verification checks pass', async () => {
    window.history.replaceState({}, '', '/admin');
    useAuth.mockReturnValue({ user: null });
    const { rerender } = render(<App />);
    expect(screen.getByRole('heading', { name: /hozzáférés megtagadva/i })).toBeVisible();
    expect(loadAdminPage).not.toHaveBeenCalled();

    useAuth.mockReturnValue({ user: { userId: 'student', role: 'STUDENT', verified: true } });
    rerender(<App />);
    expect(screen.getByRole('heading', { name: /hozzáférés megtagadva/i })).toBeVisible();
    expect(loadAdminPage).not.toHaveBeenCalled();

    useAuth.mockReturnValue({ user: { userId: 'admin', role: 'ADMIN', verified: false } });
    rerender(<App />);
    expect(screen.getByText(/előbb meg kell erősítened az e-mail címedet/)).toBeVisible();
    expect(loadAdminPage).not.toHaveBeenCalled();

    useAuth.mockReturnValue({ user: { userId: 'admin', role: 'ADMIN', verified: true } });
    rerender(<App />);
    expect(await screen.findByRole('heading', { name: 'Admin tesztoldal' })).toBeVisible();
    expect(loadAdminPage).toHaveBeenCalledTimes(1);
});
