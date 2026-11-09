import { act, cleanup, fireEvent, render, screen, waitFor } from '@testing-library/react';
import { createElement } from 'react';
import { MemoryRouter, Route, Routes } from 'react-router-dom';
import { afterEach, beforeEach, expect, it, vi } from 'vitest';
import LessonPlayer from '../../pages/LessonPlayer';
import AssignmentPlayer from '../../pages/AssignmentPlayer';
import VocabularyPractice from '../../pages/VocabularyPractice';
import FlashcardPractice from '../../pages/FlashcardPractice';
import api from '../../services/api';
import { assignmentApi } from '../../services/assignmentApi';

vi.mock('../../services/api', () => ({
    default: { get: vi.fn(), post: vi.fn() },
}));
vi.mock('../../services/assignmentApi', () => ({
    assignmentApi: {
        getSession: vi.fn(),
        saveDraft: vi.fn(),
        submitAssignment: vi.fn(),
    },
}));
const auth = vi.hoisted(() => ({
    user: { userId: 'learner', activeCourseId: 'course-en', activeCourseCode: 'en' },
    vocabularyMap: {},
    updateProfile: vi.fn(),
}));
vi.mock('../../context/AuthContext', () => ({ useAuth: () => auth }));
vi.mock('../../context/NotificationContext', () => ({
    useNotifications: () => ({ refreshNotifications: vi.fn() }),
}));

const exercises = ['one', 'two'].map(exerciseId => ({
    exerciseId,
    type: 'TRANSLATION',
    content: { question: exerciseId, questionLang: 'hu', answerLang: 'en' },
}));
const originalScroll = Object.getOwnPropertyDescriptor(HTMLElement.prototype, 'scrollIntoView');
let scrolled;

beforeEach(() => {
    vi.clearAllMocks();
    scrolled = [];
    Object.defineProperty(HTMLElement.prototype, 'scrollIntoView', {
        configurable: true,
        value(options) { scrolled.push({ element: this, options }); },
    });
    api.get.mockResolvedValue({
        data: { items: [
            { vocabularyId: 'one', word: 'apple', translation: 'alma' },
            { vocabularyId: 'two', word: 'pear', translation: 'körte' },
        ], nextCursor: null },
    });
    api.post.mockImplementation(async (url, body) => ({
        data: url === '/vocabulary/practice/start'
            ? { attemptId: 'practice', exercises: exercises.map(exercise => ({ ...exercise, ...exercise.content })) }
            : url === '/vocabulary/practice/check'
                ? { answer: body.answer, correct: true, correctAnswer: 'apple' }
                : url.endsWith('/check')
                    ? { correct: true, feedbackMessage: 'Helyes válasz.' }
                    : { attemptId: 'lesson', courseId: 'course-en', exercises },
    }));
    assignmentApi.getSession.mockResolvedValue({
        data: {
            sessionData: { exercises, courseId: 'course-en', courseCode: 'en' },
            assignmentDetails: { hasFeedback: false, test: true },
            revision: 0,
        },
    });
    assignmentApi.saveDraft.mockImplementation(async (_, draft) => ({
        data: { revision: draft.revision + 1, timing: { finished: false } },
    }));
});

it('keeps the flashcard header anchored after revealing and advancing a card', async () => {
    render(<MemoryRouter><FlashcardPractice /></MemoryRouter>);
    const reveal = await screen.findByRole('button', { name: 'Megnézem a választ' });
    const anchor = document.querySelector('.learning-player');
    await waitFor(() => expect(scrolled.at(-1)?.element).toBe(anchor));
    const initialScrolls = scrolled.length;

    fireEvent.click(reveal);
    const next = await screen.findByRole('button', { name: /^Következő kártya/ });
    expect(next).toHaveFocus();
    expect(scrolled).toHaveLength(initialScrolls);
    fireEvent.click(next);

    await waitFor(() => expect(scrolled).toHaveLength(initialScrolls + 1));
    expect(scrolled.at(-1)?.element).toBe(anchor);
    expect(screen.getByRole('heading', { level: 1 })).toHaveFocus();
    expect(screen.getByRole('button', { name: 'Megnézem a választ' })).toBeInTheDocument();
});

afterEach(() => {
    cleanup();
    if (originalScroll) Object.defineProperty(HTMLElement.prototype, 'scrollIntoView', originalScroll);
    else delete HTMLElement.prototype.scrollIntoView;
});

it.each([
    ['lesson', '/lesson/example', '/lesson/:id', LessonPlayer],
    ['assignment', '/assignment/session/example/play', '/assignment/session/:sessionId/play', AssignmentPlayer],
    ['vocabulary', '/vocabulary/practice', '/vocabulary/practice', VocabularyPractice],
])('%s restores the player header on the next question without scrolling on typing', async (kind, url, route, Player) => {
    await act(async () => render(
        <MemoryRouter initialEntries={[url]}>
            <Routes><Route path={route} element={createElement(Player)} /></Routes>
        </MemoryRouter>,
    ));
    const input = await screen.findByRole('textbox', { name: 'Válaszod' });
    const anchor = document.querySelector('.learning-player');
    await waitFor(() => expect(scrolled.at(-1)?.element).toBe(anchor));
    const initialScrolls = scrolled.length;

    input.focus();
    fireEvent.change(input, { target: { value: 'apple' } });
    expect(input).toHaveFocus();
    expect(scrolled).toHaveLength(initialScrolls);

    const action = screen.getByRole('button', {
        name: kind === 'assignment' ? 'Tovább' : 'Ellenőrzés', exact: true,
    });
    fireEvent.click(action);
    if (kind !== 'assignment') {
        const next = await screen.findByRole('button', {
            name: kind === 'lesson' ? 'Tovább' : 'Következő feladat', exact: true,
        });
        expect(scrolled).toHaveLength(initialScrolls);
        fireEvent.click(next);
    }

    await waitFor(() => expect(scrolled).toHaveLength(initialScrolls + 1));
    expect(scrolled.at(-1)).toEqual({
        element: anchor,
        options: { block: 'start', behavior: 'instant' },
    });
    expect(screen.getByRole('heading', { level: 1 })).toHaveFocus();
    expect(screen.getByRole('textbox', { name: 'Válaszod' })).toHaveValue('');
});
