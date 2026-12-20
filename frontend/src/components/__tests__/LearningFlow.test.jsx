import { act, cleanup, fireEvent, render, screen, waitFor } from '@testing-library/react';
import { MemoryRouter, Route, Routes } from 'react-router-dom';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import CryptoJS from 'crypto-js';
import LessonPlayer from '../../pages/LessonPlayer';
import AssignmentPlayer from '../../pages/AssignmentPlayer';
import VocabularyPractice from '../../pages/VocabularyPractice';
import api from '../../services/api';
import { assignmentApi } from '../../services/assignmentApi';

vi.mock('../../services/api', () => ({ default: { get: vi.fn(), post: vi.fn() } }));
vi.mock('../../services/assignmentApi', () => ({
    assignmentApi: { submitAssignment: vi.fn(), getSession: vi.fn(), saveDraft: vi.fn() },
}));
const auth = vi.hoisted(() => ({
    user: { xp: 0, streak: 0, activeCourseId: 'course-en' },
    updateProfile: vi.fn(),
    vocabularyMap: {},
}));
vi.mock('../../context/AuthContext', () => ({
    useAuth: () => auth,
}));
vi.mock('../../context/NotificationContext', () => ({
    useNotifications: () => ({ refreshNotifications: vi.fn() }),
}));

const questions = [
    {
        exerciseId: 'one',
        type: 'TRANSLATION',
        content: { question: 'Fordítsd le: alma', questionLang: 'hu', answerLang: 'en' },
    },
    {
        exerciseId: 'two',
        type: 'TRANSLATION',
        content: { question: 'Fordítsd le: körte', questionLang: 'hu', answerLang: 'en' },
    },
];
const practice = [
    {
        exerciseId: 'one',
        type: 'TRANSLATION',
        question: 'Fordítsd le: apple',
        targetWord: 'apple',
        correctAnswer: 'alma',
    },
    {
        exerciseId: 'two',
        type: 'TRANSLATION',
        question: 'Fordítsd le: pear',
        targetWord: 'pear',
        correctAnswer: 'körte',
    },
];
const lessonResult = {
    passed: true,
    totalQuestionsCount: 2,
    correctAnswersCount: 2,
    xpEarned: 20,
    mistakes: [],
    feedback: 'Szép munka!',
};

beforeEach(() => {
    vi.resetAllMocks();
    api.get.mockImplementation(async url => ({
        data: url.startsWith('/lessons/')
            ? questions
            : url === '/vocabulary/practice/generate'
              ? practice
              : { xp: 20, streak: 1 },
    }));
    api.post.mockImplementation(async (url, body) => ({
        data:
            url === '/vocabulary/practice/start'
                ? { attemptId: 'practice-attempt', exercises: practice }
                : url === '/vocabulary/practice/check'
                  ? { answer: body.answer, correct: true, correctAnswer: 'alma' }
                  : /\/attempts(?:\?|$)/.test(url)
                    ? { attemptId: 'attempt', difficulty: 'EASY', exercises: questions }
                    : url.endsWith('/check')
                      ? { correct: true, feedbackMessage: 'Helyes válasz.' }
                      : lessonResult,
    }));
    assignmentApi.submitAssignment.mockResolvedValue({ data: {} });
    assignmentApi.saveDraft.mockImplementation(async (_, draft) => ({
        data: { revision: draft.revision + 1, timing: { finished: false } },
    }));
});
afterEach(() => {
    cleanup();
    vi.useRealTimers();
    vi.restoreAllMocks();
});

async function openLesson() {
    render(
        <MemoryRouter initialEntries={['/lesson/example']}>
            <Routes>
                <Route path="/lesson/:id" element={<LessonPlayer />} />
            </Routes>
        </MemoryRouter>
    );
    await screen.findByRole('textbox', { name: 'Válaszod' });
    await waitFor(() => expect(screen.getByRole('heading', { level: 1 })).toHaveFocus());
    api.post.mockClear();
}

async function openAssignment({ feedback = false, items = questions, dictionary = false, courseCode, courseId } = {}) {
    assignmentApi.getSession.mockResolvedValue({
        data: {
            sessionData: { exercises: items, classroomId: 'classroom', courseCode, courseId },
            assignmentDetails: { hasFeedback: feedback, allowRetries: false, test: true, allowDictionary: dictionary },
            revision: 0,
        },
    });
    await act(async () => {
        render(
            <MemoryRouter
                initialEntries={[
                    {
                        pathname: '/assignment/session/example/play',
                        state: {
                            sessionData: { exercises: items, classroomId: 'classroom' },
                            assignmentDetails: {
                                hasFeedback: feedback,
                                allowRetries: false,
                                test: true,
                                allowDictionary: dictionary,
                            },
                        },
                    },
                ]}
            >
                <Routes>
                    <Route path="/assignment/session/:sessionId/play" element={<AssignmentPlayer />} />
                </Routes>
            </MemoryRouter>
        );
    });
}

async function openPractice() {
    render(
        <MemoryRouter>
            <VocabularyPractice />
        </MemoryRouter>
    );
    await screen.findByRole('textbox', { name: 'Válaszod' });
}

it('shows credited personal XP and the daily budget separately from automatic rewards', async () => {
    api.post.mockImplementation(async (url, body) => ({
        data:
            url === '/vocabulary/practice/start'
                ? { attemptId: 'personal-round', exercises: [practice[0]] }
                : url === '/vocabulary/practice/check'
                  ? { answer: body.answer, correct: true, correctAnswer: 'alma' }
                  : {
                        correctCount: 1,
                        totalQuestions: 1,
                        earnedXp: 6,
                        newStreak: 1,
                        rewards: { automaticXp: 0, personalXp: 6, personalXpToday: 6, dailyPersonalXpLimit: 50 },
                    },
    }));
    await openPractice();
    typeAnswer('alma');
    activate('Ellenőrzés');
    await screen.findByRole('button', { name: 'Befejezés és mentés' });
    activate('Befejezés és mentés');
    await screen.findByRole('heading', { name: 'Dinamikus gyakorlás teljesítve!' });
    expect(screen.getByText('Automatikus jutalmazásból: +0 XP.')).toBeInTheDocument();
    expect(screen.getByText('Saját jelentésekből: +6 XP.')).toBeInTheDocument();
    expect(screen.getByText('Napi saját XP a kör lezárásakor: 6 / 50.')).toBeInTheDocument();
});

function typeAnswer(text) {
    const input = screen.getByRole('textbox', { name: 'Válaszod' });
    input.focus();
    fireEvent.change(input, { target: { value: text } });
    return input;
}

function activate(name) {
    const button = screen.getByRole('button', { name, exact: true });
    button.focus();
    fireEvent.click(button);
    return button;
}

describe('lesson focus and feedback', () => {
    it('uses the fixed lesson course for a foreign span and auto-adds only its intact word', async () => {
        const content = {
            question: 'Fordítsd: Äpfel',
            questionLang: 'hu-HU',
            answerLang: 'hu',
            questionParts: [
                { text: 'Fordítsd: ', lang: 'hu-HU' },
                { text: 'Äpfel', lang: 'de' },
            ],
        };
        api.post.mockResolvedValueOnce({
            data: {
                attemptId: 'german-attempt',
                courseId: 'course-de',
                courseCode: 'de',
                exercises: [{ ...questions[0], content }],
            },
        });
        await openLesson();
        expect(screen.getByRole('button', { name: 'Äpfel' })).toHaveAttribute('lang', 'de');
        typeAnswer('almák');
        activate('Ellenőrzés');
        await screen.findByText('Helyes válasz.');
        expect(api.post).toHaveBeenCalledWith('/vocabulary/known-batch', { words: ['äpfel'], courseId: 'course-de' });
    });

    it('collects an unopened target word when the first correct answer comes on the retry', async () => {
        const content = { question: 'Äpfel', questionLang: 'de', answerLang: 'hu' };
        api.post.mockResolvedValueOnce({
            data: {
                attemptId: 'retry-attempt',
                courseId: 'course-de',
                courseCode: 'de',
                exercises: [{ ...questions[0], content }],
            },
        });
        await openLesson();
        api.post.mockResolvedValueOnce({ data: { correct: false, feedbackMessage: 'Hibás válasz.' } });
        const batches = () => api.post.mock.calls.filter(([url]) => url === '/vocabulary/known-batch');
        typeAnswer('körték');
        activate('Ellenőrzés');
        await screen.findByText('Hibás válasz.');
        expect(batches()).toHaveLength(0);
        activate('Tovább');
        expect(screen.getByRole('button', { name: 'Äpfel' })).toBeInTheDocument();
        typeAnswer('almák');
        activate('Ellenőrzés');
        await screen.findByText('Helyes válasz.');
        expect(batches()).toEqual([['/vocabulary/known-batch', { words: ['äpfel'], courseId: 'course-de' }]]);
    });

    it('recomputes auto-add candidates for consecutive exercises with identical wording', async () => {
        const content = { question: 'Äpfel', questionLang: 'de', answerLang: 'hu' };
        api.post.mockResolvedValueOnce({
            data: {
                attemptId: 'german-attempt',
                courseId: 'course-de',
                courseCode: 'de',
                exercises: questions.map(question => ({ ...question, content })),
            },
        });
        await openLesson();
        typeAnswer('almák');
        activate('Ellenőrzés');
        await screen.findByText('Helyes válasz.');
        activate('Tovább');
        typeAnswer('almák');
        activate('Ellenőrzés');
        await screen.findByRole('button', { name: 'Befejezés és Értékelés' });
        const batches = api.post.mock.calls.filter(([url]) => url === '/vocabulary/known-batch');
        expect(batches).toHaveLength(2);
        for (const [, body] of batches) expect(body).toEqual({ words: ['äpfel'], courseId: 'course-de' });
    });

    it('gets the translation task name from the declared languages for a new language', async () => {
        api.post.mockResolvedValueOnce({
            data: {
                attemptId: 'italian-attempt',
                courseId: 'course-it',
                courseCode: 'it',
                exercises: [{ ...questions[0], content: { question: 'Mela', questionLang: 'it', answerLang: 'hu' } }],
            },
        });
        await openLesson();
        expect(screen.getByRole('heading', { level: 1 })).toHaveTextContent('Fordítás (Olasz ➔ Magyar)');
        expect(screen.getByRole('button', { name: 'Mela' })).toHaveAttribute('lang', 'it');
    });

    it.each([false, true])(
        'offers replay only for ordinary practice after a failed result (challenge=%s)',
        async challenge => {
            api.post.mockImplementation(async url => ({
                data: /\/attempts(?:\?|$)/.test(url)
                    ? { attemptId: 'one-attempt', exercises: [questions[0]], difficulty: 'EASY' }
                    : url.endsWith('/check')
                      ? { correct: true, feedbackMessage: 'Helyes válasz.' }
                      : { ...lessonResult, passed: false, xpEarned: 0, totalQuestionsCount: 1 },
            }));
            render(
                <MemoryRouter initialEntries={[`/lesson/example${challenge ? '?challengeId=duel' : ''}`]}>
                    <Routes>
                        <Route path="/lesson/:id" element={<LessonPlayer />} />
                        <Route path="/friends" element={<h1>Barátok</h1>} />
                    </Routes>
                </MemoryRouter>
            );
            await screen.findByRole('textbox', { name: 'Válaszod' });
            typeAnswer('apple');
            activate('Ellenőrzés');
            await screen.findByRole('button', { name: 'Befejezés és Értékelés' });
            activate('Befejezés és Értékelés');
            await screen.findByRole('heading', { name: 'Gyakorolj még egy kicsit!' });
            if (challenge) {
                expect(screen.queryByRole('button', { name: 'Újrapróbálom' })).not.toBeInTheDocument();
                activate('Visszatérés');
                expect(await screen.findByRole('heading', { name: 'Barátok' })).toBeInTheDocument();
            } else expect(screen.getByRole('button', { name: 'Újrapróbálom' })).toBeInTheDocument();
        }
    );
    it('automatically grades a failed matching exercise and offers the standard red continuation', async () => {
        const board = {
            wordLang: 'en',
            words: [
                { id: 'a', text: 'apple' },
                { id: 'b', text: 'pear' },
                { id: 'c', text: 'plum' },
                { id: 'd', text: 'grape' },
            ],
            meanings: [
                { id: 'A', text: 'alma' },
                { id: 'B', text: 'körte' },
                { id: 'C', text: 'szilva' },
                { id: 'D', text: 'szőlő' },
            ],
        };
        const exercise = {
            exerciseId: 'pairs',
            type: 'WORD_MATCHING',
            content: { question: 'Párosítsd a szavakat!', matching: board },
        };
        api.post.mockResolvedValueOnce({
            data: {
                attemptId: 'pair-attempt',
                exercises: [exercise, questions[0]],
                matching: {
                    pairs: {
                        progress: { revision: 2, pairs: { a: 'A', b: 'B' }, rejected: [] },
                        finished: false,
                        errorsAllowed: 0,
                    },
                },
            },
        });
        render(
            <MemoryRouter initialEntries={['/lesson/example']}>
                <Routes>
                    <Route path="/lesson/:id" element={<LessonPlayer />} />
                </Routes>
            </MemoryRouter>
        );
        fireEvent.click(await screen.findByRole('button', { name: 'plum' }));
        api.post.mockResolvedValueOnce({
            data: {
                progress: { revision: 3, pairs: { a: 'A', b: 'B' }, activeWord: 'c', rejected: ['D'], misses: 1 },
                finished: true,
                correct: false,
                errorsAllowed: 0,
            },
        });
        fireEvent.click(screen.getByRole('button', { name: 'szőlő' }));
        expect(await screen.findByText(/Helytelen! Semmi baj, menjünk tovább/)).toBeInTheDocument();
        expect(screen.queryByText(/Elfogyott a hibakeret/)).not.toBeInTheDocument();
        const next = screen.getByRole('button', { name: 'Tovább' });
        expect(next).toBeEnabled();
        expect(next).toHaveClass('btn-danger');
        fireEvent.click(next);
        expect(await screen.findByRole('textbox', { name: 'Válaszod' })).toBeInTheDocument();
        expect(api.post.mock.calls.map(([url]) => url)).toEqual([
            '/lessons/example/attempts',
            '/lessons/example/attempts/pair-attempt/exercises/pairs/match',
        ]);
    });

    it.each([
        ['Mother', 'mother'],
        ['ÁR-TŰRŐ,   TÜKÖRFÚRÓGÉP!', 'ártűrő tükörfúrógép'],
    ])('checks %s locally using the server comparison form', async (option, canonical) => {
        const normalizedAnswerHash = CryptoJS.SHA256(
            canonical + import.meta.env.VITE_APP_SECURITY_EXERCISE_SALT
        ).toString(CryptoJS.enc.Hex);
        api.post.mockResolvedValueOnce({
            data: {
                attemptId: 'practice-choice',
                exercises: [
                    {
                        exerciseId: 'choice',
                        type: 'MULTIPLE_CHOICE',
                        normalizedAnswerHash,
                        content: {
                            question: 'Anya',
                            questionLang: 'hu',
                            answerLang: 'en',
                            options: [option, 'Father'],
                        },
                    },
                ],
            },
        });
        render(
            <MemoryRouter initialEntries={['/lesson/example']}>
                <Routes>
                    <Route path="/lesson/:id" element={<LessonPlayer />} />
                </Routes>
            </MemoryRouter>
        );
        fireEvent.click(await screen.findByRole('radio', { name: option.replace(/ +/g, ' ') }));
        api.post.mockClear();
        activate('Ellenőrzés');
        await waitFor(() => expect(screen.getByRole('status')).toHaveTextContent('Tökéletes!'));
        expect(api.post).not.toHaveBeenCalled();
    });
    it.each([
        ['Cafe\u0301', 'normalizedAnswerHash'],
        ['Mother', 'answerHash'],
    ])('uses server feedback for %s when the local comparison is unavailable', async (option, hashField) => {
        api.post.mockResolvedValueOnce({
            data: {
                attemptId: 'practice-choice',
                exercises: [
                    {
                        exerciseId: 'choice',
                        type: 'MULTIPLE_CHOICE',
                        [hashField]: 'unused',
                        content: { question: 'Válassz!', options: [option, 'Father'] },
                    },
                ],
            },
        });
        render(
            <MemoryRouter initialEntries={['/lesson/example']}>
                <Routes>
                    <Route path="/lesson/:id" element={<LessonPlayer />} />
                </Routes>
            </MemoryRouter>
        );
        fireEvent.click(await screen.findByRole('radio', { name: option }));
        api.post.mockResolvedValueOnce({ data: { correct: true, feedbackMessage: 'Helyes válasz!' } });
        activate('Ellenőrzés');
        await waitFor(() => expect(screen.getByRole('status')).toHaveTextContent('Helyes válasz!'));
        expect(api.post).toHaveBeenCalledWith('/lessons/example/attempts/practice-choice/exercises/choice/check', {
            answer: option,
        });
    });
    it('checks a selected image on the server for an ordinary lesson', async () => {
        const imageOptions = [1, 2, 3, 4].map(number => ({
            id: String(number),
            url: `/images/${number}.png`,
            alt: `${number}. képleírás`,
        }));
        api.post.mockResolvedValueOnce({
            data: {
                attemptId: 'image-attempt',
                exercises: [
                    {
                        exerciseId: 'image',
                        type: 'IMAGE_SELECT',
                        content: { question: 'Melyik képen van alma?', questionLang: 'hu', imageOptions },
                    },
                ],
            },
        });
        render(
            <MemoryRouter initialEntries={['/lesson/example']}>
                <Routes>
                    <Route path="/lesson/:id" element={<LessonPlayer />} />
                </Routes>
            </MemoryRouter>
        );
        fireEvent.click(await screen.findByRole('radio', { name: /2\. képleírás/ }));
        api.post.mockResolvedValueOnce({ data: { correct: true, feedbackMessage: 'Helyes válasz!' } });
        activate('Ellenőrzés');
        await waitFor(() => expect(screen.getByRole('status')).toHaveTextContent('Helyes válasz!'));
        expect(api.post).toHaveBeenCalledWith('/lessons/example/attempts/image-attempt/exercises/image/check', {
            answer: '2',
        });
    });
    it('checks challenge choices on the server even if a client hash suggests success', async () => {
        const normalizedAnswerHash = CryptoJS.SHA256(
            `mother${import.meta.env.VITE_APP_SECURITY_EXERCISE_SALT}`
        ).toString(CryptoJS.enc.Hex);
        api.post.mockResolvedValueOnce({
            data: {
                attemptId: 'duel-choice',
                exercises: [
                    {
                        exerciseId: 'choice',
                        type: 'MULTIPLE_CHOICE',
                        normalizedAnswerHash,
                        content: {
                            question: 'Anya',
                            questionLang: 'hu',
                            answerLang: 'en',
                            options: ['Mother', 'Father'],
                        },
                    },
                ],
            },
        });
        render(
            <MemoryRouter initialEntries={['/lesson/example?challengeId=duel']}>
                <Routes>
                    <Route path="/lesson/:id" element={<LessonPlayer />} />
                </Routes>
            </MemoryRouter>
        );
        fireEvent.click(await screen.findByRole('radio', { name: 'Mother' }));
        api.post.mockClear();
        api.post.mockResolvedValueOnce({
            data: { correct: false, almostCorrect: false, feedbackMessage: 'A szerver szerint helytelen.' },
        });
        activate('Ellenőrzés');
        await waitFor(() => expect(screen.getByRole('status')).toHaveTextContent('A szerver szerint helytelen.'));
        expect(api.post).toHaveBeenCalledWith('/lessons/example/attempts/duel-choice/exercises/choice/check', {
            answer: 'Mother',
        });
        expect(screen.queryByText(/Tökéletes!/)).not.toBeInTheDocument();
    });

    it('resumes a challenge timer from the original server allocation without trusting the local clock', async () => {
        api.post.mockResolvedValueOnce({
            data: {
                attemptId: 'same-attempt',
                difficulty: 'EASY',
                exercises: questions,
                startedAt: '2026-11-02T12:00:00Z',
                serverNow: '2026-11-02T12:02:05Z',
            },
        });
        vi.useFakeTimers();
        await act(async () => {
            render(
                <MemoryRouter initialEntries={['/lesson/example?challengeId=duel']}>
                    <Routes>
                        <Route path="/lesson/:id" element={<LessonPlayer />} />
                    </Routes>
                </MemoryRouter>
            );
        });
        expect(screen.getByRole('textbox', { name: 'Válaszod' })).toBeInTheDocument();
        const clock = screen.getByRole('button', { name: 'Eltelt idő lekérése' });
        expect(clock).toHaveTextContent('02:05');
        expect(document.getElementById(clock.getAttribute('aria-controls'))).toBeEmptyDOMElement();
        const challengeInfo = screen.getByText('Kihívás mód').closest('details');
        expect(challengeInfo).not.toHaveAttribute('open');
        expect(challengeInfo).toHaveTextContent('A szünet és az offline idő is beleszámít');
        expect(api.post).toHaveBeenCalledWith('/lessons/example/attempts?challengeId=duel');
        act(() => vi.advanceTimersByTime(3000));
        expect(clock).toHaveTextContent('02:08');
        expect(clock).toHaveAccessibleName('Eltelt idő lekérése');
        expect(document.getElementById(clock.getAttribute('aria-controls'))).toBeEmptyDOMElement();
    });
    it('resumes an ordinary lesson timer from the server allocation', async () => {
        api.post.mockResolvedValueOnce({
            data: {
                attemptId: 'ordinary-attempt',
                difficulty: 'EASY',
                exercises: questions,
                startedAt: '2026-11-02T12:00:00Z',
                serverNow: '2026-11-02T12:02:05Z',
            },
        });
        vi.useFakeTimers();
        await act(async () => {
            render(
                <MemoryRouter initialEntries={['/lesson/example']}>
                    <Routes>
                        <Route path="/lesson/:id" element={<LessonPlayer />} />
                    </Routes>
                </MemoryRouter>
            );
        });
        const clock = screen.getByRole('button', { name: 'Eltelt idő lekérése' });
        expect(clock).toHaveTextContent('02:05');
        act(() => vi.advanceTimersByTime(3000));
        expect(clock).toHaveTextContent('02:08');
        expect(api.post).toHaveBeenCalledWith('/lessons/example/attempts');
    });
    it('explains a server-rejected expired challenge on the loading screen', async () => {
        api.post.mockRejectedValueOnce({
            response: { status: 409, data: { message: 'A kihívás lejárt. Új eredmény már nem adható be.' } },
        });
        render(
            <MemoryRouter initialEntries={['/lesson/example?challengeId=expired']}>
                <Routes>
                    <Route path="/lesson/:id" element={<LessonPlayer />} />
                </Routes>
            </MemoryRouter>
        );
        expect(await screen.findByText(/A kihívás lejárt/)).toBeInTheDocument();
        expect(screen.queryByRole('textbox', { name: 'Válaszod' })).not.toBeInTheDocument();
    });

    it('starts a server-owned replay at the explicitly chosen level', async () => {
        render(
            <MemoryRouter initialEntries={['/lesson/example?difficulty=MEDIUM']}>
                <Routes>
                    <Route path="/lesson/:id" element={<LessonPlayer />} />
                </Routes>
            </MemoryRouter>
        );
        await screen.findByRole('textbox', { name: 'Válaszod' });
        expect(api.post).toHaveBeenCalledWith('/lessons/example/attempts?difficulty=MEDIUM');
    });
    it('focuses the Hungarian task type before a separately focusable foreign question', async () => {
        api.post.mockResolvedValueOnce({
            data: {
                attemptId: 'attempt',
                exercises: [
                    {
                        exerciseId: 'choice',
                        type: 'MULTIPLE_CHOICE',
                        content: {
                            question: 'What color is a ripe banana?',
                            questionLang: 'en',
                            answerLang: 'en',
                            options: ['Yellow', 'Red'],
                        },
                    },
                ],
            },
        });
        render(
            <MemoryRouter initialEntries={['/lesson/example']}>
                <Routes>
                    <Route path="/lesson/:id" element={<LessonPlayer />} />
                </Routes>
            </MemoryRouter>
        );
        const heading = await screen.findByRole('heading', { level: 1, name: /^Válaszd ki a helyes opciót/ });
        expect(heading).toHaveTextContent(/^Válaszd ki a helyes opciót\. 1\. feladat, összesen 1\./);
        await waitFor(() => expect(heading).toHaveFocus());
        expect(heading).toHaveAttribute('lang', 'hu');
        const question = screen.getByRole('heading', { level: 2 });
        expect(question).toHaveAttribute('lang', 'en');
        expect(question).toHaveAttribute('tabindex', '0');
        expect(question).toHaveTextContent('What');
        question.focus();
        expect(question).toHaveFocus();
        expect(heading).not.toHaveAttribute('aria-describedby');
    });
    it('keeps the edit value and focus stable while the elapsed timer updates', async () => {
        await openLesson();
        const input = typeAnswer('I like apples.');
        vi.useFakeTimers();
        act(() => vi.advanceTimersByTime(5000));
        expect(input).toHaveFocus();
        expect(input).toHaveValue('I like apples.');
        expect(screen.queryByRole('status')).not.toBeInTheDocument();
        expect(screen.getByRole('button', { name: 'Eltelt idő lekérése' })).toBeInTheDocument();
        expect(api.post).not.toHaveBeenCalled();
    });
    it('renders explicit bilingual hint segments in the lesson', async () => {
        api.post.mockResolvedValueOnce({
            data: {
                attemptId: 'attempt',
                exercises: [
                    {
                        ...questions[0],
                        content: {
                            ...questions[0].content,
                            hint: 'alma = apple',
                            hintDirection: 'hu-to-target',
                            hintParts: [
                                { text: 'alma = ', lang: 'hu' },
                                { text: 'apple', lang: 'en' },
                            ],
                        },
                    },
                ],
            },
        });
        await openLesson();
        const instruction = screen.getByRole('heading', { level: 1 });
        await waitFor(() => expect(instruction).toHaveFocus());
        const question = screen.getByRole('heading', { level: 2, name: 'Fordítsd le: alma' });
        expect(question).toHaveAttribute('tabindex', '0');
        expect(instruction).toHaveAccessibleName(/^Fordítás.*1\. feladat, összesen 1\./);
        const hint = screen.getByRole('note', { name: 'Tipp a fordításhoz' });
        expect(hint).toHaveAttribute('tabindex', '0');
        expect(hint).toHaveAccessibleDescription(/alma\s*=\s*apple/);
        const answer = screen.getByRole('textbox', { name: 'Válaszod' });
        expect(answer).toHaveAttribute('lang', 'en');
        expect(screen.getByText('Válaszod', { exact: true })).toHaveAttribute('lang', 'hu');
        expect(answer).not.toHaveAttribute('placeholder');
        expect(screen.getByText('apple')).toHaveAttribute('lang', 'en');
        expect(screen.getByText('alma =')).toHaveAttribute('lang', 'hu');
    });
    it('retains question segments and answer languages in the final mistake review', async () => {
        const question = "How do you say 'Anya'?";
        api.post.mockResolvedValueOnce({
            data: {
                attemptId: 'attempt',
                exercises: [
                    {
                        exerciseId: 'mixed',
                        type: 'TRANSLATION',
                        content: {
                            question,
                            questionLang: 'en',
                            answerLang: 'en',
                            questionParts: [
                                { text: 'How do you say ', lang: 'en' },
                                { text: "'Anya'", lang: 'hu' },
                                { text: '?', lang: 'en' },
                            ],
                        },
                    },
                ],
            },
        });
        api.post.mockImplementation(async (url, payload) => ({
            data: url.endsWith('/check')
                ? {
                      correct: payload.answer === 'Mother',
                      feedbackMessage: payload.answer === 'Mother' ? 'Helyes válasz.' : 'Helytelen válasz.',
                  }
                : {
                      ...lessonResult,
                      passed: false,
                      correctAnswersCount: 0,
                      totalQuestionsCount: 1,
                      mistakes: [
                          { exerciseId: 'mixed', question, submittedAnswer: 'Father', correctAnswer: 'Mother' },
                          { exerciseId: 'mixed', question, submittedAnswer: '', correctAnswer: 'Mother' },
                      ],
                  },
        }));
        await openLesson();
        typeAnswer('Father');
        activate('Ellenőrzés');
        await screen.findByRole('button', { name: 'Tovább' });
        activate('Tovább');
        typeAnswer('Mother');
        activate('Ellenőrzés');
        await screen.findByRole('button', { name: 'Befejezés és Értékelés' });
        activate('Befejezés és Értékelés');
        const resultHeading = await screen.findByRole('heading', { name: 'Gyakorolj még egy kicsit!' });
        await waitFor(() => expect(resultHeading).toHaveFocus());
        screen.getAllByText("'Anya'").forEach(part => expect(part).toHaveAttribute('lang', 'hu'));
        expect(screen.getByText('Father')).toHaveAttribute('lang', 'en');
        screen.getAllByText('Mother').forEach(answer => expect(answer).toHaveAttribute('lang', 'en'));
        expect(screen.getByText('(Üresen hagyva)')).toHaveAttribute('lang', 'hu');
    });
    it.each([true, false])('celebrates topic mastery only when newly earned (%s)', async masteryJustEarned => {
        api.post.mockResolvedValueOnce({
            data: { attemptId: 'mastery-attempt', exercises: [questions[0]], difficulty: 'EASY' },
        });
        await openLesson();
        typeAnswer('apple');
        activate('Ellenőrzés');
        await screen.findByRole('button', { name: 'Befejezés és Értékelés' });
        api.post.mockResolvedValueOnce({
            data: { ...lessonResult, lessonMastered: true, topicMastered: true, masteryJustEarned },
        });
        activate('Befejezés és Értékelés');
        await screen.findByRole('heading', { name: 'Sikeres Lecke!' });
        expect(screen.queryAllByRole('heading', { name: 'Témakörmastery teljesítve!' })).toHaveLength(
            masteryJustEarned ? 1 : 0
        );
        expect(screen.queryByText('Leckemastery teljesítve!')).not.toBeInTheDocument();
    });

    it('keeps feedback focus, then focuses each new question and the result', async () => {
        await openLesson();
        expect(screen.getByRole('heading', { level: 1 })).toHaveFocus();
        expect(screen.getByRole('progressbar', { name: 'Lecke előrehaladása' })).toHaveAttribute('aria-valuenow', '0');
        typeAnswer('apple');
        const action = activate('Ellenőrzés');
        await waitFor(() => expect(screen.getByRole('status')).toHaveTextContent('Helyes válasz.'));
        expect(action).toHaveFocus();
        expect(screen.getByRole('textbox')).toBeDisabled();
        activate('Tovább');
        expect(screen.getByRole('heading', { level: 1 })).toHaveFocus();
        expect(screen.getByText('Fordítsd le: körte')).toBeInTheDocument();
        expect(screen.getByRole('textbox')).toHaveValue('');
        typeAnswer('pear');
        activate('Ellenőrzés');
        await screen.findByRole('button', { name: 'Befejezés és Értékelés' });
        activate('Befejezés és Értékelés');
        const result = await screen.findByRole('heading', { name: 'Sikeres Lecke!' });
        await waitFor(() => expect(result).toHaveFocus());
        await waitFor(() => expect(auth.updateProfile).toHaveBeenCalledWith({ xp: 20, streak: 1 }));
        expect(screen.getByText('2 próbálkozásból 2 helyes válasz')).toBeInTheDocument();
    });

    it('keeps focus and prevents duplicate requests while checking', async () => {
        await openLesson();
        let finish;
        api.post.mockReturnValueOnce(
            new Promise(resolve => {
                finish = resolve;
            })
        );
        typeAnswer('apple');
        const action = activate('Ellenőrzés');
        expect(action).toHaveFocus();
        expect(action).toHaveAttribute('aria-disabled', 'true');
        expect(screen.getByRole('textbox')).toBeDisabled();
        fireEvent.click(action);
        expect(api.post).toHaveBeenCalledTimes(1);
        await act(async () => finish({ data: { almostCorrect: true, feedbackMessage: 'Javítsd a gépelést.' } }));
        expect(screen.getByRole('status')).toHaveTextContent('Javítsd a gépelést.');
        expect(screen.getByRole('textbox')).toBeEnabled();
        expect(action).toHaveFocus();
    });

    it('keeps the answer and current question after a check failure', async () => {
        vi.spyOn(console, 'error').mockImplementation(() => {});
        await openLesson();
        api.post.mockRejectedValueOnce(new Error('offline'));
        typeAnswer('apple');
        activate('Ellenőrzés');
        await waitFor(() => expect(screen.getByRole('alert')).toHaveTextContent('A válaszod megmaradt'));
        expect(screen.getByRole('textbox')).toHaveValue('apple');
        expect(screen.getByRole('textbox')).toBeEnabled();
        expect(screen.getByText('Fordítsd le: alma')).toBeInTheDocument();
    });

    it('offers retry with the same collected answers after a save failure', async () => {
        vi.spyOn(console, 'error').mockImplementation(() => {});
        api.post.mockResolvedValueOnce({ data: { attemptId: 'attempt', exercises: [questions[0]] } });
        await openLesson();
        typeAnswer('apple');
        activate('Ellenőrzés');
        await screen.findByRole('button', { name: 'Befejezés és Értékelés' });
        api.post.mockRejectedValueOnce(new Error('offline'));
        activate('Befejezés és Értékelés');
        const errorHeading = await screen.findByRole('heading', { name: 'Nem sikerült beküldeni a válaszokat.' });
        await waitFor(() => expect(errorHeading).toHaveFocus());
        activate('Mentés újrapróbálása');
        await screen.findByRole('heading', { name: 'Sikeres Lecke!' });
        const submissions = api.post.mock.calls.filter(([url]) => url.endsWith('/submit'));
        expect(submissions).toHaveLength(2);
        expect(submissions[1][1].answers).toEqual(submissions[0][1].answers);
    });
});

describe('assignment flow', () => {
    it.each([
        ['de', 'Äpfel', 'äpfel'],
        ['fr', 'Été', 'été'],
        ['es', 'Niño', 'niño'],
    ])('opens the %s course dictionary with the intact accented word', async (code, word, key) => {
        await openAssignment({
            dictionary: true,
            courseCode: code,
            courseId: `course-${code}`,
            items: [{ ...questions[0], content: { question: word, questionLang: code, answerLang: 'hu' } }],
        });
        api.post.mockResolvedValueOnce({ data: { translation: 'jelentés', srsLevel: 1 } });
        fireEvent.click(screen.getByRole('button', { name: word }));
        const dialog = await screen.findByRole('dialog');
        await waitFor(() => expect(dialog).toHaveTextContent('jelentés'));
        expect(api.post).toHaveBeenCalledWith(
            '/vocabulary/lookup',
            { word: key, source: 'LESSON', courseId: `course-${code}` },
            expect.objectContaining({ signal: expect.any(AbortSignal), courseId: `course-${code}` })
        );
    });

    it.each([true, false])(
        'respects teacher policy for a foreign span inside a Hungarian question: %s',
        async dictionary => {
            await openAssignment({
                dictionary,
                courseCode: 'de',
                courseId: 'course-de',
                items: [
                    {
                        ...questions[0],
                        content: {
                            question: 'Fordítsd: Äpfel',
                            questionLang: 'hu',
                            answerLang: 'hu',
                            questionParts: [
                                { text: 'Fordítsd: ', lang: 'hu' },
                                { text: 'Äpfel', lang: 'de-DE' },
                            ],
                        },
                    },
                ],
            });
            expect(screen.getByRole('heading', { level: 2 })).toHaveTextContent('Fordítsd: Äpfel');
            if (dictionary) expect(screen.getByRole('button', { name: 'Äpfel' })).toHaveAttribute('lang', 'de-DE');
            else expect(screen.queryByRole('button', { name: 'Äpfel' })).not.toBeInTheDocument();
            expect(api.post).not.toHaveBeenCalled();
        }
    );

    it('keeps a foreign question plain when the teacher disables the dictionary', async () => {
        await openAssignment({
            courseCode: 'de',
            courseId: 'course-de',
            items: [
                {
                    ...questions[0],
                    content: {
                        question: 'Äpfel',
                        questionLang: 'de',
                        answerLang: 'hu',
                    },
                },
            ],
        });
        expect(screen.getByRole('heading', { level: 2 })).toHaveTextContent('Äpfel');
        expect(screen.queryByRole('button', { name: 'Äpfel' })).not.toBeInTheDocument();
        expect(api.post).not.toHaveBeenCalled();
    });

    it('preserves the original question and its language spans without stripping an English prefix', async () => {
        await openAssignment({
            dictionary: true,
            courseCode: 'de',
            courseId: 'course-de',
            items: [
                {
                    ...questions[0],
                    content: {
                        question: 'Translate: Äpfel',
                        questionLang: 'en',
                        answerLang: 'hu',
                        questionParts: [
                            { text: 'Translate: ', lang: 'en' },
                            { text: 'Äpfel', lang: 'de' },
                        ],
                    },
                },
            ],
        });
        expect(screen.getByRole('heading', { level: 2 })).toHaveTextContent('Translate: Äpfel');
        expect(screen.getByRole('button', { name: 'Äpfel' })).toHaveAttribute('lang', 'de');
        expect(screen.queryByRole('button', { name: 'Translate' })).not.toBeInTheDocument();
    });

    it.each([true, false])('respects teacher dictionary policy for bilingual hints: %s', async dictionary => {
        await openAssignment({
            dictionary,
            items: [
                {
                    ...questions[0],
                    content: {
                        ...questions[0].content,
                        hint: 'alma = apple',
                        hintDirection: 'hu-to-target',
                        hintParts: [
                            { text: 'alma = ', lang: 'hu' },
                            { text: 'apple', lang: 'en' },
                        ],
                    },
                },
            ],
        });
        if (dictionary) expect(screen.getByText('apple')).toHaveAttribute('lang', 'en');
        else expect(screen.queryByText('apple')).not.toBeInTheDocument();
    });
    it('focuses the next question and summary without revealing test feedback', async () => {
        await openAssignment();
        expect(screen.getByRole('heading', { level: 1 })).toHaveFocus();
        expect(screen.getByRole('progressbar', { name: 'Feladatsor előrehaladása' })).toBeInTheDocument();
        typeAnswer('apple');
        activate('Tovább');
        expect(screen.getByRole('heading', { level: 1 })).toHaveFocus();
        expect(screen.getByText('Fordítsd le: körte')).toBeInTheDocument();
        expect(screen.queryByText('Helyes válasz.')).not.toBeInTheDocument();
        typeAnswer('pear');
        activate('Válaszok áttekintése');
        expect(assignmentApi.submitAssignment).not.toHaveBeenCalled();
        activate('Végleges beadás');
        const summary = await screen.findByRole('heading', { name: 'Sikeres Beküldés!' });
        expect(summary).toHaveFocus();
        expect(api.post).not.toHaveBeenCalled();
        expect(assignmentApi.submitAssignment.mock.calls[0][1].map(item => item.answer)).toEqual(['apple', 'pear']);
    });

    it('announces practice feedback without moving focus', async () => {
        await openAssignment({ feedback: true });
        typeAnswer('apple');
        const action = activate('Ellenőrzés');
        await waitFor(() => expect(screen.getByText('Helyes válasz.').closest('[role="status"]')).toBeInTheDocument());
        expect(action).toHaveFocus();
        activate('Tovább');
        expect(screen.getByRole('heading', { level: 1 })).toHaveFocus();
    });

    it('retries a failed submission without losing or duplicating answers', async () => {
        vi.spyOn(console, 'error').mockImplementation(() => {});
        assignmentApi.submitAssignment.mockRejectedValueOnce(new Error('offline'));
        await openAssignment({ items: [questions[0]] });
        typeAnswer('apple');
        activate('Válaszok áttekintése');
        activate('Végleges beadás');
        const retry = await screen.findByRole('button', { name: 'Beadás újrapróbálása' });
        expect(retry).toHaveFocus();
        activate('Beadás újrapróbálása');
        await screen.findByRole('heading', { name: 'Sikeres Beküldés!' });
        expect(assignmentApi.submitAssignment).toHaveBeenCalledTimes(2);
        expect(assignmentApi.submitAssignment.mock.calls[1][1]).toEqual(
            assignmentApi.submitAssignment.mock.calls[0][1]
        );
    });
});

describe('self-paced vocabulary practice', () => {
    it.each(['en', 'de', 'es'])(
        'separates Hungarian instructions from a directly focusable %s question word',
        async lang => {
            api.post.mockResolvedValueOnce({
                data: {
                    attemptId: 'practice-attempt',
                    exercises: [
                        {
                            exerciseId: 'mixed',
                            type: 'TRANSLATION',
                            question: 'Fordítsd le magyarra: say',
                            questionLang: 'hu',
                            answerLang: 'hu',
                            questionParts: [
                                { text: 'Fordítsd le magyarra: ', lang: 'hu' },
                                { text: 'say', lang },
                            ],
                        },
                    ],
                },
            });
            await openPractice();
            const instruction = screen.getByRole('heading', { level: 1 });
            await waitFor(() => expect(instruction).toHaveFocus());
            expect(instruction).toHaveAttribute('lang', 'hu');
            expect(instruction).toHaveAccessibleName(/^Fordítsd le magyarra\./);
            expect(instruction).not.toHaveTextContent('say');
            const question = screen.getByRole('heading', { level: 2, name: /^Fordítsd le magyarra:\s*say$/ });
            const word = screen.getByText('say');
            expect(question).toContainElement(word);
            expect(word).toHaveAttribute('lang', lang);
            expect(word).toHaveAttribute('tabindex', '0');
            word.focus();
            expect(word).toHaveFocus();
            const answer = screen.getByRole('textbox', { name: 'Válaszod' });
            expect(word.compareDocumentPosition(answer) & Node.DOCUMENT_POSITION_FOLLOWING).toBeTruthy();
            expect(answer).toHaveAttribute('lang', 'hu');
            expect(api.post).toHaveBeenCalledTimes(1);
        }
    );

    it('retains feedback until Next is chosen, then focuses the new question', async () => {
        await openPractice();
        expect(screen.getByRole('progressbar', { name: 'Szókincsgyakorlás előrehaladása' })).toBeInTheDocument();
        const input = typeAnswer('alma');
        fireEvent.keyDown(input, { key: 'Enter' });
        expect(await screen.findByRole('status')).toHaveTextContent('Tökéletes!');
        expect(screen.getByRole('button', { name: 'Következő feladat' })).toHaveFocus();
        vi.useFakeTimers();
        act(() => vi.advanceTimersByTime(10_000));
        expect(screen.getByRole('textbox')).toHaveValue('alma');
        expect(api.post.mock.calls.filter(([url]) => url === '/vocabulary/practice/submit')).toHaveLength(0);
        vi.useRealTimers();
        activate('Következő feladat');
        expect(screen.getByRole('heading', { level: 1 })).toHaveFocus();
        expect(screen.getByRole('textbox')).toHaveValue('');
        expect(screen.getByRole('heading', { level: 1 })).toHaveAccessibleName(
            /^Fordítás\. 2\. feladat, összesen 2\..*pear/
        );
        expect(screen.getByText('2. feladat, összesen 2.', { exact: true })).toHaveAttribute('lang', 'hu');
    });

    it('keeps feedback and retries failed saving without recording another answer', async () => {
        vi.spyOn(console, 'error').mockImplementation(() => {});
        api.post.mockResolvedValueOnce({ data: { attemptId: 'practice-attempt', exercises: [practice[0]] } });
        await openPractice();
        typeAnswer('alma');
        activate('Ellenőrzés');
        expect(api.post.mock.calls.filter(([url]) => url === '/vocabulary/practice/submit')).toHaveLength(0);
        await screen.findByRole('button', { name: 'Befejezés és mentés' });
        api.post
            .mockRejectedValueOnce(new Error('offline'))
            .mockResolvedValueOnce({ data: { correctCount: 1, totalQuestions: 1, earnedXp: 10, newStreak: 1 } });
        activate('Befejezés és mentés');
        await waitFor(() => expect(screen.getByRole('alert')).toHaveTextContent('A válaszaid megmaradtak'));
        expect(await screen.findByRole('status')).toHaveTextContent('Tökéletes!');
        activate('Mentés újrapróbálása');
        const result = await screen.findByRole('heading', { name: 'Dinamikus gyakorlás teljesítve!' });
        await waitFor(() => expect(result).toHaveFocus());
        expect(screen.getByText('1 feladatból 1 helyes válasz')).toBeInTheDocument();
        const submissions = api.post.mock.calls.filter(([url]) => url === '/vocabulary/practice/submit');
        expect(submissions).toHaveLength(2);
        expect(submissions[1][1]).toMatchObject({
            attemptId: 'practice-attempt',
            results: [{ exerciseId: 'one', answer: 'alma' }],
        });
    });

    it('uses the server verdict instead of the locally available answer text', async () => {
        await openPractice();
        api.post.mockResolvedValueOnce({ data: { answer: 'alma', correct: false, correctAnswer: 'más jelentés' } });
        typeAnswer('alma');
        activate('Ellenőrzés');
        expect(await screen.findByText(/Helytelen!/)).toBeInTheDocument();
        expect(screen.getByText('más jelentés')).toHaveAttribute('lang', 'hu');
        expect(screen.queryByText(/Tökéletes!/)).not.toBeInTheDocument();
        const request = api.post.mock.calls.find(([url]) => url === '/vocabulary/practice/check');
        expect(request[1]).toEqual({ attemptId: 'practice-attempt', exerciseId: 'one', answer: 'alma' });
    });

    it('retains the answer and question when checking fails, then retries the check', async () => {
        vi.spyOn(console, 'error').mockImplementation(() => {});
        await openPractice();
        api.post.mockRejectedValueOnce(new Error('offline'));
        typeAnswer('alma');
        activate('Ellenőrzés');
        await waitFor(() => expect(screen.getByRole('alert')).toHaveTextContent('A válaszod megmaradt'));
        expect(screen.getByRole('textbox')).toHaveValue('alma');
        expect(screen.queryByText(/Tökéletes!/)).not.toBeInTheDocument();
        activate('Ellenőrzés');
        expect(await screen.findByRole('status')).toHaveTextContent('Tökéletes!');
        expect(api.post.mock.calls.filter(([url]) => url === '/vocabulary/practice/submit')).toHaveLength(0);
    });

    it('explains a server-side course change instead of offering an endless check retry', async () => {
        await openPractice();
        api.post.mockRejectedValueOnce({ response: { status: 409 } });
        typeAnswer('alma');
        activate('Ellenőrzés');
        const heading = await screen.findByRole('heading', {
            name: 'A kurzus megváltozott. Nyisd meg újra a gyakorlást.',
        });
        await waitFor(() => expect(heading).toHaveFocus());
        expect(screen.getByRole('button', { name: 'Vissza a Dashboardra' })).toBeInTheDocument();
    });
});
