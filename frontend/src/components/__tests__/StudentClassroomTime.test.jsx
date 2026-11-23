import { act, cleanup, fireEvent, render, screen, within, waitFor } from '@testing-library/react';
import { MemoryRouter, Route, Routes } from 'react-router-dom';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import StudentClassroomDetail from '../StudentClassroomDetail';
import { assignmentApi } from '../../services/assignmentApi';

vi.mock('../../services/assignmentApi', () => ({
    assignmentApi: {
        getClassroomAssignments: vi.fn(),
        getMyAssignmentSessions: vi.fn(),
        getPublishedSession: vi.fn(),
        getStudentClassroomStatistics: vi.fn(),
    },
}));
vi.mock('../../services/classroomApi', () => ({
    classroomApi: { getMembers: vi.fn(async () => ({ data: [] })) },
}));
vi.mock('../../context/AuthContext', () => ({ useAuth: () => ({ user: { userId: 'student' } }) }));
vi.mock('../../context/NotificationContext', () => ({ useNotifications: () => ({ notifications: {} }) }));
vi.mock('../../utils/viewedStore', () => ({ getUnseenIds: () => [], markAsViewed: vi.fn() }));
vi.mock('../ExercisePreviewCard', () => ({ default: () => null }));

const start = new Date('2026-10-16T16:18:00Z').getTime();

async function openClassroom() {
    await act(async () => {
        render(
            <MemoryRouter initialEntries={['/classrooms/test']}>
                <Routes>
                    <Route path="/classrooms/:id" element={<StudentClassroomDetail />} />
                </Routes>
            </MemoryRouter>
        );
    });
}

describe('scheduled classroom assignment', () => {
    beforeEach(() => {
        vi.useFakeTimers();
        vi.setSystemTime(start - 1000);
        assignmentApi.getClassroomAssignments.mockResolvedValue({
            data: [
                {
                    assignmentId: 'assignment',
                    title: 'TimeZoneTest',
                    availableFrom: new Date(start).toISOString(),
                    availableUntil: new Date(start + 60_000).toISOString(),
                    attemptsUsed: 0,
                    test: true,
                    completed: false,
                },
            ],
        });
        assignmentApi.getStudentClassroomStatistics.mockResolvedValue({ data: null });
        assignmentApi.getPublishedSession.mockResolvedValue({
            data: { resultsAvailable: true, finalScore: 75, teacherScore: 80, answers: [] },
        });
    });

    afterEach(() => {
        cleanup();
        vi.useRealTimers();
        vi.clearAllMocks();
    });

    it.each([
        [true, true, 1, false, true],
        [false, false, 1, false, true],
        [true, false, 1, false, false],
        [true, false, 1, true, true],
        [true, true, 0, false, false],
    ])(
        'result access follows publication policy (test=%s, feedback=%s, attempts=%s, graded=%s)',
        async (test, hasFeedback, attemptsUsed, hasGradedSession, visible) => {
            vi.useRealTimers();
            assignmentApi.getClassroomAssignments.mockResolvedValue({
                data: [
                    {
                        assignmentId: 'assignment',
                        title: 'Result',
                        completed: true,
                        test,
                        hasFeedback,
                        attemptsUsed,
                        hasGradedSession,
                    },
                ],
            });
            await openClassroom();
            fireEvent.click(screen.getByRole('tab', { name: /Elvégzett|Lejárt/ }));
            expect(screen.queryByRole('button', { name: 'Eredmény megtekintése: Result' }) !== null).toBe(visible);
            if (!visible) expect(screen.getByRole('button', { name: 'Eredmény (Hamarosan)' })).toBeDisabled();
        }
    );

    it('shows a publication notice instead of null scores or a hidden answer from another attempt', async () => {
        vi.useRealTimers();
        assignmentApi.getClassroomAssignments.mockResolvedValue({
            data: [{ assignmentId: 'assignment', title: 'Result', completed: true, hasGradedSession: true }],
        });
        assignmentApi.getMyAssignmentSessions.mockResolvedValue({
            data: [
                { sessionId: 'pending', resultsAvailable: false, finalScore: null, teacherScore: null, answers: [] },
                { sessionId: 'published', resultsAvailable: true, finalScore: 75, teacherScore: 80, answers: [] },
            ],
        });
        await openClassroom();
        fireEvent.click(screen.getByRole('tab', { name: /Elvégzett|Lejárt/ }));
        await act(async () => fireEvent.click(screen.getByRole('button', { name: 'Eredmény megtekintése: Result' })));
        const modal = screen.getByRole('dialog');
        expect(within(modal).getByText(/tanári közzététel után/)).toHaveAttribute('role', 'status');
        expect(within(modal).getAllByText(/Gép:/)).toHaveLength(1);
        expect(within(modal).getByText('Gép: 75%')).toBeInTheDocument();
        expect(assignmentApi.getPublishedSession).toHaveBeenCalledExactlyOnceWith('published', expect.any(AbortSignal));
    });

    it.each([
        [true, null, 'Közzétett gépi pont: 100%'],
        [false, null, 'Gép: 100%'],
        [true, 0, 'Gép: 100%'],
    ])('shows the available scores (published=%s, teacher score=%s)', async (graded, teacherScore, machineLabel) => {
        vi.useRealTimers();
        assignmentApi.getClassroomAssignments.mockResolvedValue({
            data: [
                {
                    assignmentId: 'assignment',
                    title: 'Result',
                    completed: true,
                    hasGradedSession: true,
                },
            ],
        });
        const result = { resultsAvailable: true, graded, finalScore: 100, teacherScore, answers: [] };
        assignmentApi.getMyAssignmentSessions.mockResolvedValue({ data: [{ sessionId: 'result', ...result }] });
        assignmentApi.getPublishedSession.mockResolvedValue({ data: result });
        await openClassroom();
        fireEvent.click(screen.getByRole('tab', { name: /Elvégzett|Lejárt/ }));
        await act(async () => fireEvent.click(screen.getByRole('button', { name: 'Eredmény megtekintése: Result' })));
        const modal = within(screen.getByRole('dialog'));
        expect(modal.getByText(machineLabel)).toBeInTheDocument();
        if (teacherScore == null) {
            expect(modal.queryByText(/^Tanár:/)).not.toBeInTheDocument();
        } else {
            expect(modal.getByText('Tanár: 0%')).toBeInTheDocument();
        }
    });

    it('automatically shows published answers and loads the next page without an extra answer button', async () => {
        vi.useRealTimers();
        assignmentApi.getClassroomAssignments.mockResolvedValue({
            data: [{ assignmentId: 'assignment', title: 'Result', completed: true, hasGradedSession: true }],
        });
        assignmentApi.getMyAssignmentSessions.mockImplementation(async (_id, params) => ({
            data: {
                items: [{ sessionId: params.cursor ? 'second' : 'first', resultsAvailable: true }],
                nextCursor: params.cursor ? null : 'more',
            },
        }));
        assignmentApi.getPublishedSession.mockImplementation(async id => ({
            data: {
                resultsAvailable: true,
                finalScore: 100,
                teacherScore: 100,
                answers: [{ question: `${id} question`, studentAnswer: `${id} answer`, correct: true }],
            },
        }));
        await openClassroom();
        fireEvent.click(screen.getByRole('tab', { name: /Elvégzett|Lejárt/ }));
        fireEvent.click(screen.getByRole('button', { name: 'Eredmény megtekintése: Result' }));
        await screen.findByText('first answer');
        expect(screen.queryByRole('button', { name: /Válaszok betöltése/ })).not.toBeInTheDocument();
        fireEvent.click(
            within(screen.getByRole('navigation', { name: 'Próbálkozások lapozása felül' })).getByRole('button', {
                name: 'Következő oldal',
            })
        );
        await screen.findByText('second answer');
        expect(screen.queryByText('first answer')).not.toBeInTheDocument();
        expect(assignmentApi.getPublishedSession).toHaveBeenCalledTimes(2);
    });

    it('offers answer retry only after a failed automatic load and keeps other published answers visible', async () => {
        vi.useRealTimers();
        assignmentApi.getClassroomAssignments.mockResolvedValue({
            data: [{ assignmentId: 'assignment', title: 'Result', completed: true, hasGradedSession: true }],
        });
        assignmentApi.getMyAssignmentSessions.mockResolvedValue({
            data: {
                items: [
                    { sessionId: 'failed', resultsAvailable: true },
                    { sessionId: 'good', resultsAvailable: true },
                ],
            },
        });
        assignmentApi.getPublishedSession.mockRejectedValueOnce(new Error('offline')).mockResolvedValue({
            data: {
                resultsAvailable: true,
                finalScore: 100,
                teacherScore: 100,
                answers: [{ question: 'Question', studentAnswer: 'Visible answer', correct: true }],
            },
        });
        await openClassroom();
        fireEvent.click(screen.getByRole('tab', { name: /Elvégzett|Lejárt/ }));
        fireEvent.click(screen.getByRole('button', { name: 'Eredmény megtekintése: Result' }));
        const retry = await screen.findByRole('button', { name: 'Válaszok újrapróbálása: 1. próbálkozás' });
        expect(screen.getByText('Visible answer')).toBeInTheDocument();
        fireEvent.click(retry);
        await waitFor(() => expect(screen.getAllByText('Visible answer')).toHaveLength(2));
        expect(screen.queryByRole('button', { name: /Válaszok újrapróbálása/ })).not.toBeInTheDocument();
        expect(assignmentApi.getPublishedSession).toHaveBeenCalledTimes(3);
    });

    it.each(['Ablak bezárása', 'Bezárás'])(
        'aborts pending answer work via %s and ignores the late response',
        async closeLabel => {
            vi.useRealTimers();
            assignmentApi.getClassroomAssignments.mockResolvedValue({
                data: [{ assignmentId: 'assignment', title: 'Result', completed: true, hasGradedSession: true }],
            });
            assignmentApi.getMyAssignmentSessions.mockResolvedValue({
                data: { items: [{ sessionId: 'pending', resultsAvailable: true }] },
            });
            let finish;
            assignmentApi.getPublishedSession.mockImplementationOnce(
                () =>
                    new Promise(resolve => {
                        finish = resolve;
                    })
            );
            await openClassroom();
            fireEvent.click(screen.getByRole('tab', { name: /Elvégzett|Lejárt/ }));
            fireEvent.click(screen.getByRole('button', { name: 'Eredmény megtekintése: Result' }));
            await waitFor(() => expect(assignmentApi.getPublishedSession).toHaveBeenCalledTimes(1));
            const signal = assignmentApi.getPublishedSession.mock.calls[0][1];
            fireEvent.click(screen.getByRole('button', { name: closeLabel, exact: true }));
            expect(signal.aborted).toBe(true);
            await act(async () => finish({ data: { resultsAvailable: true, answers: [{ question: 'Late answer' }] } }));
            expect(screen.queryByText('Late answer')).not.toBeInTheDocument();
        }
    );

    it('enables starting at the scheduled instant without reloading or refetching', async () => {
        await openClassroom();
        expect(screen.getByRole('button', { name: 'Még nem elérhető: TimeZoneTest' })).toBeDisabled();
        const requests = assignmentApi.getClassroomAssignments.mock.calls.length;

        act(() => vi.advanceTimersByTime(1000));

        expect(screen.getByRole('button', { name: 'Indítás: TimeZoneTest' })).toBeEnabled();
        expect(assignmentApi.getClassroomAssignments).toHaveBeenCalledTimes(requests);

        act(() => vi.advanceTimersByTime(60_000));
        expect(screen.queryByRole('button', { name: 'Indítás: TimeZoneTest' })).not.toBeInTheDocument();
        expect(screen.getByText('Nincs aktív feladatod.')).toBeInTheDocument();
    });

    it.each(['focus', 'visibilitychange'])('updates immediately on %s after the tab was inactive', async eventName => {
        await openClassroom();
        expect(screen.getByRole('button', { name: 'Még nem elérhető: TimeZoneTest' })).toBeDisabled();

        act(() => {
            vi.setSystemTime(start);
            (eventName === 'focus' ? window : document).dispatchEvent(new Event(eventName));
        });

        expect(screen.getByRole('button', { name: 'Indítás: TimeZoneTest' })).toBeEnabled();
    });

    it.each([false, true])(
        'keeps an ongoing late-enabled attempt visible after the deadline (previous completion=%s)',
        async completed => {
            vi.setSystemTime(start + 120000);
            assignmentApi.getClassroomAssignments.mockResolvedValue({
                data: [
                    {
                        assignmentId: 'assignment',
                        title: 'Late test',
                        completed,
                        attemptsUsed: completed ? 1 : 0,
                        availableUntil: new Date(start + 60000).toISOString(),
                        allowLateSubmission: true,
                        ongoingSessionId: 'ongoing',
                    },
                ],
            });
            await openClassroom();
            expect(screen.getByRole('button', { name: 'Folytatás: Late test' })).toBeEnabled();
        }
    );

    it('does not offer a new late attempt when there is no ongoing session', async () => {
        vi.setSystemTime(start + 120000);
        assignmentApi.getClassroomAssignments.mockResolvedValue({
            data: [
                {
                    assignmentId: 'assignment',
                    title: 'Expired test',
                    completed: false,
                    attemptsUsed: 0,
                    availableUntil: new Date(start + 60000).toISOString(),
                    allowLateSubmission: true,
                },
            ],
        });
        await openClassroom();
        expect(screen.queryByRole('button', { name: 'Indítás: Expired test' })).not.toBeInTheDocument();
    });
});

it('shows the server actionable count independently of historical completion', async () => {
    vi.useRealTimers();
    assignmentApi.getClassroomAssignments.mockResolvedValue({ data: [] });
    assignmentApi.getStudentClassroomStatistics.mockResolvedValue({
        data: { completedCount: 2, totalAssignments: 9, remainingCount: 1, myAverage: 50, classAverage: 60 },
    });
    await openClassroom();
    fireEvent.click(screen.getByRole('tab', { name: /Saját Statisztikám/ }));
    expect(await screen.findByText('Még 1 feladat vár rád!')).toBeInTheDocument();
    expect(screen.getByText('2 / 9')).toBeInTheDocument();
    cleanup();
});
