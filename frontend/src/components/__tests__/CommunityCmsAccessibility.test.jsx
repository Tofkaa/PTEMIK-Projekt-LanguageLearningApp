import { act, cleanup, fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import { MemoryRouter } from 'react-router-dom';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import CurriculumManager from '../admin/CurriculumManager';
import FriendSearch from '../FriendSearch';
import FriendList from '../FriendList';
import PendingRequests from '../PendingRequests';
import AccessibleCode from '../AccessibleCode';
import { adminApi } from '../../services/adminApi';
import api from '../../services/api';

vi.mock('../../services/courseApi', () => ({
    courseApi: {
        list: async () => ({
            data: {
                items: [
                    { courseId: 'course-en', title: 'Angol', languageCode: 'en', defaultCourse: true },
                    { courseId: 'course-es', title: 'Spanyol', languageCode: 'es' },
                ],
            },
        }),
        adminList: async () => ({
            data: {
                items: [
                    { courseId: 'course-en', title: 'Angol', languageCode: 'en', defaultCourse: true },
                    { courseId: 'course-es', title: 'Spanyol', languageCode: 'es' },
                ],
            },
        }),
    },
}));
vi.mock('../../services/adminApi', () => ({
    adminApi: {
        getCurriculumEditor: vi.fn(),
        saveCurriculumEditor: vi.fn(),
        transferExercise: vi.fn(),
        getAllTopics: vi.fn(),
        getLessons: vi.fn(),
        getExercises: vi.fn(),
        getExercise: vi.fn(),
        updateTranslationAnswers: vi.fn(),
        toggleTopicStatus: vi.fn(),
        toggleLessonStatus: vi.fn(),
        toggleExerciseStatus: vi.fn(),
        getCurriculumImportLimits: vi.fn(),
        previewImport: vi.fn(),
        commitImport: vi.fn(),
        importTemplate: vi.fn(),
        importCurriculum: vi.fn(),
        importLessons: vi.fn(),
        importExercises: vi.fn(),
    },
}));
vi.mock('../../services/api', () => ({ default: { get: vi.fn(), post: vi.fn(), delete: vi.fn() } }));
vi.mock('../../context/AuthContext', () => ({
    useAuth: () => ({ user: { name: 'Én', userTag: '1', activeCourseId: 'course-en', activeCourseCode: 'en' } }),
}));
vi.mock('../../context/NotificationContext', () => ({
    useNotifications: () => ({ notifications: {}, refreshNotifications: vi.fn() }),
}));

const course = { courseId: 'course-en', title: 'Angol', languageCode: 'en' };
const topic = {
    topicId: 'topic',
    topicName: 'Alapszavak',
    courseId: 'course-en',
    courseName: 'Angol',
    courseCode: 'en',
    active: true,
    lessons: [
        {
            lessonId: 'lesson',
            title: 'Gyümölcsök',
            orderIndex: 1,
            active: true,
            exercises: [
                {
                    exerciseId: 'exercise',
                    type: 'MULTIPLE_CHOICE',
                    difficulty: 'EASY',
                    active: true,
                    content: { question: 'Melyik az alma?', questionLang: 'hu' },
                },
            ],
        },
    ],
};
const request = { friendshipId: 'request', senderName: 'Tesztelő', senderTag: '42', sentAt: '2026-10-18T10:00:00Z' };
const friend = { friendshipId: 'friendship', friendId: 'friend', name: 'Tesztelő', userTag: '42' };

beforeEach(() => {
    vi.resetAllMocks();
    adminApi.getCurriculumImportLimits.mockResolvedValue({
        data: { topics: 100, lessons: 1000, exercises: 1000, documentBytes: 2_000_000 },
    });
    adminApi.getAllTopics.mockResolvedValue({ data: structuredClone([topic]) });
    adminApi.getLessons.mockImplementation(async () => {
        const response = await adminApi.getAllTopics.mock.results.at(-1)?.value;
        return { data: { items: response.data[0]?.lessons || [] } };
    });
    adminApi.getExercises.mockImplementation(async () => {
        const response = await adminApi.getAllTopics.mock.results.at(-1)?.value;
        return {
            data: {
                items: (response.data[0]?.lessons?.[0]?.exercises || []).map(e => ({
                    ...e,
                    question: e.content?.question,
                    questionLang: e.content?.questionLang,
                    questionParts: e.content?.questionParts,
                })),
            },
        };
    });
    adminApi.getExercise.mockImplementation(async id => {
        const response = await adminApi.getAllTopics.mock.results.at(-1)?.value;
        return { data: response.data[0].lessons[0].exercises.find(e => e.exerciseId === id) };
    });
    api.get.mockImplementation(url =>
        Promise.resolve({
            data: url.includes('pending')
                ? [request]
                : url.includes('accepted')
                  ? [friend]
                  : [{ lessonId: 'lesson', title: 'Gyümölcsök', courseCode: 'en' }],
        })
    );
});
afterEach(() => {
    cleanup();
    vi.restoreAllMocks();
});

describe('CMS controls', () => {
    it('moves a cut exercise only when it is pasted into the selected lesson', async () => {
        adminApi.getLessons.mockResolvedValue({
            data: { items: [...topic.lessons, { lessonId: 'other', title: 'Céllecke', active: true }] },
        });
        adminApi.getCurriculumEditor.mockResolvedValue({ data: { version: 'source-revision', referenced: false } });
        adminApi.transferExercise.mockResolvedValue({ data: 'exercise' });
        render(<CurriculumManager course={course} />);
        fireEvent.click(await screen.findByRole('button', { name: 'Alapszavak', exact: true }));
        fireEvent.click(await screen.findByRole('button', { name: 'Gyümölcsök', exact: true }));
        fireEvent.click(await screen.findByRole('button', { name: 'Feladat kivágása: Gyümölcsök, 1. feladat' }));
        await screen.findByText('Kivágásra kijelölve');
        expect(adminApi.transferExercise).not.toHaveBeenCalled();
        expect(screen.queryByRole('button', { name: 'Beillesztés ebbe a leckébe' })).not.toBeInTheDocument();
        fireEvent.click(screen.getByRole('button', { name: 'Céllecke', exact: true }));
        fireEvent.click(screen.getByRole('button', { name: 'Beillesztés ebbe a leckébe' }));
        await screen.findByText('A feladat átkerült ide: Céllecke');
        expect(adminApi.transferExercise).toHaveBeenCalledExactlyOnceWith('exercise', {
            version: 'source-revision',
            mode: 'MOVE',
            sourceLessonId: 'lesson',
            targetLessonId: 'other',
        });
        expect(screen.queryByText('Kivágásra kijelölve')).not.toBeInTheDocument();
    });
    it('browses only the selected course topics and offers creation even when the course is empty', async () => {
        adminApi.getAllTopics.mockResolvedValue({ data: { items: [] } });
        render(<CurriculumManager course={course} />);
        expect(await screen.findByText('Ehhez a kurzushoz még nincs témakör.')).toBeInTheDocument();
        expect(adminApi.getAllTopics).toHaveBeenCalledWith(
            expect.objectContaining({ courseId: 'course-en' }),
            expect.anything()
        );
        fireEvent.click(screen.getByRole('button', { name: 'Új témakör ebbe a kurzusba' }));
        expect(await screen.findByRole('dialog', { name: 'Új témakör ebbe a kurzusba' })).toHaveTextContent(
            'Cél: Angol'
        );
        expect(screen.queryByRole('textbox', { name: /célnyelv/ })).not.toBeInTheDocument();
    });

    it('opens a lesson import with the selected topic as a fixed target', async () => {
        render(<CurriculumManager course={course} />);
        fireEvent.click(await screen.findByRole('button', { name: 'Alapszavak', exact: true }));
        fireEvent.click(screen.getByRole('button', { name: 'Új lecke ebbe a témakörbe' }));
        const dialog = await screen.findByRole('dialog', { name: 'Új lecke ebbe a témakörbe' });
        expect(dialog).toHaveTextContent('Angol › Alapszavak');
        fireEvent.click(within(dialog).getByRole('button', { name: 'JSON importálása', exact: true }));
        expect(within(dialog).getByText('Tananyag JSON-fájlja')).toBeVisible();
        expect(screen.queryByRole('combobox', { name: 'Cél Témakör' })).not.toBeInTheDocument();
    });

    it('opens an exercise editor containing the stored question and saves against its loaded version', async () => {
        const item = {
            type: 'TRANSLATION',
            difficulty: 'EASY',
            content: { question: 'Fordítsd le: alma', questionLang: 'hu', answerLang: 'en' },
            correctAnswer: { answer: 'apple' },
        };
        adminApi.getCurriculumEditor.mockResolvedValue({
            data: { version: 'revision', languageCode: 'en', document: { items: [item] } },
        });
        adminApi.saveCurriculumEditor.mockResolvedValue({ data: 'replacement' });
        render(<CurriculumManager course={course} />);
        fireEvent.click(await screen.findByRole('button', { name: 'Alapszavak', exact: true }));
        fireEvent.click(await screen.findByRole('button', { name: 'Gyümölcsök', exact: true }));
        fireEvent.click(await screen.findByRole('button', { name: 'Feladat szerkesztése' }));
        const dialog = await screen.findByRole('dialog', { name: 'Feladat szerkesztése' });
        expect(dialog).toHaveTextContent('Angol › Alapszavak › Gyümölcsök › 1. feladat');
        expect(await within(dialog).findByLabelText('Kérdés')).toHaveValue('Fordítsd le: alma');
        fireEvent.change(within(dialog).getByLabelText('Mintamegoldás'), { target: { value: 'an apple' } });
        fireEvent.click(within(dialog).getByRole('button', { name: 'Módosítások mentése' }));
        await waitFor(() =>
            expect(adminApi.saveCurriculumEditor).toHaveBeenCalledWith('EXERCISE', 'exercise', {
                version: 'revision',
                item: { ...item, correctAnswer: { answer: 'an apple' } },
            })
        );
    });

    it('separates question language from action names and distinguishes identical questions by position', async () => {
        const data = structuredClone(topic);
        const exercise = data.lessons[0].exercises[0];
        exercise.content = { question: 'Which animal can fly?', questionLang: 'en', answerLang: 'en' };
        data.lessons[0].exercises.push({ ...exercise, exerciseId: 'another-exercise' });
        adminApi.getAllTopics.mockResolvedValue({ data: [data] });
        render(<CurriculumManager course={course} />);
        fireEvent.click(await screen.findByRole('button', { name: 'Alapszavak', exact: true }));
        fireEvent.click(await screen.findByRole('button', { name: 'Gyümölcsök', exact: true }));
        await screen.findByRole('button', { name: 'Megtekintés: Gyümölcsök, 1. feladat' });
        for (const text of screen.getAllByText('Which animal can fly?')) expect(text).toHaveAttribute('lang', 'en');
        for (const index of [1, 2]) {
            expect(
                screen.getByRole('button', { name: `Megtekintés: Gyümölcsök, ${index}. feladat` })
            ).toBeInTheDocument();
            expect(
                screen.getByRole('button', { name: `Felfüggesztés: Gyümölcsök, ${index}. feladat` })
            ).toBeInTheDocument();
        }
    });

    it('preserves author-declared language spans in paged mixed-language questions', async () => {
        const data = structuredClone(topic);
        data.lessons[0].exercises[0].content = {
            question: 'How do you say Anya?',
            questionLang: 'en',
            questionParts: [
                { text: 'How do you say ', lang: 'en' },
                { text: 'Anya', lang: 'hu' },
                { text: '?', lang: 'en' },
            ],
        };
        adminApi.getAllTopics.mockResolvedValue({ data: [data] });
        render(<CurriculumManager course={course} />);
        fireEvent.click(await screen.findByRole('button', { name: 'Alapszavak', exact: true }));
        fireEvent.click(await screen.findByRole('button', { name: 'Gyümölcsök', exact: true }));
        expect(await screen.findByText('Anya')).toHaveAttribute('lang', 'hu');
        expect(screen.getByText('How do you say')).toHaveAttribute('lang', 'en');
    });

    it('separates the accordion toggle from its status action and labels every import field', async () => {
        const { container } = render(<CurriculumManager course={course} />);
        const toggle = await screen.findByRole('button', { name: 'Alapszavak', exact: true });
        expect(container.querySelector('button button')).toBeNull();
        expect(screen.getByRole('button', { name: 'Témakör Felfüggesztése: Alapszavak' })).not.toBe(toggle);
        fireEvent.click(toggle);
        fireEvent.click(await screen.findByRole('button', { name: 'Gyümölcsök', exact: true }));
        await screen.findByRole('button', { name: 'Megtekintés: Gyümölcsök, 1. feladat' });
        expect(toggle).toHaveAttribute('aria-expanded', 'true');
        expect(adminApi.toggleTopicStatus).not.toHaveBeenCalled();
        expect(screen.getByRole('button', { name: 'Felfüggesztés: Gyümölcsök' })).toBeInTheDocument();
        expect(screen.getByRole('button', { name: 'Megtekintés: Gyümölcsök, 1. feladat' })).toBeInTheDocument();
        expect(screen.getByRole('heading', { name: 'Témakörök', level: 3 })).toBeInTheDocument();
        fireEvent.click(screen.getByRole('button', { name: 'Új feladat ebbe a leckébe' }));
        const dialog = await screen.findByRole('dialog', { name: 'Új feladat ebbe a leckébe' });
        expect(dialog).toHaveTextContent('Angol › Alapszavak › Gyümölcsök');
        fireEvent.click(within(dialog).getByRole('button', { name: 'JSON importálása', exact: true }));
        expect(within(dialog).getByLabelText('Tananyag JSON-fájlja')).toHaveAccessibleDescription(/1-es verziójú JSON/);
    });

    it('keeps focus during a status update, prevents duplicates and announces the result', async () => {
        vi.spyOn(window, 'confirm').mockReturnValue(true);
        let resolveUpdate;
        adminApi.toggleTopicStatus.mockImplementation(
            () =>
                new Promise(resolve => {
                    resolveUpdate = resolve;
                })
        );
        render(<CurriculumManager course={course} />);
        const button = await screen.findByRole('button', { name: 'Témakör Felfüggesztése: Alapszavak' });
        button.focus();
        fireEvent.click(button);
        fireEvent.click(button);
        expect(adminApi.toggleTopicStatus).toHaveBeenCalledTimes(1);
        expect(button).toHaveFocus();
        await act(async () => resolveUpdate({}));
        expect(screen.getByText('Témakör státusza frissítve!').closest('[role="status"]')).toBeInTheDocument();
        expect(button).toHaveAccessibleName('Témakör Visszaállítása: Alapszavak');
        expect(button).toHaveFocus();
    });

    it('opens a named preview and returns focus when it is closed', async () => {
        render(<CurriculumManager course={course} />);
        fireEvent.click(await screen.findByRole('button', { name: 'Alapszavak', exact: true }));
        fireEvent.click(await screen.findByRole('button', { name: 'Gyümölcsök', exact: true }));
        await screen.findByRole('button', { name: 'Megtekintés: Gyümölcsök, 1. feladat' });
        const preview = screen.getByRole('button', { name: /Megtekintés: Gyümölcsök/ });
        preview.focus();
        fireEvent.click(preview);
        const dialog = await screen.findByRole('dialog', { name: 'Feleletválasztás – Előnézet' });
        expect(within(dialog).getByRole('heading', { name: 'Feleletválasztás – Előnézet' })).toBeInTheDocument();
        fireEvent.click(within(dialog).getByRole('button', { name: 'Előnézet bezárása' }));
        await waitFor(() => expect(screen.queryByRole('dialog')).not.toBeInTheDocument());
        expect(preview).toHaveFocus();
    });

    it.each(['en', 'de'])(
        'provides a separate %s focus point for the answer row under a Hungarian preview title',
        async answerLang => {
            const data = structuredClone(topic);
            data.lessons[0].exercises[0].content = {
                question: 'Melyik állat repül?',
                questionLang: 'hu',
                answerLang,
                options: answerLang === 'en' ? ['Dog', 'Bird', 'Fish'] : ['Hund', 'Vogel', 'Fisch'],
            };
            adminApi.getAllTopics.mockResolvedValue({ data: [data] });
            render(<CurriculumManager course={course} />);
            fireEvent.click(await screen.findByRole('button', { name: 'Alapszavak', exact: true }));
            fireEvent.click(await screen.findByRole('button', { name: 'Gyümölcsök', exact: true }));
            await screen.findByRole('button', { name: 'Megtekintés: Gyümölcsök, 1. feladat' });
            fireEvent.click(screen.getByRole('button', { name: 'Megtekintés: Gyümölcsök, 1. feladat' }));
            const dialog = await screen.findByRole('dialog', { name: 'Feleletválasztás – Előnézet' });
            const options = data.lessons[0].exercises[0].content.options;
            const row = within(dialog).getByRole('group', { name: options.join(', ') });
            expect(row).toHaveAttribute('lang', answerLang);
            expect(row).toHaveAttribute('tabindex', '0');
            row.focus();
            expect(row).toHaveFocus();
            for (const option of options) expect(within(row).getByText(option)).toHaveAttribute('lang', answerLang);
            expect(
                within(dialog).getByRole('heading', { name: 'Feleletválasztás – Előnézet' }).closest('[lang]')
            ).not.toHaveAttribute('lang', answerLang);
        }
    );

    it('adds alternatives to an existing translation exercise from its admin preview', async () => {
        const data = structuredClone(topic);
        Object.assign(data.lessons[0].exercises[0], {
            type: 'TRANSLATION',
            content: { question: 'Fordítsd le: alma', questionLang: 'hu', answerLang: 'en' },
            correctAnswer: { answer: 'apple' },
        });
        adminApi.getAllTopics.mockResolvedValue({ data: [data] });
        adminApi.updateTranslationAnswers.mockResolvedValue({
            data: {
                ...data.lessons[0].exercises[0],
                correctAnswer: { answer: 'apple', acceptedAnswers: ['an apple'] },
            },
        });
        render(<CurriculumManager course={course} />);
        fireEvent.click(await screen.findByRole('button', { name: 'Alapszavak', exact: true }));
        fireEvent.click(await screen.findByRole('button', { name: 'Gyümölcsök', exact: true }));
        fireEvent.click(await screen.findByRole('button', { name: 'Megtekintés: Gyümölcsök, 1. feladat' }));
        const dialog = await screen.findByRole('dialog', { name: 'Fordítás – Előnézet' });
        fireEvent.click(within(dialog).getByRole('button', { name: 'Válasz hozzáadása' }));
        fireEvent.change(within(dialog).getByRole('textbox', { name: 'Elfogadott válasz 1' }), {
            target: { value: 'an apple' },
        });
        fireEvent.click(within(dialog).getByRole('button', { name: 'Elfogadott válaszok mentése' }));
        await waitFor(() =>
            expect(adminApi.updateTranslationAnswers).toHaveBeenCalledWith('exercise', {
                answer: 'apple',
                previousAcceptedAnswers: [],
                acceptedAnswers: ['an apple'],
            })
        );
    });

    it('announces an import validation error and retains the file for retry', async () => {
        adminApi.previewImport.mockRejectedValue({
            response: { data: { message: 'A képhez magyar célleírás szükséges.' } },
        });
        render(<CurriculumManager course={course} />);
        await screen.findByRole('button', { name: 'Alapszavak', exact: true });
        fireEvent.click(screen.getByRole('button', { name: 'Új témakör ebbe a kurzusba' }));
        const dialog = await screen.findByRole('dialog');
        fireEvent.click(within(dialog).getByRole('button', { name: 'JSON importálása', exact: true }));
        const file = new File(['[]'], 'topic.json', { type: 'application/json' });
        fireEvent.change(screen.getByLabelText('Tananyag JSON-fájlja'), { target: { files: [file] } });
        const submit = screen.getByRole('button', { name: 'Import ellenőrzése és előnézet' });
        submit.focus();
        fireEvent.click(submit);
        await waitFor(() =>
            expect(screen.getByRole('alert')).toHaveTextContent('A képhez magyar célleírás szükséges.')
        );
        expect(submit).toBeEnabled();
        expect(submit).toHaveFocus();
        fireEvent.click(submit);
        await waitFor(() => expect(adminApi.previewImport).toHaveBeenCalledTimes(2));
    });

    it('announces successful import without dropping focus when the selected file is cleared', async () => {
        adminApi.previewImport.mockResolvedValue({
            data: {
                courseTitle: 'Angol',
                languageCode: 'en',
                topics: 1,
                lessons: 0,
                exercises: 0,
                titles: ['Új témakör'],
                previewToken: 'signed-preview',
            },
        });
        adminApi.commitImport.mockResolvedValue({});
        render(<CurriculumManager course={course} />);
        await screen.findByRole('button', { name: 'Alapszavak', exact: true });
        fireEvent.click(screen.getByRole('button', { name: 'Új témakör ebbe a kurzusba' }));
        const dialog = await screen.findByRole('dialog');
        fireEvent.click(within(dialog).getByRole('button', { name: 'JSON importálása', exact: true }));
        const file = new File(['[{"topicName":"Új témakör"}]'], 'topic.json', { type: 'application/json' });
        fireEvent.change(screen.getByLabelText('Tananyag JSON-fájlja'), { target: { files: [file] } });
        const submit = screen.getByRole('button', { name: 'Import ellenőrzése és előnézet' });
        submit.focus();
        fireEvent.click(submit);
        fireEvent.click(await screen.findByRole('button', { name: 'Ellenőrzött tananyag importálása' }));
        await waitFor(() =>
            expect(screen.getByText('Tananyag sikeresen importálva!').closest('[role="status"]')).toBeInTheDocument()
        );
        expect(adminApi.commitImport).toHaveBeenCalledExactlyOnceWith({
            request: {
                level: 'FULL_TOPIC',
                courseId: 'course-en',
                topicId: null,
                lessonId: null,
                document: [{ topicName: 'Új témakör' }],
            },
            previewToken: 'signed-preview',
        });
        expect(submit).toHaveFocus();
        expect(submit).toHaveAttribute('aria-disabled', 'true');
        fireEvent.click(submit);
        expect(adminApi.commitImport).toHaveBeenCalledTimes(1);
    });
});

describe('friend search and request feedback', () => {
    it('describes the sample code character by character instead of treating X as a Roman numeral', () => {
        render(<FriendSearch />);
        const field = screen.getByRole('textbox', { name: 'Név és azonosító vagy barátkód' });
        expect(field).toHaveAccessibleDescription(/Karakterenként: a, hét, bé, kötőjel, kilenc, iksz, kettő/);
        expect(screen.getByText('A7B-9X2')).toHaveAttribute('aria-hidden', 'true');
    });

    it.each([
        ['DL7-WG', 'dé, el, hét, kötőjel, dupla vé, gé'],
        ['IV-12', 'i, vé, kötőjel, egy, kettő'],
    ])('spells the displayed identifier %s with an unambiguous accessible alternative', (code, spoken) => {
        render(
            <div role="group" aria-labelledby="test-spoken-code">
                <span id="test-spoken-code">
                    <AccessibleCode code={code} />
                </span>
            </div>
        );
        expect(screen.getByRole('group')).toHaveAccessibleName(`Karakterenként: ${spoken}`);
        expect(screen.getByText(code)).toHaveAttribute('aria-hidden', 'true');
    });

    it('labels the identifier, retains focus during sending and blocks duplicate requests', async () => {
        let resolveRequest;
        api.post.mockImplementation(
            () =>
                new Promise(resolve => {
                    resolveRequest = resolve;
                })
        );
        render(<FriendSearch />);
        const input = screen.getByRole('textbox', { name: 'Név és azonosító vagy barátkód' });
        expect(input).toHaveAccessibleDescription(/Username#1234/);
        fireEvent.change(input, { target: { value: '  Tesztelő#42  ' } });
        const submit = screen.getByRole('button', { name: 'Kérelem Küldése' });
        submit.focus();
        fireEvent.click(submit);
        fireEvent.click(submit);
        expect(api.post).toHaveBeenCalledExactlyOnceWith('/friendships/request', { targetIdentifier: 'Tesztelő#42' });
        expect(input).toHaveAttribute('readonly');
        expect(submit).toHaveFocus();
        await act(async () => resolveRequest({ data: { message: 'Kérelem elküldve.' } }));
        expect(screen.getByRole('status')).toHaveTextContent('Kérelem elküldve.');
        expect(input).toHaveValue('');
        expect(submit).toHaveFocus();
    });

    it('announces failure without discarding the entered identifier', async () => {
        api.post.mockRejectedValue({ response: { data: { message: 'Nem található ilyen felhasználó.' } } });
        render(<FriendSearch />);
        const input = screen.getByRole('textbox', { name: 'Név és azonosító vagy barátkód' });
        fireEvent.change(input, { target: { value: 'Tesztelő#42' } });
        fireEvent.click(screen.getByRole('button', { name: 'Kérelem Küldése' }));
        await waitFor(() => expect(screen.getByRole('alert')).toHaveTextContent('Nem található ilyen felhasználó.'));
        expect(input).toHaveValue('Tesztelő#42');
        expect(input).not.toHaveAttribute('readonly');
    });

    it('names request actions and moves focus to the list heading after removing the focused card', async () => {
        let resolveAction;
        api.post.mockImplementation(
            () =>
                new Promise(resolve => {
                    resolveAction = resolve;
                })
        );
        render(<PendingRequests />);
        const accept = await screen.findByRole('button', { name: 'Elfogad: Tesztelő#42' });
        expect(screen.getByRole('heading', { name: 'Tesztelő #42', level: 3 })).toBeInTheDocument();
        accept.focus();
        fireEvent.click(accept);
        fireEvent.click(screen.getByRole('button', { name: 'Elutasít: Tesztelő#42' }));
        expect(api.post).toHaveBeenCalledTimes(1);
        expect(accept).toHaveFocus();
        await act(async () => resolveAction({ data: { message: 'Elfogadva.' } }));
        expect(screen.getByRole('heading', { name: 'Beérkező kérelmek (0)' })).toHaveFocus();
        expect(screen.getByRole('status')).toHaveTextContent('Elfogadva.');
    });

    it('retains the focused action and the request when processing fails', async () => {
        api.post.mockRejectedValue({ response: { data: { message: 'Próbáld újra később.' } } });
        render(<PendingRequests />);
        const reject = await screen.findByRole('button', { name: 'Elutasít: Tesztelő#42' });
        reject.focus();
        fireEvent.click(reject);
        await waitFor(() => expect(screen.getByRole('alert')).toHaveTextContent('Próbáld újra később.'));
        expect(reject).toHaveFocus();
        expect(reject).toHaveAttribute('aria-disabled', 'false');
    });

    it('does not steal focus when the user moves away while a request is being processed', async () => {
        let resolveAction;
        api.post.mockImplementation(
            () =>
                new Promise(resolve => {
                    resolveAction = resolve;
                })
        );
        render(
            <>
                <button>Másik művelet</button>
                <PendingRequests />
            </>
        );
        const accept = await screen.findByRole('button', { name: 'Elfogad: Tesztelő#42' });
        accept.focus();
        fireEvent.click(accept);
        const elsewhere = screen.getByRole('button', { name: 'Másik művelet' });
        elsewhere.focus();
        await act(async () => resolveAction({ data: {} }));
        expect(elsewhere).toHaveFocus();
        expect(screen.getByRole('heading', { name: 'Beérkező kérelmek (0)' })).toBeInTheDocument();
    });
});

describe('friend list and challenge form', () => {
    it('names friend actions, labels all challenge fields and restores focus after closing', async () => {
        render(
            <MemoryRouter>
                <FriendList />
            </MemoryRouter>
        );
        const open = await screen.findByRole('button', { name: 'Kihívás: Tesztelő#42' });
        expect(screen.getByRole('heading', { name: 'Tesztelő', level: 3 })).toBeInTheDocument();
        expect(screen.getByRole('button', { name: 'Barát törlése: Tesztelő#42' })).toBeInTheDocument();
        open.focus();
        fireEvent.click(open);
        const dialog = await screen.findByRole('dialog', { name: 'Kihívod: Tesztelő' });
        for (const label of [
            '1. Milyen nyelven szeretnél párbajozni?',
            '2. Milyen nehézségi szinten párbajozzatok?',
            '3. Melyik leckéből hívod ki?',
            '4. Meddig érvényes a kihívás?',
        ]) {
            expect(within(dialog).getByRole('combobox', { name: label })).toBeInTheDocument();
        }
        await waitFor(() => expect(within(dialog).getByRole('combobox', { name: /3. Melyik/ })).toHaveValue('lesson'));
        fireEvent.click(within(dialog).getByRole('button', { name: 'Kihívás bezárása' }));
        await waitFor(() => expect(screen.queryByRole('dialog')).not.toBeInTheDocument());
        expect(open).toHaveFocus();
        expect(api.post).not.toHaveBeenCalled();
    });

    it('keeps the challenge submit focused, blocks duplicate creation and announces errors', async () => {
        let rejectChallenge;
        api.post.mockImplementation(
            () =>
                new Promise((_, reject) => {
                    rejectChallenge = reject;
                })
        );
        render(
            <MemoryRouter>
                <FriendList />
            </MemoryRouter>
        );
        fireEvent.click(await screen.findByRole('button', { name: 'Kihívás: Tesztelő#42' }));
        const submit = await screen.findByRole('button', { name: 'Játék Indítása!' });
        await waitFor(() => expect(submit).toBeEnabled());
        submit.focus();
        fireEvent.click(submit);
        fireEvent.click(submit);
        expect(api.post).toHaveBeenCalledTimes(1);
        expect(submit).toHaveFocus();
        fireEvent.click(screen.getByRole('button', { name: 'Kihívás bezárása' }));
        expect(screen.getByRole('dialog')).toBeInTheDocument();
        await act(async () => rejectChallenge({ response: { data: { message: 'Most nem indítható kihívás.' } } }));
        expect(within(screen.getByRole('dialog')).getByRole('alert')).toHaveTextContent('Most nem indítható kihívás.');
        expect(submit).toHaveFocus();
    });

    it('keeps the friendship confirmation open when removal fails', async () => {
        api.delete.mockRejectedValue(new Error('offline'));
        render(
            <MemoryRouter>
                <FriendList />
            </MemoryRouter>
        );
        fireEvent.click(await screen.findByRole('button', { name: 'Barát törlése: Tesztelő#42' }));
        const dialog = screen.getByRole('dialog', { name: 'Barátság megszüntetése' });
        expect(api.delete).not.toHaveBeenCalled();
        fireEvent.click(within(dialog).getByRole('button', { name: 'Barátság megszüntetése' }));
        expect(await within(dialog).findByRole('alert')).toHaveTextContent('Nem sikerült megszüntetni a barátságot.');
        fireEvent.click(within(dialog).getByRole('button', { name: 'Mégse' }));
        await waitFor(() => expect(screen.getByRole('button', { name: 'Kihívás: Tesztelő#42' })).toBeInTheDocument());
    });

    it('blocks duplicate removal and preserves a meaningful focus target after the final friend disappears', async () => {
        let resolveRemoval;
        api.delete.mockImplementation(
            () =>
                new Promise(resolve => {
                    resolveRemoval = resolve;
                })
        );
        render(
            <MemoryRouter>
                <FriendList />
            </MemoryRouter>
        );
        const remove = await screen.findByRole('button', { name: 'Barát törlése: Tesztelő#42' });
        remove.focus();
        fireEvent.click(remove);
        const confirm = within(screen.getByRole('dialog')).getByRole('button', { name: 'Barátság megszüntetése' });
        fireEvent.click(confirm);
        fireEvent.click(confirm);
        expect(api.delete).toHaveBeenCalledExactlyOnceWith('/friendships/friendship', { skipGlobalError: true });
        await act(async () => resolveRemoval({}));
        await waitFor(() =>
            expect(screen.getByRole('heading', { name: 'Még nincsenek barátaid a listán.' })).toHaveFocus()
        );
    });
});
