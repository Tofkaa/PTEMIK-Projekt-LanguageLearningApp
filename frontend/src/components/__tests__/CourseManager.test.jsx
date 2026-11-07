import { act, cleanup, fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import { afterEach, beforeEach, expect, it, vi } from 'vitest';
import CourseManager from '../admin/CourseManager';
import { courseApi } from '../../services/courseApi';

vi.mock('../../services/courseApi', () => ({ courseApi: {
    adminList: vi.fn(), get: vi.fn(), create: vi.fn(), update: vi.fn(), status: vi.fn(), makeDefault: vi.fn(), probe: vi.fn(),
} }));
const course = { courseId: 'italian', version: 2, title: 'Olasz alapok', languageCode: 'it', languageName: 'Olasz', status: 'DRAFT', defaultCourse: false,
    dictionaryEnabled: false, dictionaryLanguageCode: 'it', dictionaryProbeWord: null, flagUrl: null, languageLocked: false };
beforeEach(() => {
    vi.resetAllMocks();courseApi.adminList.mockResolvedValue({ data: { items: [course] } });courseApi.get.mockResolvedValue({ data: course });
    courseApi.create.mockResolvedValue({ data: course });courseApi.update.mockResolvedValue({ data: { ...course, version: 3 } });
    courseApi.status.mockResolvedValue({ data: { ...course, version: 3 } });courseApi.makeDefault.mockResolvedValue({ data: { ...course, defaultCourse: true } });
});
afterEach(cleanup);

it('creates a draft with explicit settings instead of choosing from a fixed language list', async () => {
    render(<CourseManager />);fireEvent.click(screen.getByRole('button', { name: 'Új kurzus' }));
    const dialog = await screen.findByRole('dialog', { name: 'Új kurzus' });
    fireEvent.change(within(dialog).getByLabelText('Kurzus címe'), { target: { value: 'Francia kezdők' } });
    fireEvent.change(within(dialog).getByLabelText('Tanult nyelv kódja'), { target: { value: 'fr' } });
    fireEvent.change(within(dialog).getByLabelText('Tanult nyelv magyar neve'), { target: { value: 'Francia' } });
    fireEvent.click(within(dialog).getByRole('button', { name: 'Mentés' }));
    await waitFor(() => expect(courseApi.create).toHaveBeenCalledWith(expect.objectContaining({ title: 'Francia kezdők', languageCode: 'fr', dictionaryEnabled: false, version: 0 })));
    expect(await screen.findByText(/piszkozatként létrejött/)).toBeInTheDocument();expect(courseApi.status).not.toHaveBeenCalled();
});

it('keeps publication errors visible and does not close the confirmation', async () => {
    courseApi.status.mockRejectedValue({ response: { data: { message: 'Legalább egy érvényes feladat szükséges.' } } });
    render(<CourseManager />);fireEvent.click(await screen.findByRole('button', { name: 'Publikálás: Olasz alapok' }));
    const dialog = await screen.findByRole('dialog', { name: 'Kurzusállapot módosítása' });
    fireEvent.click(within(dialog).getByRole('button', { name: 'Módosítás végrehajtása' }));
    await waitFor(() => expect(within(dialog).getByRole('alert')).toHaveTextContent('Legalább egy érvényes feladat szükséges.'));
    expect(courseApi.status).toHaveBeenCalledExactlyOnceWith('italian', 2, 'PUBLISHED');
});

it('prevents duplicate lifecycle requests while saving and reloads the catalog after success', async () => {
    let finish;courseApi.status.mockImplementation(() => new Promise(resolve => { finish = resolve; }));
    const changed = vi.fn();window.addEventListener('course-catalog-updated', changed);
    render(<CourseManager />);fireEvent.click(await screen.findByRole('button', { name: 'Publikálás: Olasz alapok' }));
    const apply = screen.getByRole('button', { name: 'Módosítás végrehajtása' });fireEvent.click(apply);fireEvent.click(apply);
    expect(courseApi.status).toHaveBeenCalledTimes(1);expect(apply).toBeDisabled();
    await act(() => finish({ data: course }));await waitFor(() => expect(changed).toHaveBeenCalledTimes(1));
    expect(screen.queryByRole('dialog')).not.toBeInTheDocument();window.removeEventListener('course-catalog-updated', changed);
});

it('locks the target language when content or earlier learners exist', async () => {
    courseApi.get.mockResolvedValue({ data: { ...course, languageLocked: true } });
    render(<CourseManager />);fireEvent.click(await screen.findByRole('button', { name: 'Szerkesztés: Olasz alapok' }));
    const dialog = await screen.findByRole('dialog', { name: 'Kurzus szerkesztése' });
    expect(within(dialog).getByLabelText('Tanult nyelv kódja')).toBeDisabled();expect(within(dialog).getByLabelText('Kurzus címe')).toBeEnabled();
});

it('probes only saved dictionary settings and displays the returned Hungarian meaning', async () => {
    courseApi.get.mockResolvedValue({ data: { ...course, dictionaryEnabled: true, dictionaryProbeWord: 'mela' } });
    courseApi.probe.mockResolvedValue({ data: { word: 'mela', translation: 'alma' } });
    render(<CourseManager />);fireEvent.click(await screen.findByRole('button', { name: 'Szerkesztés: Olasz alapok' }));
    const dialog = await screen.findByRole('dialog', { name: 'Kurzus szerkesztése' });
    fireEvent.click(within(dialog).getByRole('button', { name: 'Szótár kipróbálása' }));await within(dialog).findByText('alma');
    expect(courseApi.probe).toHaveBeenCalledExactlyOnceWith('italian', 2);
    fireEvent.change(within(dialog).getByLabelText('Szótárpróba szava'), { target: { value: 'pera' } });
    expect(within(dialog).getByRole('button', { name: 'Szótár kipróbálása' })).toBeDisabled();
});

it('protects the default course and labels admin list navigation', async () => {
    courseApi.adminList.mockResolvedValue({ data: { items: [{ ...course, status: 'PUBLISHED', defaultCourse: true }] } });
    render(<CourseManager />);
    expect(await screen.findByRole('button', { name: 'Letiltás: Olasz alapok' })).toBeDisabled();
    expect(screen.getByRole('button', { name: 'Archiválás: Olasz alapok' })).toBeDisabled();
    expect(screen.getByRole('navigation', { name: 'Kurzusok lapozása felül' })).toBeInTheDocument();
});
