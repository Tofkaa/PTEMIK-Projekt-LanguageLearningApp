import { safeImageUrl } from '../../utils/contentUrl';

export const exerciseTypes = [
    'TRANSLATION',
    'MULTIPLE_CHOICE',
    'WORD_BANK',
    'IMAGE_CHOICE',
    'IMAGE_SELECT',
    'WORD_MATCHING',
];
export const difficulties = [
    ['EASY', 'Könnyű'],
    ['MEDIUM', 'Közepes'],
    ['HARD', 'Nehéz'],
];
export const hasTextOptions = type => ['MULTIPLE_CHOICE', 'WORD_BANK', 'IMAGE_CHOICE'].includes(type);

const newExercise = () => ({
    type: 'TRANSLATION',
    difficulty: 'EASY',
    content: { question: '', questionLang: 'hu', answerLang: '' },
    correctAnswer: { answer: '' },
});
const newLesson = () => ({ title: '', description: '', exercises: [] });
const factories = {
    FULL_TOPIC: () => ({ topicName: '', description: '', lessons: [] }),
    LESSON: newLesson,
    EXERCISE: newExercise,
};

export function newCurriculumItem(level) {
    return factories[level]();
}

export function changeExerciseType(exercise, type) {
    const { options, imageOptions, ...content } = exercise.content;
    const next = { ...exercise, type, content, correctAnswer: { answer: '' } };
    if (hasTextOptions(type)) next.content.options = options || [];
    if (type === 'IMAGE_SELECT') {
        next.content.imageOptions =
            imageOptions || Array.from({ length: 4 }, (_, index) => ({ id: String(index + 1), url: '', alt: '' }));
        return clearImage(next);
    }
    if (type === 'WORD_MATCHING') {
        next.content.answerLang = '';
        next.correctAnswer = { pairs: Array.from({ length: 4 }, () => ({ word: '', meaning: '' })) };
    }
    return next;
}

function clearImage(exercise) {
    const {
        imageUrl: _legacyUrl,
        imageAlt: _alt,
        imageAltLang: _altLang,
        imagePurpose: _purpose,
        ...content
    } = exercise.content;
    return { ...exercise, imageUrl: undefined, content };
}

function clearAudio(exercise) {
    const {
        audioTranscript: _transcript,
        audioAlternative: _alternative,
        audioAlternativeLang: _altLang,
        audioLang: _language,
        ...content
    } = exercise.content;
    return { ...exercise, audioUrl: undefined, content };
}

function exportExercise(exercise, language, path) {
    const imageSource = (exercise.imageUrl || exercise.content.imageUrl)?.trim();
    if (imageSource && !safeImageUrl(imageSource)) throw new Error(`${path}: a kép elérési linkje nem támogatott.`);
    const withImage = imageSource ? { ...exercise, imageUrl: imageSource } : clearImage(exercise);
    const clean = withImage.audioUrl?.trim()
        ? { ...withImage, audioUrl: withImage.audioUrl.trim() }
        : clearAudio(withImage);
    const { content, correctAnswer } = clean;
    const exportContent = {
        ...content,
        ...(content.options && { options: content.options.map(option => option.trim()).filter(Boolean) }),
        ...(clean.imageUrl && {
            imageAltLang: content.imageAltLang || 'hu',
            imagePurpose: content.imagePurpose || 'informative',
        }),
        ...(clean.audioUrl && {
            audioLang: content.audioLang || language,
            audioAlternativeLang: content.audioAlternativeLang || 'hu',
        }),
    };
    if (exercise.type === 'IMAGE_SELECT') {
        exportContent.imageOptions = content.imageOptions.map(image => ({ ...image, url: image.url.trim() }));
        delete exportContent.answerLang;
    } else {
        exportContent.answerLang ||= language;
    }
    const solution = { ...correctAnswer };
    if (solution.acceptedAnswers) {
        solution.acceptedAnswers = solution.acceptedAnswers.map(answer => answer.trim()).filter(Boolean);
        if (!solution.acceptedAnswers.length) delete solution.acceptedAnswers;
    }
    const { imageUrl, audioUrl, type, difficulty } = clean;
    return {
        type,
        difficulty,
        content: exportContent,
        correctAnswer: solution,
        ...(imageUrl && { imageUrl }),
        ...(audioUrl && { audioUrl }),
    };
}

export function curriculumDocument(level, items, language, firstOrder = '1') {
    const append = level === 'LESSON' && !firstOrder.trim();
    const start = level === 'LESSON' ? Number(firstOrder) : 1;
    if (
        !append &&
        level === 'LESSON' &&
        (!Number.isInteger(start) || start < 0 || start + items.length - 1 > 2147483647)
    ) {
        throw new Error('Az új leckék sorszáma 0 és 2 147 483 647 közötti egész szám legyen.');
    }
    const exportLesson = (lesson, index, path) => ({
        ...lesson,
        orderIndex: append ? null : index + start,
        language,
        exercises: lesson.exercises.map((exercise, row) =>
            exportExercise(exercise, language, `${path}.exercises[${row}]`)
        ),
    });
    const serialized =
        level === 'FULL_TOPIC'
            ? items.map((topic, index) => ({
                  ...topic,
                  lessons: topic.lessons.map((lesson, row) =>
                      exportLesson(lesson, row, `$.items[${index}].lessons[${row}]`)
                  ),
              }))
            : level === 'LESSON'
              ? items.map((lesson, index) => exportLesson(lesson, index, `$.items[${index}]`))
              : items.map((exercise, index) => exportExercise(exercise, language, `$.items[${index}]`));
    return { schemaVersion: 1, level, items: serialized };
}
