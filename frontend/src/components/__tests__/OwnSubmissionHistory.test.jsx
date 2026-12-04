import { cleanup, fireEvent, render, screen, within } from '@testing-library/react';
import { afterEach, expect, it, vi } from 'vitest';
import OwnSubmissionHistory from '../OwnSubmissionHistory';
import { assignmentApi } from '../../services/assignmentApi';

vi.mock('../../services/assignmentApi', () => ({
    assignmentApi: { getOwnSubmissionHistory: vi.fn(), getPublishedSession: vi.fn() },
}));
afterEach(cleanup);

it('opens a prior submission read-only and shows its publication status', async () => {
    assignmentApi.getOwnSubmissionHistory.mockResolvedValue({
        data: { items: [{ sessionId: 'finished', assignmentTitle: 'Dolgozat', classroomName: 'Osztály',
            finishedAt: '2026-11-06T12:00:00Z' }] },
    });
    assignmentApi.getPublishedSession.mockResolvedValue({ data: { resultsAvailable: false } });
    render(<OwnSubmissionHistory userId="former-student" />);
    fireEvent.click(await screen.findByRole('button', { name: 'Dolgozat' }));
    const dialog = await screen.findByRole('dialog', { name: 'Dolgozat' });
    expect(await within(dialog).findByText('Az eredmény közzétételre vár.')).toBeInTheDocument();
    expect(assignmentApi.getPublishedSession).toHaveBeenCalledWith('finished', expect.any(AbortSignal));
});
