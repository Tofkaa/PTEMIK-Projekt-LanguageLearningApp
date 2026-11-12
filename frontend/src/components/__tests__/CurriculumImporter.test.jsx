import { act, cleanup, fireEvent, render, screen, waitFor } from '@testing-library/react';
import { afterEach, beforeEach, expect, it, vi } from 'vitest';
import CurriculumImporter from '../admin/CurriculumImporter';
import { adminApi } from '../../services/adminApi';
vi.mock('../../services/adminApi', () => ({ adminApi: { previewImport: vi.fn(), commitImport: vi.fn(), importTemplate: vi.fn() } }));
vi.mock('../CoursePicker', () => ({ default: ({ value, onChange, disabled }) => <select aria-label="Kurzus" value={value} disabled={disabled} onChange={e => onChange(e.target.value)}><option value="">Válassz</option><option value="it">Olasz</option><option value="fr">Francia</option></select> }));
vi.mock('../admin/CurriculumChildren', () => ({ default: () => null }));
const document = { schemaVersion: 1, level: 'FULL_TOPIC', items: [{ topicName: 'Alapok' }] };
const preview = { courseTitle: 'Olasz', languageCode: 'it', topics: 1, lessons: 1, exercises: 2, titles: ['Alapok'], previewToken: 'signed' };
const upload = content => fireEvent.change(screen.getByLabelText('Tananyag JSON-fájlja'), { target: { files: [new File([content], 'course.json', { type: 'application/json' })] } });
beforeEach(() => { vi.resetAllMocks(); adminApi.previewImport.mockResolvedValue({ data: preview }); adminApi.commitImport.mockResolvedValue({}); });
afterEach(cleanup);
async function check() { fireEvent.change(screen.getByLabelText('Kurzus'), { target: { value: 'it' } }); upload(JSON.stringify(document)); fireEvent.click(screen.getByRole('button', { name: 'Import ellenőrzése és előnézet' })); return screen.findByRole('button', { name: 'Ellenőrzött tananyag importálása' }); }
it('requires a separate confirmation and binds it to the previewed document and target', async () => {
    const done = vi.fn(); render(<CurriculumImporter onImported={done} />); const save = await check();
    expect(adminApi.commitImport).not.toHaveBeenCalled(); expect(screen.getByRole('region', { name: 'Import előnézete' })).toHaveTextContent('1 témakör, 1 lecke, 2 feladat');
    fireEvent.click(save); await waitFor(() => expect(done).toHaveBeenCalledTimes(1));
    expect(adminApi.commitImport).toHaveBeenCalledExactlyOnceWith({ request: { level: 'FULL_TOPIC', courseId: 'it', topicId: null, lessonId: null, document }, previewToken: 'signed' });
});
it('invalidates the preview after changing the course or file', async () => {
    render(<CurriculumImporter onImported={vi.fn()} />); await check(); fireEvent.change(screen.getByLabelText('Kurzus'), { target: { value: 'fr' } });
    expect(screen.queryByRole('region', { name: 'Import előnézete' })).not.toBeInTheDocument(); expect(adminApi.commitImport).not.toHaveBeenCalled();
});
it('shows server error paths and retains the file for retry without committing', async () => {
    adminApi.previewImport.mockRejectedValue({ response: { data: { message: '$.items[0].lessons[1].exercises[2]: hibás nyelv' } } });
    render(<CurriculumImporter onImported={vi.fn()} />); fireEvent.change(screen.getByLabelText('Kurzus'), { target: { value: 'it' } }); upload(JSON.stringify(document));
    const button = screen.getByRole('button', { name: 'Import ellenőrzése és előnézet' }); fireEvent.click(button);
    expect(await screen.findByRole('alert')).toHaveTextContent('$.items[0].lessons[1].exercises[2]'); fireEvent.click(button);
    await waitFor(() => expect(adminApi.previewImport).toHaveBeenCalledTimes(2)); expect(adminApi.commitImport).not.toHaveBeenCalled();
});
it('requires a fresh preview after a commit conflict and prevents duplicate saves', async () => {
    let fail; adminApi.commitImport.mockImplementation(() => new Promise((_, reject) => { fail = reject; }));
    render(<CurriculumImporter onImported={vi.fn()} />); const save = await check(); fireEvent.click(save); fireEvent.click(save); expect(adminApi.commitImport).toHaveBeenCalledTimes(1);
    await act(async () => fail({ response: { data: { message: 'Új előnézet szükséges.' } } }));
    expect(await screen.findByRole('alert')).toHaveTextContent('Új előnézet'); expect(screen.queryByRole('button', { name: 'Ellenőrzött tananyag importálása' })).not.toBeInTheDocument();
});
it('rejects malformed JSON before requesting a preview', async () => {
    render(<CurriculumImporter onImported={vi.fn()} />); fireEvent.change(screen.getByLabelText('Kurzus'), { target: { value: 'it' } }); upload('{broken'); fireEvent.click(screen.getByRole('button', { name: 'Import ellenőrzése és előnézet' }));
    expect(await screen.findByRole('alert')).toHaveTextContent('nem érvényes JSON'); expect(adminApi.previewImport).not.toHaveBeenCalled();
});

it('shows the matching type and readable solution pairs in the import preview', async () => {
    adminApi.previewImport.mockResolvedValue({ data: { ...preview, sampleExercises: [{
        type: 'WORD_MATCHING', content: { question: 'Párosítsd a szavakat!' },
        correctAnswer: { pairs: [{ word: 'mela', meaning: 'alma' }] },
    }] } });
    render(<CurriculumImporter onImported={vi.fn()} />);
    await check();
    expect(screen.getByRole('heading', { name: '1. Szópárosítás' })).toBeInTheDocument();
    const solution = screen.getByRole('region', { name: 'Helyes párok' });
    expect(solution).toHaveTextContent('mela – alma');
    expect(screen.getByText('mela')).toHaveAttribute('lang', 'it');
});
