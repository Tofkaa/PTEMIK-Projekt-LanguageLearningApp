/** The first supported course family uses Latin scripts; keep the original text intact. */
const WORDS = /[\p{L}\p{N}][\p{L}\p{M}\p{N}]*(?:['’ʼ\u2010\u2011-][\p{L}\p{M}\p{N}]+)*/gu;
const LATIN_WORD = /^[\p{Script=Latin}\p{M}]+(?:['’ʼ\u2010\u2011-][\p{Script=Latin}\p{M}]+)*$/u;
// Legacy questions do not declare the language of quoted/bracketed text. Do not guess it.
const UNDECLARED_QUOTES = /"[^"]*"|“[^”]*”|‘[^’]*’|(?<![\p{L}\p{M}])'[^']*'(?![\p{L}\p{M}])|\([^)]*\)/gu;

export function wordKey(word) {
    return word.normalize('NFC').toLowerCase().normalize('NFC');
}

function languageOf(tag) {
    if (typeof tag !== 'string' || !tag) return null;
    try { return new Intl.Locale(tag).language; }
    catch { return null; }
}

export function isCourseLanguage(tag, courseLanguage) {
    const language = languageOf(tag);
    return !!language && language !== 'hu' && language !== 'und'
        && (!courseLanguage || language === languageOf(courseLanguage));
}

export function hasTextParts(text, parts) {
    return Array.isArray(parts) && parts.length > 0
        && parts.every(part => typeof part?.text === 'string' && !!languageOf(part?.lang))
        && parts.map(part => part.text).join('') === text;
}

/** Explicit author segments take precedence over the question's overall language. */
export function courseTextTokens(text, lang, parts, courseLanguage) {
    if (typeof text !== 'string' || !text) return [];
    const declared = hasTextParts(text, parts);
    const segments = declared ? parts : [{ text, lang }];
    let position = 0;
    const ranges = segments.map(segment => {
        const start = position;
        position += segment.text.length;
        return { lang: segment.lang, start, end: position };
    }).filter(range => range.end > range.start);
    const quotes = declared ? [] : [...text.matchAll(UNDECLARED_QUOTES)]
        .map(match => ({ start: match.index, end: match.index + match[0].length }));
    const tokens = [];
    const overlaps = (range, start, end) => range.start < end && range.end > start;
    const appendPlain = (start, end) => {
        for (const range of ranges.filter(range => overlaps(range, start, end))) {
            tokens.push({ text: text.slice(Math.max(start, range.start), Math.min(end, range.end)), lang: range.lang });
        }
    };
    let offset = 0;
    for (const match of text.matchAll(WORDS)) {
        const start = match.index, end = start + match[0].length;
        appendPlain(offset, start);
        const covering = ranges.filter(range => overlaps(range, start, end));
        const language = covering[0]?.lang;
        // Segment the complete word before checking author spans: never learn fragments at a language boundary.
        const eligible = covering.every(range => isCourseLanguage(range.lang, courseLanguage)
            && languageOf(range.lang) === languageOf(language));
        if (eligible && LATIN_WORD.test(match[0]) && !quotes.some(quote => overlaps(quote, start, end))) {
            tokens.push({ text: match[0], lang: language, word: wordKey(match[0]) });
        } else {
            appendPlain(start, end);
        }
        offset = end;
    }
    appendPlain(offset, text.length);
    return tokens;
}

export function hasCourseWords(content, courseLanguage) {
    return courseTextTokens(content?.question, content?.questionLang, content?.questionParts, courseLanguage)
        .some(token => token.word);
}

export function languageName(tag) {
    if (!languageOf(tag)) return 'Ismeretlen';
    try {
        const name = new Intl.DisplayNames(['hu'], { type: 'language' }).of(tag);
        return name.charAt(0).toLocaleUpperCase('hu') + name.slice(1);
    } catch { return tag; }
}
