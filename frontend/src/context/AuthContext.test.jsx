import { act, cleanup, fireEvent, render, screen, waitFor } from '@testing-library/react';
import { afterEach, beforeEach, expect, it, vi } from 'vitest';
import { AuthProvider, useAuth } from './AuthContext';
import { vocabularyApi } from '../services/vocabularyApi';
import api from '../services/api';
import StreakIndicator from '../components/StreakIndicator';

vi.mock('../services/api', () => ({ default: { get: vi.fn() } }));
vi.mock('../services/vocabularyApi', () => ({ vocabularyApi: { getVocabularyMap: vi.fn() } }));

beforeEach(() => {
    localStorage.clear(); sessionStorage.clear(); vi.clearAllMocks();
    vocabularyApi.getVocabularyMap.mockResolvedValue({ data: {} });
});
afterEach(() => { cleanup(); localStorage.clear(); sessionStorage.clear(); });

function ProfileExample({ rememberMe }) {
    const { user, login, updateProfile } = useAuth();
    return <>
        <button onClick={() => login('original-access-token', { name: 'Teszt', xp: 0 }, rememberMe)}>Belépés</button>
        <button onClick={() => updateProfile({ name: 'Teszt', xp: 20 })}>Eredmény frissítése</button>
        <output aria-label="XP">{user?.xp ?? 'nincs'}</output>
    </>;
}

it.each([false, true])('updates progress without rewriting or moving the current token (remember=%s)', async rememberMe => {
    render(<AuthProvider><ProfileExample rememberMe={rememberMe} /></AuthProvider>);
    fireEvent.click(await screen.findByRole('button', { name: 'Belépés' }));
    await waitFor(() => expect(vocabularyApi.getVocabularyMap).toHaveBeenCalledTimes(1));
    const storage = rememberMe ? localStorage : sessionStorage;
    const otherStorage = rememberMe ? sessionStorage : localStorage;
    expect(storage.getItem('token')).toBe('original-access-token');
    // A refresh interceptor may replace the token before a lesson's profile update.
    storage.setItem('token', 'refreshed-access-token');
    fireEvent.click(screen.getByRole('button', { name: 'Eredmény frissítése' }));
    await waitFor(() => expect(screen.getByLabelText('XP')).toHaveTextContent('20'));
    expect(storage.getItem('token')).toBe('refreshed-access-token');
    expect(otherStorage.getItem('token')).toBeNull();
    expect(vocabularyApi.getVocabularyMap).toHaveBeenCalledTimes(2);
});

function LiveXp() {
    const { user, login, syncXp } = useAuth();
    return <>
        <button onClick={() => login('token', { userId: 'me', xp: 375 })}>Belépés XP</button>
        <button onClick={() => syncXp('other', 1000)}>Másik fiók</button>
        <button onClick={() => syncXp('me', 525)}>Jutalom</button>
        <output aria-label="Aktuális XP">{user?.xp}</output>
    </>;
}
it('synchronizes asynchronous XP rewards only into the matching account', async () => {
    render(<AuthProvider><LiveXp /></AuthProvider>);
    fireEvent.click(await screen.findByRole('button', { name: 'Belépés XP' }));
    await waitFor(() => expect(screen.getByLabelText('Aktuális XP')).toHaveTextContent('375'));
    fireEvent.click(screen.getByRole('button', { name: 'Másik fiók' })); expect(screen.getByLabelText('Aktuális XP')).toHaveTextContent('375');
    fireEvent.click(screen.getByRole('button', { name: 'Jutalom' })); expect(screen.getByLabelText('Aktuális XP')).toHaveTextContent('525');
});

function LiveStreak({ profile }) {
    const { login, streak, refreshStreak } = useAuth();
    return <>
        <button onClick={() => login('token', profile)}>Belépés</button>
        <button onClick={() => refreshStreak()}>Beadás</button>
        <StreakIndicator streak={streak} />
    </>;
}

it('refreshes after a submission and rolls over at Budapest midnight using the server clock', async () => {
    vi.useFakeTimers();
    try {
        vi.setSystemTime(new Date('2026-10-31T19:00:00Z'));
        const status = { days: 5, lastActivityDay: '2026-10-30',
            serverNow: '2026-10-31T22:59:58Z', nextDayAt: '2026-10-31T23:00:00Z' };
        const profile = { userId: 'streak-user', streak: 5, streakStatus: status };
        api.get.mockResolvedValueOnce({ data: { ...profile, streak: 6,
            streakStatus: { ...status, days: 6, lastActivityDay: '2026-10-31' } } });
        api.get.mockResolvedValueOnce({ data: { ...profile, streak: 6,
            streakStatus: { days: 6, lastActivityDay: '2026-10-31',
                serverNow: '2026-10-31T23:00:00Z', nextDayAt: '2026-11-01T23:00:00Z' } } });
        render(<AuthProvider><LiveStreak profile={profile} /></AuthProvider>);
        await act(async () => fireEvent.click(screen.getByRole('button', { name: 'Belépés' })));
        expect(screen.getByText('5 nap')).toBeInTheDocument();
        expect(screen.getByText('Ma még nincs teljesítve')).toBeInTheDocument();

        await act(async () => fireEvent.click(screen.getByRole('button', { name: 'Beadás' })));
        expect(screen.getByText('6 nap')).toBeInTheDocument();
        expect(screen.getByText('Ma teljesítve')).toBeInTheDocument();

        await act(async () => vi.advanceTimersByTimeAsync(2000));
        expect(screen.getByText('6 nap')).toBeInTheDocument();
        expect(screen.getByText('Ma még nincs teljesítve')).toBeInTheDocument();
    } finally {
        vi.useRealTimers();
    }
});
