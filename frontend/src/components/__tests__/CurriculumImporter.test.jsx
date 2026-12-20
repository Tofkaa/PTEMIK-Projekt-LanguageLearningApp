import { act, cleanup, fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import { afterEach, beforeEach, expect, it, vi } from 'vitest';
import CurriculumImporter from '../admin/CurriculumImporter';
import { adminApi } from '../../services/adminApi';
vi.mock('../../services/adminApi', () => ({
    adminApi: {
        getCurriculumImportLimits: vi.fn(),
        previewImport: vi.fn(),
        commitImport: vi.fn(),
        importTemplate: vi.fn(),
    },
}));
const scope = { level: 'FULL_TOPIC', courseId: 'it', languageCode: 'it', path: ['Olasz'] };
const document = { schemaVersion: 1, level: 'FULL_TOPIC', items: [{ topicName: 'Alapok' }] };
const preview = {
    courseTitle: 'Olasz',
    languageCode: 'it',
    topics: 1,
    lessons: 1,
    exercises: 2,
    titles: ['Alapok'],
    previewToken: 'signed',
};
const upload = content =>
    fireEvent.change(screen.getByLabelText('Tananyag JSON-fájlja'), {
        target: { files: [new File([content], 'course.json', { type: 'application/json' })] },
    });
beforeEach(() => {
    vi.resetAllMocks();
    adminApi.getCurriculumImportLimits.mockResolvedValue({
        data: { topics: 100, lessons: 1000, exercises: 1000, documentBytes: 2_000_000 },
    });
    adminApi.previewImport.mockResolvedValue({ data: preview });
    adminApi.commitImport.mockResolvedValue({});
});
afterEach(cleanup);
async function check() {
    upload(JSON.stringify(document));
    fireEvent.click(screen.getByRole('button', { name: 'Import ellenőrzése és előnézet' }));
    return screen.findByRole('button', { name: 'Ellenőrzött tananyag importálása' });
}
it('requires a separate confirmation and binds it to the previewed document and target', async () => {
    const done = vi.fn();
    render(<CurriculumImporter scope={scope} onImported={done} />);
    const save = await check();
    expect(adminApi.commitImport).not.toHaveBeenCalled();
    expect(screen.getByRole('region', { name: 'Import előnézete' })).toHaveTextContent('1 témakör, 1 lecke, 2 feladat');
    fireEvent.click(save);
    await waitFor(() => expect(done).toHaveBeenCalledTimes(1));
    expect(adminApi.commitImport).toHaveBeenCalledExactlyOnceWith({
        request: { level: 'FULL_TOPIC', courseId: 'it', topicId: null, lessonId: null, document },
        previewToken: 'signed',
    });
});
it('invalidates the preview after changing the file', async () => {
    render(<CurriculumImporter scope={scope} onImported={vi.fn()} />);
    await check();
    upload(JSON.stringify(document));
    upload(JSON.stringify({ ...document, items: [{ topicName: 'Másik témakör' }] }));
    expect(screen.queryByRole('region', { name: 'Import előnézete' })).not.toBeInTheDocument();
    expect(adminApi.commitImport).not.toHaveBeenCalled();
});
it('shows server error paths and retains the file for retry without committing', async () => {
    adminApi.previewImport.mockRejectedValue({
        response: { data: { message: '$.items[0].lessons[1].exercises[2]: hibás nyelv' } },
    });
    render(<CurriculumImporter scope={scope} onImported={vi.fn()} />);
    upload(JSON.stringify(document));
    const button = screen.getByRole('button', { name: 'Import ellenőrzése és előnézet' });
    fireEvent.click(button);
    expect(await screen.findByRole('alert')).toHaveTextContent('$.items[0].lessons[1].exercises[2]');
    fireEvent.click(button);
    await waitFor(() => expect(adminApi.previewImport).toHaveBeenCalledTimes(2));
    expect(adminApi.commitImport).not.toHaveBeenCalled();
});
it('requires a fresh preview after a commit conflict and prevents duplicate saves', async () => {
    let fail;
    adminApi.commitImport.mockImplementation(
        () =>
            new Promise((_, reject) => {
                fail = reject;
            })
    );
    render(<CurriculumImporter scope={scope} onImported={vi.fn()} />);
    const save = await check();
    fireEvent.click(save);
    fireEvent.click(save);
    expect(adminApi.commitImport).toHaveBeenCalledTimes(1);
    await act(async () => fail({ response: { data: { message: 'Új előnézet szükséges.' } } }));
    expect(await screen.findByRole('alert')).toHaveTextContent('Új előnézet');
    expect(screen.queryByRole('button', { name: 'Ellenőrzött tananyag importálása' })).not.toBeInTheDocument();
});
it('rejects malformed JSON before requesting a preview', async () => {
    render(<CurriculumImporter scope={scope} onImported={vi.fn()} />);
    upload('{broken');
    fireEvent.click(screen.getByRole('button', { name: 'Import ellenőrzése és előnézet' }));
    expect(await screen.findByRole('alert')).toHaveTextContent('nem érvényes JSON');
    expect(adminApi.previewImport).not.toHaveBeenCalled();
});

it('shows the matching type and readable solution pairs in the import preview', async () => {
    adminApi.previewImport.mockResolvedValue({
        data: {
            ...preview,
            sampleExercises: [
                {
                    type: 'WORD_MATCHING',
                    content: { question: 'Párosítsd a szavakat!' },
                    correctAnswer: { pairs: [{ word: 'mela', meaning: 'alma' }] },
                },
            ],
        },
    });
    render(<CurriculumImporter scope={scope} onImported={vi.fn()} />);
    await check();
    expect(screen.getByRole('heading', { name: '1. Szópárosítás' })).toBeInTheDocument();
    const solution = screen.getByRole('region', { name: 'Helyes párok' });
    expect(solution).toHaveTextContent('mela – alma');
    expect(screen.getByText('mela')).toHaveAttribute('lang', 'it');
});

it('points at the third task’s missing answer and then the fourth task’s missing image selection', async () => {
    render(
        <CurriculumImporter
            scope={{ ...scope, level: 'EXERCISE', lessonId: 'lesson' }}
            mode="visual"
            onImported={vi.fn()}
        />
    );
    const add = await screen.findByRole('button', { name: 'Feladat hozzáadása' });
    const task = index => within(screen.getByRole('group', { name: `${index}. feladat` }));
    const fill = (group, label, value) => fireEvent.change(group.getByLabelText(label), { target: { value } });

    for (const index of [1, 2]) {
        if (index > 1) fireEvent.click(add);
        fill(task(index), 'Kérdés', 'Fordítsd le: alma');
        fill(task(index), 'Mintamegoldás', 'mela');
    }
    fireEvent.click(add);
    const choice = task(3);
    fill(choice, 'Feladattípus', 'IMAGE_CHOICE');
    fill(choice, 'Kérdés', 'Melyik felirat illik a képhez?');
    fill(choice, 'Válaszlehetőségek, soronként egy', 'LanguageApp\nVite');
    fill(choice, 'Kép elérési linkje', '/languageapp.svg');
    fill(choice, 'Helyettesítő szöveg', 'A LanguageApp emblémája');
    fireEvent.click(add);
    const images = task(4);
    fill(images, 'Feladattípus', 'IMAGE_SELECT');
    fill(images, 'Kérdés', 'Válaszd ki az almát!');
    for (const index of [1, 2, 3, 4]) {
        const card = within(images.getByRole('group', { name: `${index}. kép` }));
        fill(card, 'Kép elérési linkje', `/image-${index}.svg`);
        fill(card, 'Helyettesítő szöveg', `Kép ${index}`);
    }
    const checkButton = screen.getByRole('button', { name: 'Tananyag ellenőrzése és előnézet' });

    fireEvent.click(checkButton);
    expect(screen.getByRole('alert')).toHaveTextContent('3. feladat – Válassz értéket a „Helyes válasz” mezőben.');
    expect(choice.getByLabelText('Helyes válasz')).toHaveFocus();
    expect(choice.getByLabelText('Helyes válasz')).toHaveAttribute('aria-invalid', 'true');
    expect(adminApi.previewImport).not.toHaveBeenCalled();

    fill(choice, 'Helyes válasz', 'LanguageApp');
    fireEvent.click(checkButton);
    expect(screen.getByRole('alert')).toHaveTextContent('4. feladat – Válassz értéket a „Helyes kép” mezőben.');
    expect(images.getByLabelText('Helyes kép')).toHaveFocus();
    fill(images, 'Helyes kép', '1');
    fireEvent.click(checkButton);
    await screen.findByRole('region', { name: 'Import előnézete' });
    expect(
        adminApi.previewImport.mock.calls[0][0].document.items.slice(2).map(item => item.correctAnswer.answer)
    ).toEqual(['LanguageApp', '1']);
});

it('shows a nested server validation error with the question label and focuses it', async () => {
    adminApi.previewImport.mockRejectedValueOnce({
        response: {
            data: {
                message: '$.items[0].lessons[0].exercises[0]: Hiányzó vagy túl hosszú szöveg: question',
            },
        },
    });
    render(<CurriculumImporter scope={scope} mode="visual" onImported={vi.fn()} />);
    await screen.findByLabelText('Témakör neve');
    const fill = (label, value) => fireEvent.change(screen.getByLabelText(label), { target: { value } });
    fill('Témakör neve', 'Alapok');
    fireEvent.click(screen.getByRole('button', { name: 'Lecke hozzáadása' }));
    fill('Lecke neve', 'Gyümölcsök');
    fireEvent.click(screen.getByRole('button', { name: 'Feladat hozzáadása' }));
    fill('Kérdés', 'Fordítsd le: alma');
    fill('Mintamegoldás', 'mela');
    fireEvent.click(screen.getByRole('button', { name: 'Tananyag ellenőrzése és előnézet' }));
    expect(await screen.findByRole('alert')).toHaveTextContent('1. témakör › 1. lecke › 1. feladat – „Kérdés”');
    expect(screen.getByLabelText('Kérdés')).toHaveFocus();
});

it('exports the exact visual draft sent to the core, including image and audio metadata', async () => {
    const createUrl = vi.fn().mockReturnValue('blob:curriculum');
    vi.stubGlobal('URL', Object.assign(class extends URL {}, { createObjectURL: createUrl, revokeObjectURL: vi.fn() }));
    const download = vi.spyOn(HTMLAnchorElement.prototype, 'click').mockImplementation(() => {});
    try {
        render(<CurriculumImporter scope={scope} mode="visual" onImported={vi.fn()} />);
        await screen.findByLabelText('Témakör neve');
        const fill = (label, value) => fireEvent.change(screen.getByLabelText(label), { target: { value } });

        fill('Témakör neve', 'Alapok');
        fireEvent.click(screen.getByRole('button', { name: 'Lecke hozzáadása' }));
        fill('Lecke neve', 'Gyümölcsök');
        fireEvent.click(screen.getByRole('button', { name: 'Feladat hozzáadása' }));
        fill('Feladattípus', 'IMAGE_CHOICE');
        fill('Kérdés', 'Mit látsz a képen?');
        fill('Válaszlehetőségek, soronként egy', 'mela\npera');
        fill('Helyes válasz', 'mela');
        fill('Kép elérési linkje', '/media/fruits.png');
        fill('Helyettesítő szöveg', 'Egy gyümölcs az asztalon');
        fill('Hang elérési linkje', '/media/audio/fruits.mp3');
        fill('Hang leirata a kurzus célnyelvén', 'Che cosa vedi?');
        fill('Szöveges alternatíva', 'Melyik szó illik a képre?');

        fireEvent.click(screen.getByRole('button', { name: 'Tananyag ellenőrzése és előnézet' }));
        const exportButton = await screen.findByRole('button', { name: 'JSON letöltése' });
        const request = adminApi.previewImport.mock.calls[0][0];
        expect(request.document).toMatchObject({
            schemaVersion: 1,
            level: 'FULL_TOPIC',
            items: [
                {
                    topicName: 'Alapok',
                    lessons: [
                        {
                            title: 'Gyümölcsök',
                            language: 'it',
                            orderIndex: 1,
                            exercises: [
                                {
                                    type: 'IMAGE_CHOICE',
                                    imageUrl: '/media/fruits.png',
                                    audioUrl: '/media/audio/fruits.mp3',
                                    correctAnswer: { answer: 'mela' },
                                    content: {
                                        options: ['mela', 'pera'],
                                        questionLang: 'hu',
                                        answerLang: 'it',
                                        imagePurpose: 'informative',
                                        imageAlt: 'Egy gyümölcs az asztalon',
                                        imageAltLang: 'hu',
                                        audioLang: 'it',
                                        audioAlternativeLang: 'hu',
                                        audioTranscript: 'Che cosa vedi?',
                                        audioAlternative: 'Melyik szó illik a képre?',
                                    },
                                },
                            ],
                        },
                    ],
                },
            ],
        });
        fireEvent.click(exportButton);
        const reader = new FileReader();
        const exported = await new Promise(resolve => {
            reader.onload = () => resolve(JSON.parse(reader.result));
            reader.readAsText(createUrl.mock.calls[0][0]);
        });
        expect(exported).toEqual(request.document);
        fill('Kérdés', 'Melyik gyümölcsöt látod?');
        expect(screen.queryByRole('button', { name: 'JSON letöltése' })).not.toBeInTheDocument();
        expect(adminApi.commitImport).not.toHaveBeenCalled();
    } finally {
        download.mockRestore();
        vi.unstubAllGlobals();
    }
});

it('shares the server quotas across topics and restores capacity when a lesson is removed', async () => {
    adminApi.getCurriculumImportLimits.mockResolvedValue({
        data: { topics: 2, lessons: 2, exercises: 1, documentBytes: 2_000_000 },
    });
    render(<CurriculumImporter scope={scope} mode="visual" onImported={vi.fn()} />);
    const addTopic = await screen.findByRole('button', { name: 'Témakör hozzáadása' });
    fireEvent.click(addTopic);
    expect(addTopic).toBeDisabled();
    const addLessons = screen.getAllByRole('button', { name: 'Lecke hozzáadása' });
    addLessons.forEach(button => fireEvent.click(button));
    addLessons.forEach(button => expect(button).toBeDisabled());
    const addExercises = screen.getAllByRole('button', { name: 'Feladat hozzáadása' });
    fireEvent.click(addExercises[0]);
    addExercises.forEach(button => expect(button).toBeDisabled());
    expect(screen.getByText('A csomagban eddig 2/2 témakör, 2/2 lecke, 1/1 feladat.')).toBeInTheDocument();

    fireEvent.click(screen.getAllByRole('button', { name: 'Lecke eltávolítása' })[0]);
    addLessons.forEach(button => expect(button).toBeEnabled());
    expect(addExercises[1]).toBeEnabled();
});

it('checks the UTF-8 size of the visual document before requesting a preview', async () => {
    const topicName = 'Árvíztűrő tükörfúrógép';
    const serialized = JSON.stringify({
        schemaVersion: 1,
        level: 'FULL_TOPIC',
        items: [{ topicName, description: '', lessons: [] }],
    });
    adminApi.getCurriculumImportLimits.mockResolvedValue({
        data: { topics: 100, lessons: 1000, exercises: 1000, documentBytes: new Blob([serialized]).size - 1 },
    });
    render(<CurriculumImporter scope={scope} mode="visual" onImported={vi.fn()} />);
    const name = await screen.findByLabelText('Témakör neve');
    const previewButton = screen.getByRole('button', { name: 'Tananyag ellenőrzése és előnézet' });
    fireEvent.change(name, { target: { value: topicName } });
    fireEvent.click(previewButton);
    expect(await screen.findByRole('alert')).toHaveTextContent('méretkorlátot');
    expect(adminApi.previewImport).not.toHaveBeenCalled();

    fireEvent.change(name, { target: { value: topicName.slice(0, -1) } });
    fireEvent.click(previewButton);
    expect(await screen.findByRole('region', { name: 'Import előnézete' })).toBeInTheDocument();
});
