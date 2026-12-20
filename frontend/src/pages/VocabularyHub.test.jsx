import { cleanup, fireEvent, render, screen, waitFor } from '@testing-library/react';
import { MemoryRouter } from 'react-router-dom';
import { afterEach, beforeEach, expect, it, vi } from 'vitest';
import VocabularyHub from './VocabularyHub';
import api from '../services/api';
vi.mock('../services/api', () => ({ default: { get: vi.fn() } }));
vi.mock('../context/AuthContext', () => ({ useAuth: () => ({ user: { userId: 'student', activeCourseCode: 'en' } }) }));
vi.mock('../context/NotificationContext', () => ({ useNotifications: () => ({ notifications: {} }) }));
const words = [
    { word: 'late', translation: 'késői', nextPracticeAt: '2026-10-26T11:00:00+02:00', srsLevel: 6, mastered: true },
    { word: 'early', translation: 'korai', nextPracticeAt: '2026-10-26T08:30:00Z', srsLevel: 1, mastered: false },
    { word: 'same-time', translation: 'azonos', nextPracticeAt: '2026-10-26T08:30:00Z', srsLevel: 2, mastered: false },
];
let entries;
beforeEach(() => {
    vi.clearAllMocks();
    entries = structuredClone(words);
    api.get.mockImplementation(async (_url, { params }) => {
        const time = item => (item.nextPracticeAt ? Date.parse(item.nextPracticeAt) : -Infinity);
        const items = entries
            .filter(
                item =>
                    (!params.q || (item.word + item.translation).includes(params.q)) &&
                    (params.state === 'ALL' || (params.state === 'MASTERED' ? item.mastered : !item.mastered)) &&
                    (params.srsLevel === 'ALL' || item.srsLevel === Number(params.srsLevel))
            )
            .sort(
                (a, b) =>
                    (params.direction === 'DESC' ? -1 : 1) *
                    (params.orderBy === 'SRS_LEVEL' ? a.srsLevel - b.srsLevel : time(a) - time(b))
            );
        return { data: { items, hasMore: false, nextCursor: null } };
    });
});
afterEach(cleanup);
const order = () => screen.getAllByRole('rowheader').map(cell => cell.textContent);
async function setup() {
    render(
        <MemoryRouter>
            <VocabularyHub />
        </MemoryRouter>
    );
    return screen.findByRole('combobox', { name: 'Sorrend' });
}
it('orders actual instants ascending and descending, preserving ties and selector focus', async () => {
    const select = await setup();
    expect(order()).toEqual(['early', 'same-time', 'late']);
    expect(screen.getByRole('columnheader', { name: 'Következő Ismétlés' })).toHaveAttribute('aria-sort', 'ascending');
    select.focus();
    fireEvent.change(select, { target: { value: 'DESC' } });
    await waitFor(() => expect(order()).toEqual(['late', 'early', 'same-time']));
    expect(select).toHaveFocus();
    expect(screen.getByRole('columnheader', { name: 'Következő Ismétlés' })).toHaveAttribute('aria-sort', 'descending');
    expect(api.get).toHaveBeenLastCalledWith(
        '/vocabulary/hub',
        expect.objectContaining({ params: expect.objectContaining({ direction: 'DESC', limit: 25 }) })
    );
});
it('combines ordering with the existing text and learning-state filters', async () => {
    const select = await setup();
    fireEvent.change(select, { target: { value: 'DESC' } });
    fireEvent.change(screen.getByRole('combobox', { name: 'Tanulási állapot' }), { target: { value: 'LEARNING' } });
    await waitFor(() => expect(order()).toEqual(['early', 'same-time']));
    fireEvent.change(screen.getByRole('textbox', { name: 'Keresés szó vagy jelentés alapján' }), {
        target: { value: 'korai' },
    });
    await waitFor(() => expect(order()).toEqual(['early']));
    fireEvent.change(screen.getByRole('textbox', { name: 'Keresés szó vagy jelentés alapján' }), {
        target: { value: 'nincs' },
    });
    expect(await screen.findByText('Nem található szó a megadott szűrési feltételekkel.')).toBeInTheDocument();
});
it('keeps immediately due fallback rows first ascending and last descending', async () => {
    entries.push({ word: 'now', translation: 'most', srsLevel: 0, nextPracticeAt: null });
    const select = await setup();
    expect(order()[0]).toBe('now');
    fireEvent.change(select, { target: { value: 'DESC' } });
    await waitFor(() => expect(order().at(-1)).toBe('now'));
});
it('filters and sorts by SRS level across the server query', async () => {
    await setup();
    fireEvent.change(screen.getByRole('combobox', { name: 'Rendezés alapja' }), { target: { value: 'SRS_LEVEL' } });
    await waitFor(() => expect(order()).toEqual(['early', 'same-time', 'late']));
    expect(screen.getByRole('columnheader', { name: 'SRS Szint' })).toHaveAttribute('aria-sort', 'ascending');
    fireEvent.change(screen.getByRole('combobox', { name: 'Sorrend' }), { target: { value: 'DESC' } });
    await waitFor(() => expect(order()).toEqual(['late', 'same-time', 'early']));
    fireEvent.change(screen.getByRole('combobox', { name: 'SRS-szint' }), { target: { value: '2' } });
    await waitFor(() => expect(order()).toEqual(['same-time']));
    expect(api.get).toHaveBeenLastCalledWith(
        '/vocabulary/hub',
        expect.objectContaining({
            params: expect.objectContaining({ srsLevel: '2', orderBy: 'SRS_LEVEL', direction: 'DESC' }),
        })
    );
});
