import { cleanup, fireEvent, render, screen, waitFor } from '@testing-library/react';
import { afterEach, beforeEach, expect, it, vi } from 'vitest';
import DictionaryManager from '../admin/DictionaryManager';
import api from '../../services/api';
vi.mock('../../services/api', () => ({ default: { get: vi.fn(), post: vi.fn(), put: vi.fn(), delete: vi.fn() } }));
vi.mock('../../context/AuthContext', () => ({ useAuth: () => ({ user: { userId: 'admin' } }) }));
const common = {
    translationId: 'shared',
    sourceLanguage: 'en',
    targetLanguage: 'hu',
    word: 'apple',
    translation: 'alma',
    acceptedMeanings: ['almatermés'],
    version: 2,
    linkedCards: 3,
    origin: 'API',
    invalidated: false,
};
const card = {
    vocabularyId: 'card',
    userId: 'learner',
    courseId: 'course',
    courseTitle: 'Angol',
    word: 'apple',
    translation: 'saját alma',
    version: 4,
    srsLevel: 3,
    nextPracticeAt: '2026-11-10T00:00:00Z',
    personalMeaning: true,
    manuallyAdded: true,
};
beforeEach(() => {
    vi.resetAllMocks();
    api.get.mockImplementation(async url => ({
        data:
            url === '/admin/dictionary/source-languages'
                ? ['de', 'en']
                : {
                      items:
                          url === '/admin/dictionary'
                              ? [common]
                              : url === '/admin/users'
                                ? [{ userId: 'learner', email: 'learner@example.test', name: 'Tanuló' }]
                                : [card],
                      hasMore: false,
                  },
    }));
    api.put.mockResolvedValue({ data: {} });
    api.post.mockResolvedValue({ data: {} });
    api.delete.mockResolvedValue({});
});
afterEach(cleanup);
async function sharedEditor() {
    render(<DictionaryManager />);
    fireEvent.click(await screen.findByRole('button', { name: 'apple közös fordításának kezelése' }));
    fireEvent.change(screen.getByLabelText('Adminisztrátori indoklás'), { target: { value: 'Hibabejelentés' } });
}
async function supportEditor() {
    render(<DictionaryManager />);
    fireEvent.click(screen.getByRole('button', { name: 'Tanulói kártyák' }));
    fireEvent.click(await screen.findByRole('button', { name: 'learner@example.test kártyáinak megnyitása' }));
    fireEvent.click(await screen.findByRole('button', { name: 'apple tanulói kártyájának kezelése' }));
}
it('sends a versioned shared correction with a required reason and no SRS mutation fields', async () => {
    render(<DictionaryManager />);
    await screen.findByRole('option', { name: 'en' });
    fireEvent.change(screen.getByRole('combobox', { name: 'Forrásnyelv kódja' }), { target: { value: 'en' } });
    await waitFor(() =>
        expect(api.get).toHaveBeenCalledWith(
            '/admin/dictionary',
            expect.objectContaining({
                params: expect.objectContaining({ language: 'en' }),
            })
        )
    );
    fireEvent.click(await screen.findByRole('button', { name: 'apple közös fordításának kezelése' }));
    fireEvent.change(screen.getByLabelText('Adminisztrátori indoklás'), { target: { value: 'Hibabejelentés' } });
    fireEvent.change(screen.getByLabelText('Javított magyar jelentés'), { target: { value: 'javított alma' } });
    fireEvent.click(screen.getByRole('button', { name: 'Közös javítás mentése' }));
    await waitFor(() =>
        expect(api.put).toHaveBeenCalledWith('/admin/dictionary/shared', {
            version: 2,
            translation: 'javított alma',
            acceptedMeanings: ['almatermés'],
            reason: 'Hibabejelentés',
        })
    );
});
it('adds and removes approved meanings in the versioned shared edit', async () => {
    await sharedEditor();
    expect(screen.getByText(/További elfogadott jelentések: almatermés/)).toBeInTheDocument();
    fireEvent.click(screen.getByRole('button', { name: 'Jelentés hozzáadása' }));
    fireEvent.change(screen.getByRole('textbox', { name: 'Alternatív jelentés 2' }), { target: { value: 'gyümölcs' } });
    fireEvent.click(screen.getByRole('button', { name: 'Közös javítás mentése' }));
    await waitFor(() =>
        expect(api.put).toHaveBeenCalledWith('/admin/dictionary/shared', {
            version: 2,
            translation: 'alma',
            acceptedMeanings: ['almatermés', 'gyümölcs'],
            reason: 'Hibabejelentés',
        })
    );
});
it('keeps a provider suggestion as a preview until explicitly accepted', async () => {
    api.post.mockResolvedValueOnce({ data: { translation: 'új javaslat', previewToken: 'proof' } });
    await sharedEditor();
    fireEvent.click(screen.getByRole('button', { name: 'Új szótári javaslat lekérése' }));
    await screen.findByText('új javaslat');
    expect(screen.getByLabelText('Javított magyar jelentés')).toHaveValue('alma');
    expect(api.put).not.toHaveBeenCalled();
    expect(api.post).toHaveBeenCalledTimes(1);
    fireEvent.click(screen.getByRole('button', { name: 'Javaslat elfogadása és mentése' }));
    await waitFor(() =>
        expect(api.post).toHaveBeenCalledWith('/admin/dictionary/shared/accept', {
            previewToken: 'proof',
            reason: 'Hibabejelentés',
        })
    );
});
it('requires separate confirmation before invalidating all linked common cards', async () => {
    await sharedEditor();
    fireEvent.click(screen.getByRole('button', { name: 'Érvénytelenítés' }));
    expect(api.post).not.toHaveBeenCalled();
    fireEvent.click(screen.getByRole('button', { name: 'Érvénytelenítés megerősítése' }));
    await waitFor(() =>
        expect(api.post).toHaveBeenCalledWith('/admin/dictionary/shared/invalidate', {
            version: 2,
            translation: 'alma',
            acceptedMeanings: ['almatermés'],
            reason: 'Hibabejelentés',
        })
    );
});
it('requires a support reason and targets the selected owner and card only', async () => {
    await supportEditor();
    expect(screen.getByRole('button', { name: 'Egyéni javítás mentése' })).toBeDisabled();
    fireEvent.change(screen.getByLabelText('Támogatási indoklás'), { target: { value: 'Tulajdonosi kérés' } });
    fireEvent.change(screen.getByLabelText('Javított magyar jelentés'), { target: { value: 'egyéni javítás' } });
    fireEvent.click(screen.getByRole('button', { name: 'Egyéni javítás mentése' }));
    await waitFor(() =>
        expect(api.put).toHaveBeenCalledWith('/admin/dictionary/users/learner/cards/card', {
            version: 4,
            translation: 'egyéni javítás',
            reason: 'Tulajdonosi kérés',
        })
    );
});
it('confirms destructive support deletion and sends the reason and expected version in the body', async () => {
    await supportEditor();
    fireEvent.change(screen.getByLabelText('Támogatási indoklás'), { target: { value: 'Törlési kérés' } });
    fireEvent.click(screen.getByRole('button', { name: 'Kártya törlése' }));
    expect(api.delete).not.toHaveBeenCalled();
    fireEvent.click(screen.getByRole('button', { name: 'Kártyatörlés megerősítése' }));
    await waitFor(() =>
        expect(api.delete).toHaveBeenCalledWith('/admin/dictionary/users/learner/cards/card', {
            data: { version: 4, translation: 'saját alma', reason: 'Törlési kérés' },
        })
    );
});
