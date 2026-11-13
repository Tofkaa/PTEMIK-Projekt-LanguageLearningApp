import { fireEvent, render, screen } from '@testing-library/react';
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
    fireEvent.click(button);
    expect(await screen.findByText('Kérelem elküldve')).toBeVisible();
    expect(api.post).toHaveBeenCalledWith('/friendships/request/other', undefined, { skipGlobalError: true });
});

it('shows mutual friends and the two Mastery metrics for accepted friends', async () => {
    api.get.mockResolvedValueOnce({
        data: { ...profile, relationship: { state: 'FRIENDS' }, mutualFriends: [{ userId: 'friend', name: 'Béla' }] },
    }).mockResolvedValueOnce({
        data: [{
            courseId: 'course', courseName: 'Angol', other: null,
            viewer: { completedLessons: 4, vocabularyCards: 16, masteredLessons: 3, masteredTopics: 1 },
        }],
    });
    openProfile();
    expect(await screen.findByRole('link', { name: 'Béla' })).toHaveAttribute('href', '/profile/friend');
    fireEvent.click(screen.getByRole('button', { name: 'Összehasonlítás megnyitása' }));
    expect(await screen.findByRole('table', { name: 'Angol' })).toBeVisible();
    expect(screen.getByRole('rowheader', { name: 'Lecke-Mastery' })).toBeVisible();
    expect(screen.getByRole('rowheader', { name: 'Témakör-Mastery' })).toBeVisible();
    expect(screen.getByRole('cell', { name: 'Még nem kezdte el' })).toHaveAttribute('rowspan', '4');
});
