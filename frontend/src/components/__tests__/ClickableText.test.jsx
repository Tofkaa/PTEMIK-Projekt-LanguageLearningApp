import { cleanup, fireEvent, render, screen } from '@testing-library/react';
import ClickableText from '../ClickableText';
import { useAuth } from '../../context/AuthContext';
import { VocabularyCourseProvider } from '../../context/VocabularyCourseContext';
import { afterEach, beforeEach, describe, it, expect, vi } from 'vitest';

vi.mock('../../context/AuthContext', () => ({ useAuth: vi.fn() }));
vi.mock('../SmartWord', () => ({
    default: ({ word, queryWord, preloadedTranslation, lang, onWordClick }) => (
        <button lang={lang} data-word={queryWord} data-hint={preloadedTranslation} onClick={onWordClick}>{word}</button>
    ),
}));

beforeEach(() => useAuth.mockReturnValue({
    user: { activeCourseId: 'english', activeCourseCode: 'en' }, vocabularyMap: {},
}));
afterEach(cleanup);
const words = () => screen.queryAllByRole('button').map(button => button.textContent);

describe('course-aware clickable words', () => {
    it('keeps built-in hints usable without external lookup or automatic vocabulary candidates', () => {
        const found = vi.fn();
        render(<VocabularyCourseProvider courseId="italian" courseCode="it" dictionaryEnabled={false}>
            <ClickableText text="Mela pera" hint="alma = Mela" hintDirection="hu-to-target" onWordsFound={found} />
        </VocabularyCourseProvider>);
        expect(words()).toEqual(['Mela']);expect(screen.getByRole('button', { name: 'Mela' })).toHaveAttribute('data-hint', 'alma');
        expect(found).toHaveBeenLastCalledWith([]);
    });
    it('does not apply a built-in English stopword list to unknown words', () => {
        const { container } = render(<ClickableText text="The apple is red." />);
        expect(words()).toEqual(['The', 'apple', 'is', 'red']);
        expect(container.textContent).toBe('The apple is red.');
    });
    it('keeps known words plain and explicit hints clickable without lowercasing the translation', () => {
        useAuth.mockReturnValue({ user: { activeCourseId: 'english', activeCourseCode: 'en' }, vocabularyMap: { apple: 3, red: 6 } });
        render(<ClickableText text="The apple is red." hint="Piros = red" hintDirection="hu-to-target" />);
        expect(words()).toEqual(['The', 'is', 'red']);
        expect(screen.getByRole('button', { name: 'red' })).toHaveAttribute('data-hint', 'Piros');
    });
    it.each([
        ['de-DE', 'Äpfel, Straße und süß.', ['Äpfel', 'Straße', 'und', 'süß']],
        ['fr', 'L’été à Saint-Étienne.', ['L’été', 'à', 'Saint-Étienne']],
        ['es', '¡Niño, corazón y pingüino!', ['Niño', 'corazón', 'y', 'pingüino']],
        ['pt', 'Coração e maçã.', ['Coração', 'e', 'maçã']],
        ['pl', 'Żółć i źdźbło.', ['Żółć', 'i', 'źdźbło']],
        ['ro', 'Țară și pâine.', ['Țară', 'și', 'pâine']],
        ['vi', 'Tiếng Việt.', ['Tiếng', 'Việt']],
        ['tr', 'İstanbul güzel.', ['İstanbul', 'güzel']],
        ['it', "L'acqua è fresca.", ["L'acqua", 'è', 'fresca']],
    ])('preserves Latin-script words and punctuation for %s', (code, text, expected) => {
        const { container } = render(<VocabularyCourseProvider courseId="other" courseCode={code}>
            <ClickableText text={text} lang={code} />
        </VocabularyCourseProvider>);
        expect(words()).toEqual(expected);
        expect(container.textContent).toBe(text);
        screen.getAllByRole('button').forEach(button => expect(button).toHaveAttribute('lang', code));
    });
    it('normalizes lookup/callback keys while preserving decomposed display text and removing duplicates', () => {
        const found = vi.fn(), clicked = vi.fn();
        const text = 'Cafe\u0301 café CAFÉ';
        const { container } = render(<VocabularyCourseProvider courseId="french" courseCode="fr">
            <ClickableText text={text} onWordsFound={found} onWordClick={clicked} />
        </VocabularyCourseProvider>);
        expect(container.textContent).toBe(text);
        expect(found).toHaveBeenLastCalledWith(['café']);
        fireEvent.click(screen.getByRole('button', { name: 'CAFÉ' }));
        expect(clicked).toHaveBeenCalledWith('café');
        screen.getAllByRole('button').forEach(button => expect(button).toHaveAttribute('data-word', 'café'));
    });
    it('uses explicit language spans for Hungarian sentences and quoted foreign words', () => {
        const found = vi.fn();
        const text = 'Fordítsd: “Äpfel”, majd apple.';
        const parts = [{ text: 'Fordítsd: “', lang: 'hu' }, { text: 'Äpfel', lang: 'de-DE' },
            { text: '”, majd ', lang: 'hu' }, { text: 'apple', lang: 'en' }, { text: '.', lang: 'hu' }];
        const { container } = render(<VocabularyCourseProvider courseId="german" courseCode="de">
            <ClickableText text={text} lang="hu-HU" languageParts={parts} onWordsFound={found} />
        </VocabularyCourseProvider>);
        expect(words()).toEqual(['Äpfel']);
        expect(found).toHaveBeenLastCalledWith(['äpfel']);
        expect(container.textContent).toBe(text);
        expect(screen.getByText('apple')).toHaveAttribute('lang', 'en');
    });
    it('does not guess the language of undeclared quotations or brackets', () => {
        render(<ClickableText text={"Say \"Anya\" or 'Apa' (szülő)."} />);
        expect(words()).toEqual(['Say', 'or']);
    });
    it('does not translate Hungarian, a different course language, or unsupported scripts', () => {
        const view = render(<ClickableText text="alma körte" lang="hu-HU" />);
        expect(words()).toEqual([]);
        view.rerender(<ClickableText text="Äpfel" lang="de" />);
        expect(words()).toEqual([]);
        view.rerender(<ClickableText text="東京" lang="ja" />);
        expect(words()).toEqual([]);
    });
    it('ignores inconsistent metadata without changing the displayed question', () => {
        const { container } = render(<ClickableText text="alma" lang="hu" languageParts={[{ text: 'apple', lang: 'en' }]} />);
        expect(container.textContent).toBe('alma');
        expect(words()).toEqual([]);
    });
    it('clears auto-add candidates when content is replaced or dictionary use is disabled', () => {
        const found = vi.fn();
        const view = render(<ClickableText text="apple" onWordsFound={found} />);
        expect(found).toHaveBeenLastCalledWith(['apple']);
        view.rerender(<ClickableText text="apple" disabled onWordsFound={found} />);
        expect(found).toHaveBeenLastCalledWith([]);
        expect(words()).toEqual([]);
        view.rerender(<ClickableText text="pear" onWordsFound={found} />);
        expect(found).toHaveBeenLastCalledWith(['pear']);
        view.rerender(<ClickableText text="" onWordsFound={found} />);
        expect(found).toHaveBeenLastCalledWith([]);
    });
});
