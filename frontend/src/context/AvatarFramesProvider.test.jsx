import { render, waitFor } from '@testing-library/react';
import { MemoryRouter } from 'react-router-dom';
import { expect, it, vi } from 'vitest';
import api from '../services/api';
import ProfileLink from '../components/profile/ProfileLink';
import AvatarFramesProvider from './AvatarFramesProvider';

vi.mock('../services/api', () => ({ default: { post: vi.fn() } }));
vi.mock('./AuthContext', () => ({ useAuth: () => ({ user: { userId: 'viewer', verified: true } }) }));

it('loads rendered user avatars in one batch, including duplicate and fallback avatars', async () => {
    api.post.mockResolvedValue({ data: { anna: { color: '#112233', accent: '#ffffff', pattern: 'STARS' } } });
    const { container } = render(<MemoryRouter><AvatarFramesProvider>
        <ProfileLink userId="anna" name="Anna in a classroom" />
        <ProfileLink userId="bela" name="Béla" />
        <ProfileLink userId="anna" name="Anna on a leaderboard" picture="https://placehold.co/avatar.png" />
        <ProfileLink userId="gone" name="Unavailable" available={false} />
    </AvatarFramesProvider></MemoryRouter>);
    await waitFor(() => expect(container.querySelectorAll('.cosmetic-avatar.cosmetic-pattern-stars')).toHaveLength(2));
    expect(api.post).toHaveBeenCalledExactlyOnceWith('/rewards/frames', { userIds: ['anna', 'bela'] }, { skipGlobalError: true });
    expect(container.querySelector('.cosmetic-pattern-stars .cosmetic-avatar-fallback')).toBeInTheDocument();
});
