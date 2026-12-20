import { fireEvent, render, screen, within } from '@testing-library/react';
import { MemoryRouter, Route, Routes } from 'react-router-dom';
import { beforeEach, expect, it, vi } from 'vitest';
import OtherProfile from './OtherProfile';
import api from '../services/api';

vi.mock('../services/api', () => ({ default: { get: vi.fn(), post: vi.fn() } }));
vi.mock('../context/AuthContext', () => ({ useAuth: () => ({ user: { userId: 'viewer', verified: true } }) }));
vi.mock('../context/NotificationContext', () => ({ useNotifications: () => ({ refreshNotifications: vi.fn() }) }));

const profile = {
    person: { userId: 'other', name: 'Anna' },
    xp: 50,
    streak: 3,
    commonClassrooms: [{ classroomId: 'room', name: 'Angol csoport' }],
    achievements: [{ achievementId: 'award', name: 'Első lecke', iconUrl: '🏅' }],
    relationship: { state: 'NONE' },
};

function openProfile() {
    render(<MemoryRouter initialEntries={['/profile/other']}><Routes>
        <Route path="/profile/:userId" element={<OtherProfile />} />
    </Routes></MemoryRouter>);
}

beforeEach(() => vi.resetAllMocks());

it('sends a request from a profile with hidden identifiers', async () => {
    api.get.mockResolvedValueOnce({ data: profile }).mockResolvedValueOnce({
        data: { ...profile, relationship: { state: 'OUTGOING' } },
    });
    api.post.mockResolvedValue({});
    openProfile();
    const button = await screen.findByRole('button', { name: 'Barátkérelem küldése' });
    expect(screen.getByRole('heading', { name: 'Anna' })).toBeVisible();
    expect(screen.getByRole('link', { name: 'Angol csoport' })).toHaveAttribute('href', '/classrooms/room');
    expect(screen.queryByText('Barátkód:', { exact: false })).not.toBeInTheDocument();
    expect(screen.queryByRole('heading', { name: 'Közös barátok' })).not.toBeInTheDocument();
    expect(screen.queryByRole('heading', { name: 'Haladás összehasonlítása' })).not.toBeInTheDocument();
    fireEvent.click(button);
    expect(await screen.findByText('Kérelem elküldve')).toBeVisible();
    expect(api.post).toHaveBeenCalledWith('/friendships/request/other', undefined, { skipGlobalError: true });
});

it('shows mutual friends and the two Mastery metrics for accepted friends', async () => {
    api.get.mockResolvedValueOnce({
        data: { ...profile, relationship: { state: 'FRIENDS' }, viewerStats: { xp: 70, streak: 1 },
            achievements: [
                { ...profile.achievements[0], viewerAchievedAt: '2026-01-02T00:00:00Z', otherAchievedAt: '2026-01-01T00:00:00Z', first: 'OTHER' },
                { achievementId: 'missing', name: 'Szókincs', otherAchievedAt: '2026-01-03T00:00:00Z' },
            ],
            mutualFriends: [{ userId: 'friend', name: 'Béla' }] },
    }).mockResolvedValueOnce({
        data: [{
            courseId: 'course', courseName: 'Angol', other: null,
            viewer: { completedLessons: 4, vocabularyCards: 16, masteredLessons: 3, masteredTopics: 1 },
        }],
    });
    openProfile();
    expect(await screen.findByRole('link', { name: 'Béla' })).toHaveAttribute('href', '/profile/friend');
    const sharedAward = screen.getByRole('heading', { name: 'Első lecke' }).closest('li');
    const winner = within(sharedAward).getByText('Korábban szerezte meg').parentElement.parentElement;
    expect(winner).toHaveTextContent('Anna');
    expect(winner.querySelector('time')).toHaveAttribute('datetime', '2026-01-01T00:00:00Z');
    const missingAward = screen.getByRole('heading', { name: 'Szókincs' }).closest('li');
    expect(within(missingAward).getByText('Még nincs meg')).toBeVisible();
    fireEvent.click(screen.getByRole('button', { name: 'Összehasonlítás megnyitása' }));
    const overall = screen.getByRole('table', { name: 'Összesített haladás' });
    expect(within(overall).getByRole('cell', { name: '+20 XP' })).toBeVisible();
    expect(within(overall).getByRole('cell', { name: '-2 nap' })).toBeVisible();
    expect(await screen.findByRole('table', { name: 'Angol' })).toBeVisible();
    expect(screen.getByRole('rowheader', { name: 'Lecke-Mastery' })).toBeVisible();
    expect(screen.getByRole('rowheader', { name: 'Témakör-Mastery' })).toBeVisible();
    expect(screen.getByRole('cell', { name: 'Még nem kezdte el' })).toHaveAttribute('rowspan', '4');
});

it('presents equipped cosmetics and renders biography text without activating markup or links', async () => {
    const biography = '<a href="https://example.test">teszt</a>';
    const appearance = { color: '#113355', accent: '#ffffff', pattern: 'STARS' };
    api.get.mockResolvedValueOnce({ data: { ...profile, cosmetics: { frame: appearance, background: appearance, biography } } });
    openProfile();
    const rendered = await screen.findByText(biography);
    expect(rendered).toBeVisible();
    expect(rendered.querySelector('a')).toBeNull();
    expect(document.querySelector('.profile-backdrop.cosmetic-pattern-stars .cosmetic-avatar.cosmetic-pattern-stars')).toBeVisible();
});
