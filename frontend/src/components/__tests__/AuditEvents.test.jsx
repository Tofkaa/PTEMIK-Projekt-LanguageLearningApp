import { cleanup, fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import { afterEach, expect, it, vi } from 'vitest';
import AuditEvents from '../admin/AuditEvents';
import api from '../../services/api';

vi.mock('../../services/api', () => ({ default: { get: vi.fn(), post: vi.fn() } }));

afterEach(() => {
    cleanup();
    vi.resetAllMocks();
    vi.restoreAllMocks();
    vi.unstubAllGlobals();
});

const event = {
    eventId: '11eb8d06-2316-4f7e-91ea-93e30c4b3e02',
    actorId: '852fcd22-1187-4d10-b688-5bc82ef32573',
    occurredAt: '2026-11-11T10:30:00Z',
    action: 'ROLE_CHANGED',
    objectType: 'ACCOUNT',
    objectId: 'eb1cc741-67ef-4a97-84d5-5c56ab05b841',
    outcome: 'SUCCEEDED',
};
const from = '2026-11-11T08:00';
const until = '2026-11-11T18:00';
const filters = {
    from: new Date(from).toISOString(),
    until: new Date(until).toISOString(),
    actorId: event.actorId,
    action: event.action,
    objectType: event.objectType,
    objectId: event.objectId,
};
const change = (label, value) => fireEvent.change(screen.getByLabelText(label), { target: { value } });
const exportName = 'Szűrt események exportálása';

it('shows where and what an account requested from external translation', async () => {
    const translated = {
        ...event,
        action: 'DICTIONARY_PROVIDER_REQUEST',
        objectType: 'EXTERNAL_TRANSLATION',
        objectId: null,
        after: {
            source: 'PERSONAL_CARD',
            queries: ['green apple'],
            provider: 'GOOGLE_TRANSLATE',
            sourceLanguage: 'en',
            targetLanguage: 'hu',
            requestedAt: event.occurredAt,
            network: 'network-fingerprint',
            requestId: 'http-request-id',
        },
    };
    api.get.mockImplementation(async path => {
        if (path === '/admin/audit/events') return { data: { items: [translated] } };
        if (path === `/admin/audit/events/${event.eventId}`) return { data: translated };
        return { data: {} };
    });
    render(<AuditEvents />);
    fireEvent.click(await screen.findByRole('button', { name: 'Megtekintés' }));
    const dialog = await screen.findByRole('dialog', { name: 'Külső fordító hívása' });
    expect(await within(dialog).findByText('Szótárhub, saját kártya')).toBeInTheDocument();
    expect(within(dialog).getByText('green apple')).toBeInTheDocument();
    expect(within(dialog).getByText('network-fingerprint')).toBeInTheDocument();
    expect(within(dialog).getByText('http-request-id')).toBeInTheDocument();
});

it.each([false, true])('filters and reads an audit event and respects export access (%s)', async allowed => {
    api.get.mockImplementation(async path => {
        if (path === '/admin/audit/events') return { data: { items: [event] } };
        if (path === '/admin/audit/export-access') return { data: { allowed } };
        if (path === '/admin/audit/filter-options') return { data: {
            actorSystem: ['SYSTEM_JOB'], action: ['ROLE_CHANGED'], objectType: ['ACCOUNT'],
        } };
        if (path === `/admin/audit/events/${event.eventId}`) {
            return { data: { ...event, before: { role: 'STUDENT' }, after: { role: 'TEACHER' }, reason: 'Ellenőrzött kérelem' } };
        }
        throw new Error('Unexpected audit request');
    });
    render(<AuditEvents />);
    await screen.findByRole('row', { name: /ROLE_CHANGED/ });
    expect(screen.getByRole('navigation', { name: 'Auditesemények lapozása felül' })).toBeInTheDocument();
    expect(screen.getByRole('navigation', { name: 'Auditesemények lapozása' })).toBeInTheDocument();
    expect(screen.getByLabelText('Műveletkód').list.options[0].value).toBe('ROLE_CHANGED');
    expect(api.get).toHaveBeenCalledWith('/admin/audit/export-access', { signal: expect.any(AbortSignal) });
    if (allowed) expect(screen.getByRole('button', { name: exportName })).toBeDisabled();

    change('Időszak kezdete', from);
    change('Időszak vége', until);
    change('Végrehajtó azonosítója', event.actorId);
    change('Műveletkód', event.action);
    change('Objektumtípus', event.objectType);
    change('Objektum azonosítója', event.objectId);
    expect(api.get.mock.calls.filter(([path]) => path === '/admin/audit/events')).toHaveLength(1);

    fireEvent.click(screen.getByRole('button', { name: 'Szűrés' }));
    await waitFor(() => expect(api.get).toHaveBeenCalledWith('/admin/audit/events', {
        params: { ...filters, cursor: undefined, limit: 25 }, signal: expect.any(AbortSignal),
    }));

    fireEvent.click(await screen.findByRole('button', { name: 'Megtekintés' }));
    const detail = await screen.findByRole('dialog', { name: event.action });
    expect(await within(detail).findByText('Ellenőrzött kérelem')).toBeInTheDocument();
    expect(within(detail).getByText(/"role": "STUDENT"/)).toBeInTheDocument();
    expect(within(detail).getByText(/"role": "TEACHER"/)).toBeInTheDocument();
    expect(api.get).toHaveBeenCalledWith(`/admin/audit/events/${event.eventId}`, { signal: expect.any(AbortSignal) });
    fireEvent.click(within(detail).getByRole('button', { name: 'Bezárás' }));
    await waitFor(() => expect(screen.queryByRole('dialog')).not.toBeInTheDocument());

    if (!allowed) {
        expect(screen.queryByRole('button', { name: exportName })).not.toBeInTheDocument();
        expect(api.post).not.toHaveBeenCalled();
        return;
    }

    const exportButton = screen.getByRole('button', { name: exportName });
    expect(exportButton).toBeEnabled();
    change('Időszak kezdete', '2026-11-11T09:00');
    expect(exportButton).toBeDisabled();
    fireEvent.click(exportButton);
    expect(api.post).not.toHaveBeenCalled();
    change('Időszak kezdete', from);
    expect(exportButton).toBeEnabled();

    const create = vi.fn(() => 'blob:audit-export');
    const revoke = vi.fn();
    vi.stubGlobal('URL', class extends URL {
        static createObjectURL = create;
        static revokeObjectURL = revoke;
    });
    vi.spyOn(HTMLAnchorElement.prototype, 'click').mockImplementation(() => {});
    api.post.mockResolvedValue({ data: { formatVersion: 1, filters, events: [event] } });
    fireEvent.click(exportButton);
    expect(api.post).toHaveBeenCalledExactlyOnceWith('/admin/audit/export', null, { params: filters });
    await waitFor(() => expect(create).toHaveBeenCalledWith(expect.any(Blob)));
    await waitFor(() => expect(revoke).toHaveBeenCalledWith('blob:audit-export'), { timeout: 2000 });
});

it('uses one page state for both pagers and keeps manual search when suggestions fail', async () => {
    api.get.mockImplementation(async (path, config) => {
        if (path === '/admin/audit/filter-options') throw new Error('unavailable');
        if (path === '/admin/audit/export-access') return { data: { allowed: false } };
        if (path === '/admin/audit/events') return { data: config.params.cursor
            ? { items: [{ ...event, eventId: 'second', action: 'SECOND_ACTION' }] }
            : { items: [event], nextCursor: 'page-2' } };
        throw new Error('Unexpected audit request');
    });
    render(<AuditEvents />);
    await screen.findByRole('row', { name: /ROLE_CHANGED/ });
    const top = screen.getByRole('navigation', { name: 'Auditesemények lapozása felül' });
    const bottom = screen.getByRole('navigation', { name: 'Auditesemények lapozása' });
    fireEvent.click(within(top).getByRole('button', { name: 'Következő oldal' }));
    await screen.findByRole('row', { name: /SECOND_ACTION/ });
    expect(within(top).getByText(/2. oldal/)).toBeInTheDocument();
    expect(within(bottom).getByText(/2. oldal/)).toBeInTheDocument();
    fireEvent.click(within(bottom).getByRole('button', { name: 'Előző oldal' }));
    await screen.findByRole('row', { name: /ROLE_CHANGED/ });
    change('Műveletkód', 'ROLE');
    fireEvent.click(screen.getByRole('button', { name: 'Szűrés' }));
    await waitFor(() => expect(api.get).toHaveBeenCalledWith('/admin/audit/events', {
        params: { action: 'ROLE', cursor: undefined, limit: 25 }, signal: expect.any(AbortSignal),
    }));
    expect(within(top).getByText(/1. oldal/)).toBeInTheDocument();
});
