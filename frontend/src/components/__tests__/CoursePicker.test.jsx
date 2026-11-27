import { act, cleanup, fireEvent, render, screen, waitFor } from '@testing-library/react';
import { useState } from 'react';
import { afterEach, beforeEach, expect, it, vi } from 'vitest';
import { Form } from 'react-bootstrap';
import CoursePicker from '../CoursePicker';
import { courseApi } from '../../services/courseApi';
import api from '../../services/api';

const auth = vi.hoisted(() => ({ user: { userId: 'one' } }));
vi.mock('../../context/AuthContext', () => ({ useAuth: () => auth }));
vi.mock('../../services/courseApi', () => ({ courseApi: { list: vi.fn(), adminList: vi.fn() } }));
vi.mock('../../services/api', () => ({ default: { get: vi.fn() } }));
const courses = [
    { courseId: 'general', title: 'Általános angol', languageCode: 'en', defaultCourse: true },
    { courseId: 'business', title: 'Üzleti angol', languageCode: 'en' },
];
beforeEach(() => {
    vi.resetAllMocks(); auth.user = { userId: 'one' };
    courseApi.list.mockResolvedValue({ data: { items: courses } });
    courseApi.adminList.mockResolvedValue({ data: { items: courses } });
});
afterEach(cleanup);

function Selection() {
    const [value, setValue] = useState('');
    return <CoursePicker label="Kurzus" value={value} onChange={setValue} />;
}

it('uses distinct UUID values for two courses sharing a language and chooses the configured first course', async () => {
    render(<Selection />);
    await waitFor(() => expect(screen.getByRole('combobox', { name: 'Kurzus' })).toHaveValue('general'));
    expect(screen.getByRole('option', { name: 'Üzleti angol (en)' })).toHaveValue('business');
    fireEvent.change(screen.getByRole('combobox'), { target: { value: 'business' } });
    expect(screen.getByRole('combobox')).toHaveValue('business');
});

it('applies the selected language to the paginated query and retains the selected course', async () => {
    api.get.mockResolvedValue({ data: [{ code: 'en', name: 'Angol' }, { code: 'de', name: 'Német' }] });
    courseApi.list.mockImplementation(async params => ({ data: { items: params.language === 'de'
        ? [{ courseId: 'german', title: 'Német alapok', languageCode: 'de' }]
        : courses } }));
    render(<Selection />);
    const filter = await screen.findByRole('combobox', { name: 'Kurzus szűrése nyelv szerint' });
    await waitFor(() => expect(screen.getByRole('combobox', { name: 'Kurzus' })).toHaveValue('general'));
    fireEvent.change(filter, { target: { value: 'de' } });
    expect(await screen.findByRole('option', { name: 'Német alapok (de)' })).toHaveValue('german');
    expect(screen.getByRole('combobox', { name: 'Kurzus' })).toHaveValue('general');
    expect(courseApi.list).toHaveBeenLastCalledWith(expect.objectContaining({ language: 'de' }), expect.any(AbortSignal));
});

it('keeps the external form label attached to the select and gives the search its own ID', async () => {
    const { container } = render(<Form.Group controlId="course"><Form.Label>Kurzus</Form.Label>
        <CoursePicker id="course" value="general" onChange={vi.fn()} />
    </Form.Group>);
    await screen.findByRole('option', { name: 'Általános angol (en)' });
    expect(screen.getByRole('combobox', { name: 'Kurzus' })).toHaveAttribute('id', 'course');
    expect(screen.getByRole('searchbox')).toHaveAttribute('id', 'course-search');
    expect(container.querySelectorAll('#course')).toHaveLength(1);
});

it('loads bounded pages and retains a selected course from another page', async () => {
    courseApi.list.mockImplementation(async params => ({ data: params.cursor
        ? { items: [courses[1]], hasMore: false } : { items: [courses[0]], nextCursor: 'second', hasMore: true } }));
    const changed = vi.fn();
    render(<CoursePicker label="Kurzus" value="general" selectedLabel="Általános angol" onChange={changed} />);
    fireEvent.click(await screen.findByRole('button', { name: 'Következő kurzusoldal' }));
    await screen.findByRole('option', { name: 'Üzleti angol (en)' });
    expect(screen.getByRole('combobox')).toHaveValue('general');
    expect(changed).not.toHaveBeenCalled();
    expect(courseApi.list).toHaveBeenLastCalledWith(expect.objectContaining({ cursor: 'second', limit: 25 }), expect.any(AbortSignal));
});

it('searches a complete catalog locally by the same fields as the server', async () => {
    courseApi.list.mockResolvedValue({ data: { items: courses, nextCursor: null, hasMore: false } });
    render(<CoursePicker label="Kurzus" value="general" selectedLabel="Kiválasztott" onChange={vi.fn()} />);
    await screen.findByRole('option', { name: 'Üzleti angol (en)' });
    fireEvent.change(screen.getByRole('searchbox'), { target: { value: 'ÜZLETI' } });
    expect(screen.getByRole('option', { name: 'Üzleti angol (en)' })).toBeInTheDocument();
    expect(screen.getByRole('combobox')).toHaveValue('general');
    expect(screen.queryByRole('option', { name: 'Általános angol (en)' })).not.toBeInTheDocument();
    fireEvent.change(screen.getByRole('searchbox'), { target: { value: 'en' } });
    expect(screen.getByRole('option', { name: 'Általános angol (en)' })).toBeInTheDocument();
    expect(courseApi.list).toHaveBeenCalledTimes(1);
});

it('preserves selection after an empty search instead of selecting a different course', async () => {
    courseApi.list.mockImplementation(async params => ({ data: { items: params.q ? [] : courses } }));
    render(<Selection />);
    await waitFor(() => expect(screen.getByRole('combobox')).toHaveValue('general'));
    fireEvent.change(screen.getByRole('searchbox'), { target: { value: 'nincs' } });
    await screen.findByText('Nincs találat.');
    expect(screen.getByRole('combobox')).toHaveValue('general');
});

it('retries a failed catalog read and uses the admin endpoint only when requested', async () => {
    courseApi.adminList.mockRejectedValueOnce(new Error('offline'));
    render(<CoursePicker admin label="Kurzus" value="general" onChange={vi.fn()} />);
    fireEvent.click(await screen.findByRole('button', { name: 'Kurzusok újratöltése' }));
    await screen.findByRole('option', { name: 'Üzleti angol (en)' });
    expect(courseApi.list).not.toHaveBeenCalled();
    expect(courseApi.adminList).toHaveBeenCalledTimes(2);
});

it('aborts a replaced account request and ignores its late catalog result', async () => {
    let resolveOld, oldSignal;
    courseApi.list.mockImplementationOnce((params, signal) => {
        oldSignal = signal;
        return new Promise(resolve => { resolveOld = resolve; });
    });
    const view = render(<CoursePicker label="Kurzus" value="business" onChange={vi.fn()} />);
    auth.user = { userId: 'two' };
    view.rerender(<CoursePicker label="Kurzus" value="business" onChange={vi.fn()} />);
    expect(oldSignal.aborted).toBe(true);
    await screen.findByRole('option', { name: 'Üzleti angol (en)' });
    await act(() => resolveOld({ data: { items: [{ courseId: 'old', title: 'Régi', languageCode: 'de' }] } }));
    expect(screen.queryByRole('option', { name: 'Régi (de)' })).not.toBeInTheDocument();
});
