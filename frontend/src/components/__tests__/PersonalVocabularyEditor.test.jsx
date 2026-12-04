import { cleanup, fireEvent, render, screen, waitFor } from '@testing-library/react';
import { afterEach, beforeEach, expect, it, vi } from 'vitest';
import PersonalVocabularyEditor from '../PersonalVocabularyEditor';
import api from '../../services/api';
vi.mock('../../services/api', () => ({ default: { post: vi.fn(), put: vi.fn(), delete: vi.fn() } }));
afterEach(cleanup);
beforeEach(() => vi.resetAllMocks());
const fill = () => {
    fireEvent.change(screen.getByLabelText('Idegen nyelvű szó'), { target: { value: 'apple' } });
    fireEvent.change(screen.getByLabelText('Magyar jelentés'), { target: { value: 'alma' } });
};
it('saves a manually entered meaning without making a dictionary call', async () => {
    const saved = vi.fn();
    api.post.mockResolvedValue({ data: { existing: false } });
    render(<PersonalVocabularyEditor courseId="course" onSaved={saved} onClose={vi.fn()} />);
    fireEvent.change(screen.getByLabelText('Idegen nyelvű szó'), { target: { value: 'green apple' } });
    fireEvent.change(screen.getByLabelText('Magyar jelentés'), { target: { value: 'zöld alma' } });
    fireEvent.click(screen.getByRole('button', { name: 'Mentés' }));
    await waitFor(() => expect(saved).toHaveBeenCalled());
    expect(api.post).toHaveBeenCalledExactlyOnceWith('/vocabulary/cards', {
        courseId: 'course',
        word: 'green apple',
        translation: 'zöld alma',
        acceptedMeanings: [],
        version: undefined,
    });
});
it('saves additional personal meanings on the owned card', async () => {
    const saved = vi.fn();
    api.post.mockResolvedValue({ data: { existing: false, personalMeaning: true } });
    render(<PersonalVocabularyEditor courseId="course" onSaved={saved} onClose={vi.fn()} />);
    fill();
    fireEvent.click(screen.getByRole('button', { name: 'Saját jelentés hozzáadása' }));
    fireEvent.change(screen.getByRole('textbox', { name: 'Saját alternatív jelentés 1' }), {
        target: { value: 'gyümölcs' },
    });
    fireEvent.click(screen.getByRole('button', { name: 'Mentés' }));
    await waitFor(() =>
        expect(api.post).toHaveBeenCalledWith('/vocabulary/cards', {
            courseId: 'course',
            word: 'apple',
            translation: 'alma',
            acceptedMeanings: ['gyümölcs'],
            version: undefined,
        })
    );
});
it('distinguishes cache-only suggestions from explicitly requested external help', async () => {
    api.post.mockResolvedValueOnce({ data: {} }).mockResolvedValueOnce({ data: { translation: 'alma' } });
    render(<PersonalVocabularyEditor courseId="course" onSaved={vi.fn()} onClose={vi.fn()} />);
    fireEvent.change(screen.getByLabelText('Idegen nyelvű szó'), { target: { value: 'apple' } });
    fireEvent.click(screen.getByRole('button', { name: 'Eltárolt jelentés' }));
    await screen.findByText(/nincs eltárolt jelentés/i);
    expect(api.post).toHaveBeenNthCalledWith(
        1,
        '/vocabulary/suggest',
        { courseId: 'course', word: 'apple', external: false },
        { skipGlobalError: true }
    );
    fireEvent.click(screen.getByRole('button', { name: 'Szótári segítség' }));
    await waitFor(() => expect(screen.getByLabelText('Magyar jelentés')).toHaveValue('alma'));
    expect(api.post).toHaveBeenNthCalledWith(
        2,
        '/vocabulary/suggest',
        { courseId: 'course', word: 'apple', external: true },
        { skipGlobalError: true }
    );
    expect(screen.getByRole('button', { name: 'Szótári segítség' })).toBeDisabled();
    fireEvent.click(screen.getByRole('button', { name: 'Eltárolt jelentés' }));
    expect(api.post).toHaveBeenCalledTimes(2);
});
it('honors the server retry delay without blocking manual entry', async () => {
    api.post.mockRejectedValueOnce({ response: { status: 429, headers: { 'retry-after': '25' } } });
    render(<PersonalVocabularyEditor courseId="course" onSaved={vi.fn()} onClose={vi.fn()} />);
    const word = screen.getByLabelText('Idegen nyelvű szó');
    const help = screen.getByRole('button', { name: 'Szótári segítség' });
    fireEvent.change(word, { target: { value: '123!!!' } });
    expect(help).toBeDisabled();
    fill();
    fireEvent.click(help);
    expect(await screen.findByRole('alert')).toHaveTextContent('25 másodperc');
    fireEvent.change(word, { target: { value: 'pear' } });
    expect(help).toBeDisabled();
    expect(screen.getByRole('button', { name: 'Eltárolt jelentés' })).toBeEnabled();
    expect(screen.getByRole('button', { name: 'Mentés' })).toBeEnabled();
});
it('identifies a meaning loaded from an owned legacy card instead of calling it a shared suggestion', async () => {
    api.post.mockResolvedValue({ data: { translation: 'légy', source: 'OWN_CARD' } });
    render(<PersonalVocabularyEditor courseId="course" onSaved={vi.fn()} onClose={vi.fn()} />);
    fireEvent.change(screen.getByLabelText('Idegen nyelvű szó'), { target: { value: 'fly' } });
    fireEvent.click(screen.getByRole('button', { name: 'Eltárolt jelentés' }));
    await waitFor(() => expect(screen.getByLabelText('Magyar jelentés')).toHaveValue('légy'));
    expect(screen.getByRole('status')).toHaveTextContent('saját meglévő kártyád');
    expect(screen.getByLabelText('Idegen nyelvű szó')).toHaveAccessibleDescription(/célnyelvén/);
});
it('requires confirmation to delete the owned manual card and sends its version and course', async () => {
    const saved = vi.fn();
    api.delete.mockResolvedValue({});
    render(
        <PersonalVocabularyEditor
            courseId="course"
            card={{ vocabularyId: 'word', word: 'apple', translation: 'alma', manuallyAdded: true, version: 3 }}
            onSaved={saved}
            onClose={vi.fn()}
        />
    );
    fireEvent.click(screen.getByRole('button', { name: 'Saját kártya törlése' }));
    expect(api.delete).not.toHaveBeenCalled();
    fireEvent.click(screen.getByRole('button', { name: 'Végleges törlés' }));
    await waitFor(() => expect(saved).toHaveBeenCalled());
    expect(api.delete).toHaveBeenCalledWith('/vocabulary/cards/word', { params: { courseId: 'course', version: 3 } });
});
it('opens the existing card when the server reports a duplicate instead of claiming a new save', async () => {
    const saved = vi.fn(),
        existing = { vocabularyId: 'old', existing: true, version: 2 };
    api.post.mockResolvedValue({ data: existing });
    render(<PersonalVocabularyEditor courseId="course" onSaved={saved} onClose={vi.fn()} />);
    fill();
    fireEvent.click(screen.getByRole('button', { name: 'Mentés' }));
    await waitFor(() => expect(saved).toHaveBeenCalledWith(expect.stringContaining('már szerepel'), existing));
});
