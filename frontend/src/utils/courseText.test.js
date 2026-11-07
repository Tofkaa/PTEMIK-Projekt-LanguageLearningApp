import { describe, expect, it } from 'vitest';
import { courseTextTokens, hasCourseWords, languageName } from './courseText';

describe('course language metadata', () => {
    it.each([undefined, '', 'not_a_tag', 'hu-HU', 'und'])('does not learn from unspecified/native language %s', lang => {
        expect(hasCourseWords({ question: 'alma', questionLang: lang })).toBe(false);
    });

    it('uses regional language tags for the same course, while preserving the original tag and text', () => {
        const tokens = courseTextTokens('Äpfel?!', 'de-AT', undefined, 'de-DE');
        expect(tokens.filter(token => token.word).map(token => [token.word, token.lang])).toEqual([['äpfel', 'de-AT']]);
        expect(tokens.map(token => token.text).join('')).toBe('Äpfel?!');
    });

    it('does not split letters of unsupported scripts into misleading Latin lookup fragments', () => {
        const tokens = courseTextTokens('a東京b Ελληνικά', 'en', undefined, 'en');
        expect(tokens.some(token => token.word)).toBe(false);
        expect(tokens.map(token => token.text).join('')).toBe('a東京b Ελληνικά');
    });

    it('does not learn letter fragments from numbers or mixed alphanumeric tokens', () => {
        const tokens = courseTextTokens('A1 B2B 42 10ème apple', 'en', undefined, 'en');
        expect(tokens.filter(token => token.word).map(token => token.word)).toEqual(['apple']);
        expect(tokens.map(token => token.text).join('')).toBe('A1 B2B 42 10ème apple');
    });

    it('does not treat straight apostrophes inside contractions as quotation delimiters', () => {
        expect(courseTextTokens("Don't call John's mother.", 'en', undefined, 'en')
            .filter(token => token.word).map(token => token.word)).toEqual(["don't", 'call', "john's", 'mother']);
    });

    it('does not learn fragments of a word crossing explicit language boundaries', () => {
        const tokens = courseTextTokens('alma', 'en', [{ text: 'a', lang: 'en' }, { text: 'lma', lang: 'hu' }], 'en');
        expect(tokens.some(token => token.word)).toBe(false);
        expect(tokens.map(token => token.text).join('')).toBe('alma');
    });

    it('learns a complete word spanning adjacent author segments of the same language', () => {
        const tokens = courseTextTokens('café', 'fr', [{ text: 'ca', lang: 'fr' }, { text: 'fé', lang: 'fr' }], 'fr');
        expect(tokens.filter(token => token.word).map(token => token.word)).toEqual(['café']);
    });

    it('gets Hungarian language names beyond the original three courses', () => {
        expect(languageName('it')).toBe('Olasz');
        expect(languageName('fr')).toBe('Francia');
        expect(languageName('hu')).toBe('Magyar');
        expect(languageName('not_a_tag')).toBe('Ismeretlen');
    });
});
