import { fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import { expect, it, vi } from 'vitest';
import api from '../../services/api';
import RewardCatalogManager from './RewardCatalogManager';

vi.mock('../../services/api', () => ({ default: { get: vi.fn(), post: vi.fn(), put: vi.fn(), patch: vi.fn() } }));

it('creates an appearance variant, edits its price and sends versioned suspension and restoration', async () => {
    let items = [];
    api.get.mockImplementation(async () => ({ data: items }));
    api.post.mockImplementation(async (_, input) => {
        items = [{ ...input, id: 'variant', active: true }];
        return { data: items[0] };
    });
    api.put.mockImplementation(async (_, input) => {
        items = [{ ...items[0], ...input, revision: 1 }];
        return { data: items[0] };
    });
    api.patch.mockImplementation(async (_, input) => {
        items = [{ ...items[0], active: input.active, revision: input.revision + 1 }];
        return { data: items[0] };
    });
    render(<RewardCatalogManager />);
    await screen.findByText('A kínálat üres.');
    fireEvent.click(screen.getByRole('button', { name: 'Új bolti elem' }));
    const dialog = screen.getByRole('dialog');
    fireEvent.change(within(dialog).getByLabelText('Típus'), { target: { value: 'BACKGROUND' } });
    fireEvent.change(within(dialog).getByLabelText('Név'), { target: { value: 'Zöld hullám' } });
    fireEvent.change(within(dialog).getByLabelText('Minta'), { target: { value: 'WAVES' } });
    expect(dialog.querySelector('.cosmetic-pattern-waves')).toBeVisible();
    fireEvent.click(within(dialog).getByRole('button', { name: 'Mentés' }));
    fireEvent.click(await screen.findByRole('button', { name: 'Zöld hullám szerkesztése' }));
    fireEvent.change(screen.getByLabelText('Ár (RP)'), { target: { value: '75' } });
    fireEvent.click(screen.getByRole('button', { name: 'Mentés' }));
    expect(await screen.findByText(/75 RP/)).toBeVisible();
    fireEvent.click(screen.getByRole('button', { name: 'Zöld hullám felfüggesztése' }));
    fireEvent.click(await screen.findByRole('button', { name: 'Zöld hullám visszaállítása' }));
    await waitFor(() => expect(api.patch).toHaveBeenCalledTimes(2));
    expect(api.patch).toHaveBeenNthCalledWith(1, '/admin/reward-catalog/variant/availability',
        { active: false, revision: 1 }, { skipGlobalError: true });
    expect(api.patch).toHaveBeenNthCalledWith(2, '/admin/reward-catalog/variant/availability',
        { active: true, revision: 2 }, { skipGlobalError: true });
});
