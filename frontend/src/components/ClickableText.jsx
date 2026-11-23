import { useMemo, useEffect } from 'react';
import SmartWord from './SmartWord';
import LanguageText from './LanguageText';
import { useVocabularyCourse } from '../context/VocabularyCourseContext';
import { useAuth } from '../context/AuthContext';
import { courseTextTokens, wordKey } from '../utils/courseText';

/** Only words explicitly belonging to this course's target language can enter its dictionary. */
const ClickableText = ({
    text,
    disabled = false,
    source = 'LESSON',
    hint = '',
    hintDirection,
    onWordClick,
    onWordsFound,
    lang,
    languageParts,
}) => {
    const { vocabularyMap: globalMap, user } = useAuth() || {};
    const course = useVocabularyCourse();
    const vocabularyMap = course.courseId === user?.activeCourseId ? globalMap : null;
    const wordLanguage = lang || course.courseCode;

    const hintMap = useMemo(() => {
        const map = new Map();
        if (typeof hint !== 'string') return map;
        for (const pair of hint.split(',')) {
            const [left, right] = pair.split('=').map(value => value.trim());
            if (!left || !right) continue;
            const [target, native] = hintDirection === 'hu-to-target' ? [right, left] : [left, right];
            map.set(wordKey(target), native);
        }
        return map;
    }, [hint, hintDirection]);

    const tokens = useMemo(() => {
        const result = courseTextTokens(text, wordLanguage, languageParts, course.courseCode).map(token => {
            const preloaded = token.word && hintMap.get(token.word);
            return {
                ...token,
                preloaded,
                isClickable:
                    !disabled &&
                    !!token.word &&
                    (!!preloaded || (course.dictionaryEnabled && !(vocabularyMap?.[token.word] >= 3))),
            };
        });
        return {
            result,
            validWords: course.dictionaryEnabled
                ? [...new Set(result.filter(token => token.isClickable).map(token => token.word))]
                : [],
        };
    }, [
        text,
        wordLanguage,
        languageParts,
        course.courseCode,
        course.dictionaryEnabled,
        hintMap,
        vocabularyMap,
        disabled,
    ]);

    // Clear stale candidates as well, including when dictionary use becomes disabled.
    useEffect(() => {
        onWordsFound?.(tokens.validWords);
    }, [tokens.validWords, onWordsFound]);

    if (disabled) return <LanguageText text={text} lang={wordLanguage} parts={languageParts} />;

    return (
        <span lang={wordLanguage}>
            {tokens.result.map((token, index) =>
                token.isClickable ? (
                    <SmartWord
                        key={`${index}-${token.word}-${token.preloaded || ''}-${token.lang}`}
                        lang={token.lang}
                        word={token.text}
                        queryWord={token.word}
                        source={source}
                        preloadedTranslation={token.preloaded}
                        onWordClick={() => onWordClick?.(token.word)}
                    />
                ) : (
                    <span key={index} lang={token.lang}>
                        {token.text}
                    </span>
                )
            )}
        </span>
    );
};

export default ClickableText;
