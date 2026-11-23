import { act, cleanup, fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import { MemoryRouter, Route, Routes } from 'react-router-dom';
import { afterEach, beforeEach, expect, it, vi } from 'vitest';
import AssignmentSubmissions from '../../pages/AssignmentSubmissions';
import { assignmentApi } from '../../services/assignmentApi';

vi.mock('../../services/assignmentApi', () => ({
    assignmentApi: {
        getAssignmentSessions: vi.fn(),
        getPublishedSession: vi.fn(),
        getSubmissionSummary: vi.fn(),
        gradeSession: vi.fn(),
        publishGrades: vi.fn(),
    },
}));
const row = (id = 'a', score = 50, revision = 3) => ({
    sessionId: id,
    studentName: id === 'a' ? 'Anna' : 'Béla',
    finalScore: 50,
    teacherScore: score,
    teacherComment: 'Korábbi megjegyzés',
    gradingRevision: revision,
    graded: true,
    answers: [],
    finishedAt: '2026-10-26T12:00:00Z',
});
beforeEach(() => {
    vi.resetAllMocks();
    assignmentApi.getAssignmentSessions.mockResolvedValue({ data: [row()] });
});
afterEach(() => cleanup());
function mount() {
    render(
        <MemoryRouter initialEntries={['/assignment/task/submissions']}>
            <Routes>
                <Route path="/assignment/:id/submissions" element={<AssignmentSubmissions />} />
            </Routes>
        </MemoryRouter>
    );
}
const conflict = () =>
    Object.assign(new Error('conflict'), {
        response: { status: 409, data: { message: 'Az értékelés közben megváltozott.' } },
    });

// Detail and aggregate endpoints replace downloading every answer with the list.
beforeEach(() => {
    assignmentApi.getSubmissionSummary.mockResolvedValue({ data: { total: 1, average: 50, hardest: null } });
    assignmentApi.getPublishedSession.mockImplementation(async id => {
        const response = await assignmentApi.getAssignmentSessions.mock.results.at(-1)?.value;
        return { data: (response?.data?.items || response?.data || []).find(row => row.sessionId === id) };
    });
});

it('preserves the draft and requires comparison before saving a refreshed version', async () => {
    const latest = { ...row('a', 70, 4), teacherComment: 'Másik ablak értékelése' };
    assignmentApi.getPublishedSession
        .mockResolvedValueOnce({ data: row() })
        .mockResolvedValueOnce({ data: latest })
        .mockResolvedValueOnce({ data: { ...latest, teacherScore: 90, gradingRevision: 5 } });
    assignmentApi.gradeSession.mockRejectedValueOnce(conflict()).mockResolvedValue({ data: { gradingRevision: 5 } });
    mount();
    fireEvent.click(await screen.findByRole('button', { name: /^Módosítás: Anna/ }));
    const dialog = await screen.findByRole('dialog');
    const score = within(dialog).getByLabelText('Végső Pontszám (%)');
    const comment = within(dialog).getByLabelText('Tanári Megjegyzés (Opcionális)');
    fireEvent.change(score, { target: { value: '90' } });
    fireEvent.change(comment, { target: { value: 'Saját visszajelzés' } });
    fireEvent.change(within(dialog).getByLabelText('A pontszám módosításának indoka'), {
        target: { value: 'MANUAL_REVIEW' },
    });
    const publish = within(dialog).getByRole('button', { name: 'Értékelés mentése' });
    fireEvent.click(publish);
    expect(await within(dialog).findByRole('alert')).toHaveTextContent('megváltozott');
    expect(assignmentApi.gradeSession).toHaveBeenLastCalledWith('a', {
        teacherScore: 90,
        teacherComment: 'Saját visszajelzés',
        scoreChangeReason: 'MANUAL_REVIEW',
        revision: 3,
    });
    fireEvent.click(publish);
    expect(assignmentApi.gradeSession).toHaveBeenCalledTimes(1);
    const reload = within(dialog).getByRole('button', { name: 'Legfrissebb értékelés betöltése' });
    reload.focus();
    fireEvent.click(reload);
    expect(await within(dialog).findByRole('region', { name: 'Legfrissebb értékelés' })).toHaveTextContent(
        'Másik ablak értékelése'
    );
    expect(reload).toHaveFocus();
    expect(score).toHaveValue(90);
    expect(comment).toHaveValue('Saját visszajelzés');
    expect(comment).toHaveAttribute('maxlength', '4000');
    fireEvent.click(publish);
    await waitFor(() => expect(screen.queryByRole('dialog')).not.toBeInTheDocument());
    expect(assignmentApi.gradeSession).toHaveBeenLastCalledWith('a', {
        teacherScore: 90,
        teacherComment: 'Saját visszajelzés',
        scoreChangeReason: 'MANUAL_REVIEW',
        revision: 4,
    });
    fireEvent.click(screen.getByRole('button', { name: /^Módosítás: Anna/ }));
    fireEvent.click(await screen.findByRole('button', { name: 'Értékelés mentése' }));
    await waitFor(() =>
        expect(assignmentApi.gradeSession).toHaveBeenLastCalledWith('a', expect.objectContaining({ revision: 5 }))
    );
});

it('does not let a late reload from a closed dialog replace another students grading form', async () => {
    assignmentApi.getAssignmentSessions.mockResolvedValueOnce({ data: [row(), row('b', 60, 1)] });
    let finish;
    assignmentApi.getPublishedSession
        .mockResolvedValueOnce({ data: row() })
        .mockImplementationOnce(
            () =>
                new Promise(resolve => {
                    finish = resolve;
                })
        )
        .mockResolvedValueOnce({ data: row('b', 60, 1) });
    assignmentApi.gradeSession.mockRejectedValueOnce(conflict());
    mount();
    fireEvent.click(await screen.findByRole('button', { name: /^Módosítás: Anna/ }));
    let dialog = await screen.findByRole('dialog');
    fireEvent.click(within(dialog).getByRole('button', { name: 'Értékelés mentése' }));
    await within(dialog).findByRole('alert');
    fireEvent.click(within(dialog).getByRole('button', { name: 'Legfrissebb értékelés betöltése' }));
    fireEvent.click(within(dialog).getByRole('button', { name: 'Mégse' }));
    await waitFor(() => expect(screen.queryByRole('dialog')).not.toBeInTheDocument());
    fireEvent.click(screen.getByRole('button', { name: /^Módosítás: Béla/ }));
    dialog = await screen.findByRole('dialog');
    await act(async () => finish({ data: row('a', 99, 4) }));
    expect(dialog).toHaveAccessibleName('Dolgozat Értékelése: Béla');
    expect(within(dialog).getByLabelText('Végső Pontszám (%)')).toHaveValue(60);
    expect(within(dialog).queryByRole('region', { name: 'Legfrissebb értékelés' })).not.toBeInTheDocument();
});

it.each([
    ['ALL', 'Összes eredmény (5)', 5],
    ['SAVED', 'Csak a mentett értékelések (2)', 2],
    ['AUTOMATIC', 'Csak a gépi eredmények (3)', 3],
])('publishes the selected assignment-wide group after confirmation (%s)', async (mode, label, count) => {
    assignmentApi.getAssignmentSessions.mockResolvedValueOnce({
        data: [
            { ...row(), graded: false, gradeSaved: true },
            { ...row('b'), graded: false, teacherScore: null },
        ],
    });
    assignmentApi.getSubmissionSummary.mockResolvedValue({ data: { total: 5, average: 50, saved: 2, automatic: 3 } });
    assignmentApi.publishGrades.mockResolvedValue({ data: { published: count } });
    mount();

    expect(await screen.findByText('Értékelés mentve')).toBeInTheDocument();
    expect(screen.getByText('Átnézésre vár')).toBeInTheDocument();
    fireEvent.click(screen.getByRole('button', { name: 'Eredmények közzététele' }));
    fireEvent.click(screen.getByRole('button', { name: label }));
    const dialog = await screen.findByRole('dialog');
    expect(assignmentApi.publishGrades).not.toHaveBeenCalled();
    fireEvent.click(within(dialog).getByRole('button', { name: 'Közzététel' }));

    expect(await screen.findByText(`${count} eredmény közzétéve.`)).toBeInTheDocument();
    expect(assignmentApi.publishGrades).toHaveBeenCalledExactlyOnceWith('task', mode);
    await waitFor(() => expect(assignmentApi.getAssignmentSessions).toHaveBeenCalledTimes(2));
});
