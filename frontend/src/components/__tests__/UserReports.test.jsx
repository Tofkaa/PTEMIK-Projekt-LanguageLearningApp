import { act, cleanup, fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import { MemoryRouter } from 'react-router-dom';
import { afterEach, beforeEach, expect, it, vi } from 'vitest';
import UserReports from '../../pages/UserReports';
import UserReportManager from '../admin/UserReportManager';
import api from '../../services/api';

vi.mock('../../services/api', () => ({ default: { get: vi.fn(), post: vi.fn(), put: vi.fn() } }));
const report = { reportId: '123', reference: 'LA-123', emailSubject: 'LanguageApp bejelentés [LA-123]',
    category: 'BUG', title: 'Nem ment', description: 'Nem ment a gomb.', status: 'DUE', emailExpected: true,
    createdAt: '2026-11-16T10:00:00Z', updatedAt: '2026-11-16T10:00:00Z', version: 0,
    reporterName: 'Tanuló', reporterTag: '1234', reporterEmail: 'learner@example.test', reporterId: 'learner' };
beforeEach(() => {
    vi.resetAllMocks();
    api.get.mockImplementation(async url => ({ data: url === '/reports/contact' ? { email: 'help@example.test' }
        : url === '/admin/reports/open-count' ? { open: 1 }
            : url === '/admin/reports/123' ? report : { items: [report], hasMore: false } }));
    api.post.mockResolvedValue({ data: report });
    api.put.mockResolvedValue({ data: { ...report, status: 'IN_PROGRESS', emailReceivedAt: '2026-11-16T11:00:00Z', version: 1 } });
});
afterEach(() => { vi.useRealTimers(); cleanup(); });

it('shows the saved reference and mailto subject only after report creation', async () => {
    render(<UserReports />);
    expect(screen.queryByRole('link', { name: 'E-mail írása' })).not.toBeInTheDocument();
    await screen.findByRole('checkbox', { name: 'További részleteket e-mailben is küldök' });
    fireEvent.change(screen.getByRole('textbox', { name: 'Rövid cím' }), { target: { value: 'Nem ment' } });
    fireEvent.change(screen.getByRole('textbox', { name: 'Leírás' }), { target: { value: 'Nem ment a gomb.' } });
    fireEvent.click(screen.getByRole('checkbox', { name: 'További részleteket e-mailben is küldök' }));
    fireEvent.click(screen.getByRole('button', { name: 'Bejelentés küldése' }));
    await waitFor(() => expect(api.post).toHaveBeenCalledWith('/reports', {
        category: 'OTHER', title: 'Nem ment', description: 'Nem ment a gomb.', emailExpected: true,
    }));
    expect(await screen.findByRole('link', { name: 'E-mail írása' })).toHaveAttribute('href',
        `mailto:help@example.test?subject=${encodeURIComponent(report.emailSubject)}`);
    expect(screen.getByText(/innen nem látjuk, hogy megérkezett-e/)).toBeInTheDocument();
});
it('works without a configured contact and does not offer email sending', async () => {
    api.get.mockImplementation(async url => ({ data: url === '/reports/contact' ? { email: null } : { items: [], hasMore: false } }));
    render(<UserReports />);
    await screen.findByText('Még nincs bejelentésed.');
    expect(screen.queryByRole('checkbox', { name: 'További részleteket e-mailben is küldök' })).not.toBeInTheDocument();
    fireEvent.change(screen.getByRole('textbox', { name: 'Rövid cím' }), { target: { value: 'Cím' } });
    fireEvent.change(screen.getByRole('textbox', { name: 'Leírás' }), { target: { value: 'Leírás' } });
    fireEvent.click(screen.getByRole('button', { name: 'Bejelentés küldése' }));
    await waitFor(() => expect(api.post).toHaveBeenCalledWith('/reports', expect.objectContaining({ emailExpected: false })));
    expect(await screen.findByText(/pontosan ez legyen a tárgy/)).toHaveTextContent(report.emailSubject);
    expect(screen.queryByRole('link', { name: 'E-mail írása' })).not.toBeInTheDocument();
});
it('confirms copied identifiers and subjects, with dismiss and automatic expiry', async () => {
    const writeText = vi.fn().mockResolvedValue(undefined);
    Object.defineProperty(navigator, 'clipboard', { configurable: true, value: { writeText } });
    render(<UserReports />);
    await screen.findByRole('button', { name: 'LA-123 e-mail-tárgyának másolása' });
    fireEvent.change(screen.getByRole('textbox', { name: 'Rövid cím' }), { target: { value: 'Cím' } });
    fireEvent.change(screen.getByRole('textbox', { name: 'Leírás' }), { target: { value: 'Leírás' } });
    fireEvent.click(screen.getByRole('button', { name: 'Bejelentés küldése' }));
    const identifier = await screen.findByRole('button', { name: 'Azonosító másolása' });
    fireEvent.click(identifier);
    expect(await screen.findByText('Azonosító vágólapra másolva.')).toBeInTheDocument();
    expect(writeText).toHaveBeenCalledWith(report.reference);
    fireEvent.click(screen.getByRole('button', { name: 'Close alert' }));
    expect(screen.queryByText('Azonosító vágólapra másolva.')).not.toBeInTheDocument();
    vi.useFakeTimers();
    await act(async () => { fireEvent.click(screen.getByRole('button', { name: 'Tárgy másolása' })); });
    expect(screen.getByText('E-mail tárgya vágólapra másolva.')).toBeInTheDocument();
    expect(writeText).toHaveBeenCalledWith(report.emailSubject);
    act(() => vi.advanceTimersByTime(4000));
    expect(screen.queryByText('E-mail tárgya vágólapra másolva.')).not.toBeInTheDocument();
    vi.useRealTimers();
});
it('lets an admin inspect the sender and update status and verified email receipt', async () => {
    render(<MemoryRouter><UserReportManager /></MemoryRouter>);
    expect(await screen.findByText('E-mailes kiegészítés várható')).toBeInTheDocument();
    expect(screen.getByText('learner@example.test')).toBeInTheDocument();
    expect(screen.getByRole('link', { name: 'Tanuló#1234' })).toHaveAttribute('href', '/profile/learner');
    fireEvent.click(screen.getByRole('button', { name: 'LA-123 megnyitása' }));
    expect(await screen.findByText('Nem ment a gomb.')).toBeInTheDocument();
    expect(within(screen.getByRole('dialog')).getByRole('link', { name: 'Tanuló#1234' }))
        .toHaveAttribute('href', '/profile/learner');
    expect(screen.getByText(/Fiókazonosító:/)).toHaveTextContent('learner');
    fireEvent.change(screen.getByRole('combobox', { name: 'Ügy állapota' }), { target: { value: 'IN_PROGRESS' } });
    fireEvent.click(screen.getByRole('checkbox', { name: 'E-mail beérkezett (postaládában ellenőrizve)' }));
    fireEvent.click(screen.getByRole('button', { name: 'Mentés' }));
    await waitFor(() => expect(api.put).toHaveBeenCalledWith('/admin/reports/123', { version: 0, status: 'IN_PROGRESS', emailReceived: true }));
});
