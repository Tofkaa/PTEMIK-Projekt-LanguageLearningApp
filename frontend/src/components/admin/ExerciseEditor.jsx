import { Button } from 'react-bootstrap';
import { exerciseTypeLabel } from '../../utils/exerciseTypeLabel';
import EditorField from './EditorField';
import { changeExerciseType, difficulties, exerciseTypes, hasTextOptions } from './curriculumDraft';

const types = exerciseTypes.map(type => [type, exerciseTypeLabel(type)]);
const purposes = [
    ['informative', 'Illusztráció'],
    ['visual-assessment', 'A megoldás része'],
];
const splitLines = value => value.split('\n');

export default function ExerciseEditor({ value, onChange, language }) {
    const { type, difficulty, content, correctAnswer } = value;
    const set = (key, next) => onChange({ ...value, [key]: next });
    const setContent = (key, next) => set('content', { ...content, [key]: next });
    const setAnswer = (key, next) => set('correctAnswer', { ...correctAnswer, [key]: next });
    const languages = [['hu', 'Magyar'], ...(language && language !== 'hu' ? [[language, language]] : [])];
    const answerLanguages = [['', 'Kurzus célnyelve'], ...languages];
    const textOptions = content.options?.map(option => option.trim()).filter(Boolean) || [];
    const isChoice = type === 'MULTIPLE_CHOICE' || type === 'IMAGE_CHOICE';

    const changeOptions = text => {
        const options = splitLines(text);
        const selected = options.some(option => option.trim() === correctAnswer.answer);
        onChange({
            ...value,
            content: { ...content, options },
            correctAnswer: isChoice && !selected ? { answer: '' } : correctAnswer,
        });
    };
    const changePair = (index, key, text) => {
        setAnswer(
            'pairs',
            correctAnswer.pairs.map((pair, row) => (row === index ? { ...pair, [key]: text } : pair))
        );
    };
    const changeQuestion = question => {
        const { questionParts: _previousParts, ...remaining } = content;
        set('content', { ...remaining, question });
    };
    const changeImage = imageUrl => {
        const { imageUrl: _legacyUrl, ...remaining } = content;
        onChange({ ...value, content: remaining, imageUrl });
    };

    return (
        <>
            <div className="admin-editor-fields">
                <EditorField
                    label="Feladattípus"
                    value={type}
                    options={types}
                    onChange={next => onChange(changeExerciseType(value, next))}
                />
                <EditorField
                    label="Nehézség"
                    value={difficulty}
                    options={difficulties}
                    onChange={next => set('difficulty', next)}
                />
                <EditorField
                    label="Kérdés"
                    data-curriculum-field="question"
                    wide
                    multiline
                    required
                    value={content.question}
                    onChange={changeQuestion}
                />
                <EditorField
                    label="Kérdés nyelve"
                    value={content.questionLang}
                    options={languages}
                    onChange={next => setContent('questionLang', next)}
                />
                {type !== 'IMAGE_SELECT' && type !== 'WORD_MATCHING' && (
                    <EditorField
                        label="Válasz nyelve"
                        value={content.answerLang}
                        options={answerLanguages}
                        onChange={next => setContent('answerLang', next)}
                    />
                )}
                {hasTextOptions(type) && (
                    <EditorField
                        label={
                            type === 'WORD_BANK' ? 'Szóbank elemei, soronként egy' : 'Válaszlehetőségek, soronként egy'
                        }
                        wide
                        multiline
                        required
                        value={content.options?.join('\n')}
                        onChange={changeOptions}
                    />
                )}
                {isChoice && (
                    <EditorField
                        label="Helyes válasz"
                        data-curriculum-field="correctAnswer.answer"
                        required
                        value={correctAnswer.answer}
                        options={[
                            ['', 'Válassz a megadott lehetőségek közül'],
                            ...[...new Set(textOptions)].map(option => [option, option]),
                        ]}
                        onChange={next => setAnswer('answer', next)}
                    />
                )}
                {(type === 'TRANSLATION' || type === 'WORD_BANK') && (
                    <EditorField
                        label="Mintamegoldás"
                        data-curriculum-field="correctAnswer.answer"
                        wide
                        required
                        value={correctAnswer.answer}
                        onChange={next => setAnswer('answer', next)}
                    />
                )}
                {type === 'TRANSLATION' && (
                    <EditorField
                        label="További elfogadott válaszok, soronként egy"
                        wide
                        multiline
                        value={correctAnswer.acceptedAnswers?.join('\n')}
                        onChange={next => setAnswer('acceptedAnswers', splitLines(next))}
                    />
                )}
                {type === 'IMAGE_SELECT' && (
                    <EditorField
                        label="Helyes kép"
                        data-curriculum-field="correctAnswer.answer"
                        required
                        value={correctAnswer.answer}
                        options={[
                            ['', 'Válassz képet'],
                            ...content.imageOptions.map(image => [image.id, `${image.id}. kép`]),
                        ]}
                        onChange={next => setAnswer('answer', next)}
                    />
                )}
            </div>
            {type === 'IMAGE_SELECT' && (
                <div className="mt-3">
                    {content.imageOptions.map((image, index) => (
                        <fieldset className="admin-editor-block" key={image.id}>
                            <legend>{image.id}. kép</legend>
                            <div className="admin-editor-fields">
                                <EditorField
                                    label="Kép elérési linkje"
                                    wide
                                    required
                                    maxLength={4096}
                                    value={image.url}
                                    onChange={next =>
                                        setContent(
                                            'imageOptions',
                                            content.imageOptions.map((row, i) =>
                                                i === index ? { ...row, url: next } : row
                                            )
                                        )
                                    }
                                />
                                <EditorField
                                    label="Helyettesítő szöveg"
                                    wide
                                    required
                                    value={image.alt}
                                    maxLength={500}
                                    onChange={next =>
                                        setContent(
                                            'imageOptions',
                                            content.imageOptions.map((row, i) =>
                                                i === index ? { ...row, alt: next } : row
                                            )
                                        )
                                    }
                                />
                            </div>
                        </fieldset>
                    ))}
                </div>
            )}
            {type === 'WORD_MATCHING' && (
                <div className="mt-3">
                    {correctAnswer.pairs.map((pair, index) => (
                        <fieldset className="admin-editor-block" key={index}>
                            <legend>{index + 1}. szópár</legend>
                            <div className="admin-editor-fields">
                                <EditorField
                                    label="Célnyelvi szó"
                                    value={pair.word}
                                    required
                                    maxLength={250}
                                    onChange={next => changePair(index, 'word', next)}
                                />
                                <EditorField
                                    label="Magyar jelentés"
                                    value={pair.meaning}
                                    required
                                    maxLength={250}
                                    onChange={next => changePair(index, 'meaning', next)}
                                />
                            </div>
                            {correctAnswer.pairs.length > 4 && (
                                <Button
                                    className="mt-2"
                                    size="sm"
                                    variant="outline-danger"
                                    onClick={() =>
                                        setAnswer(
                                            'pairs',
                                            correctAnswer.pairs.filter((_, row) => row !== index)
                                        )
                                    }
                                >
                                    Szópár eltávolítása
                                </Button>
                            )}
                        </fieldset>
                    ))}
                    <Button
                        size="sm"
                        variant="outline-info"
                        disabled={correctAnswer.pairs.length >= 20}
                        onClick={() => setAnswer('pairs', [...correctAnswer.pairs, { word: '', meaning: '' }])}
                    >
                        Szópár hozzáadása
                    </Button>
                </div>
            )}
            <details
                className="mt-3"
                open={
                    type === 'IMAGE_CHOICE' || value.imageUrl || content.imageUrl || value.audioUrl ? true : undefined
                }
            >
                <summary>{type === 'IMAGE_SELECT' ? 'Hang' : 'Kép és hang'}</summary>
                <div className="admin-editor-fields mt-2">
                    {type !== 'IMAGE_SELECT' && (
                        <>
                            <EditorField
                                label="Kép elérési linkje"
                                data-curriculum-field="imageUrl"
                                wide
                                required={type === 'IMAGE_CHOICE'}
                                maxLength={4096}
                                value={value.imageUrl || content.imageUrl}
                                onChange={changeImage}
                            />
                            {!!(value.imageUrl || content.imageUrl)?.trim() && (
                                <>
                                    <EditorField
                                        label="Helyettesítő szöveg"
                                        wide
                                        required
                                        value={content.imageAlt}
                                        onChange={next => setContent('imageAlt', next)}
                                    />
                                    <EditorField
                                        label="A helyettesítő szöveg nyelve"
                                        value={content.imageAltLang || 'hu'}
                                        options={languages}
                                        onChange={next => setContent('imageAltLang', next)}
                                    />
                                    <EditorField
                                        label="A kép szerepe"
                                        value={content.imagePurpose || 'informative'}
                                        options={purposes}
                                        onChange={next => setContent('imagePurpose', next)}
                                    />
                                </>
                            )}
                        </>
                    )}
                    <EditorField
                        label="Hang elérési linkje"
                        data-curriculum-field="audioUrl"
                        wide
                        maxLength={4096}
                        value={value.audioUrl}
                        onChange={next => set('audioUrl', next)}
                        placeholder="Cloudinary HTTPS vagy /media/audio/…"
                    />
                    {!!value.audioUrl?.trim() && (
                        <>
                            <EditorField
                                label="Hang leirata a kurzus célnyelvén"
                                data-curriculum-field="content.audioTranscript"
                                wide
                                multiline
                                required
                                value={content.audioTranscript}
                                onChange={next => setContent('audioTranscript', next)}
                            />
                            <EditorField
                                label="Szöveges alternatíva"
                                data-curriculum-field="content.audioAlternative"
                                wide
                                multiline
                                required
                                value={content.audioAlternative}
                                onChange={next => setContent('audioAlternative', next)}
                            />
                            <EditorField
                                label="A szöveges alternatíva nyelve"
                                data-curriculum-field="content.audioAlternativeLang"
                                value={content.audioAlternativeLang || 'hu'}
                                options={languages}
                                onChange={next => setContent('audioAlternativeLang', next)}
                            />
                        </>
                    )}
                </div>
            </details>
        </>
    );
}
