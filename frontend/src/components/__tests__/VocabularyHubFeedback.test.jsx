import { act, cleanup, fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import { MemoryRouter } from 'react-router-dom';
import { afterEach, beforeEach, expect, it, vi } from 'vitest';
import VocabularyHub from '../../pages/VocabularyHub';
import api from '../../services/api';

const auth = vi.hoisted(() => ({
    user: { userId: 'learner', activeCourseId: 'course-en', activeCourseCode: 'en' },
    refreshVocabulary: vi.fn(),
}));
vi.mock('../../context/AuthContext', () => ({ useAuth: () => auth }));
vi.mock('../../context/NotificationContext', () => ({
    useNotifications: () => ({ notifications: {}, refreshNotifications: vi.fn() }),
}));
vi.mock('../../services/api', () => ({
    default: { get: vi.fn(), post: vi.fn() },
}));

const card = {
    vocabularyId: 'car-card', word: 'car', translation: 'autó', srsLevel: 2,
    manuallyAdded: true, personalMeaning: false, version: 3,
};
let personalXp;

beforeEach(() => {
    vi.clearAllMocks();
    personalXp = 0;
    api.get.mockImplementation(async url => ({
        data: url === '/vocabulary/limits'
            ? { cards: 1, cardLimit: 1000, createdToday: 1, dailyCardLimit: 100,
                personalXpToday: personalXp, dailyXpLimit: 50 }
            : { items: [card], hasMore: false, nextCursor: null },
    }));
});
afterEach(cleanup);

function open() {
    return render(<MemoryRouter><VocabularyHub /></MemoryRouter>);
}

it('keeps the duplicate notice visible inside the existing-card dialog', async () => {
    api.post.mockResolvedValue({ data: { ...card, existing: true } });
    open();
    await screen.findByRole('rowheader', { name: 'car' });
    fireEvent.click(screen.getByRole('button', { name: 'Új szó felvétele' }));
    fireEvent.change(screen.getByLabelText('Idegen nyelvű szó'), { target: { value: 'car' } });
    fireEvent.change(screen.getByLabelText('Magyar jelentés'), { target: { value: 'más jelentés' } });
    fireEvent.click(screen.getByRole('button', { name: 'Mentés' }));
    await waitFor(() => expect(screen.getByRole('dialog')).toHaveTextContent('A meglévő kártyát nyitottuk meg'));
    const dialog = within(screen.getByRole('dialog'));
    expect(dialog.getByLabelText('Magyar jelentés')).toHaveValue('autó');
    expect(dialog.getByRole('status')).toHaveTextContent('új példány és új felvételi keret felhasználása nélkül');
    expect(dialog.getByText(/Automatikus jutalmazás:/)).toBeInTheDocument();
});

it('distinguishes manual origin from automatic rewards and reloads the daily budget on return', async () => {
    open();
    await screen.findByRole('rowheader', { name: 'car' });
    const row = screen.getByRole('rowheader', { name: 'car' }).closest('tr');
    expect(within(row).getByText('Kézzel felvett')).toBeInTheDocument();
    expect(within(row).getByText('Automatikus jutalmazás')).toBeInTheDocument();
    expect(within(row).queryByText('Saját jelentés')).not.toBeInTheDocument();
    await screen.findByText(/Saját jelentésekből szerzett mai XP: 0 \/ 50/);
    personalXp = 1;
    await act(async () => fireEvent.focus(window));
    await screen.findByText(/Saját jelentésekből szerzett mai XP: 1 \/ 50/);
});
