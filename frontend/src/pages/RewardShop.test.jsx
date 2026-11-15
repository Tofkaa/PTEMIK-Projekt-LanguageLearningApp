import { act, fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import { beforeEach, expect, it, vi } from 'vitest';
import { MemoryRouter } from 'react-router-dom';
import api from '../services/api';
import RewardShop from './RewardShop';

vi.mock('../services/api', () => ({ default: { get: vi.fn(), post: vi.fn(), put: vi.fn() } }));
vi.mock('../context/AuthContext', () => ({ useAuth: () => ({ user: { userId: 'learner' } }) }));

const frame = {
    id: 'blue', kind: 'FRAME', name: 'Kék kör', description: 'Vékony keret.', price: 30, active: true,
    appearance: { color: '#1876c6', accent: '#58b7ed', pattern: 'SOLID' },
};
const background = {
    id: 'wave', kind: 'BACKGROUND', name: 'Hullámok', description: 'Lágy minta.', price: 120, active: true,
    appearance: { color: '#215a68', accent: '#75c4be', pattern: 'WAVES' },
};
const entry = (item, owned = false, equipped = false) => ({ item, owned, equipped });
const shop = (balance, items, biography = null) => ({ data: { balance, items, biography } });
const open = () => render(<MemoryRouter><RewardShop /></MemoryRouter>);

beforeEach(() => vi.resetAllMocks());

it('loads a preview, requires confirmation again for a changed price and shows the new ownership', async () => {
    const changed = { ...frame, price: 40 };
    api.get.mockResolvedValueOnce(shop(100, [entry(frame), entry(background)]))
        .mockResolvedValueOnce(shop(100, [entry(changed), entry(background)]))
        .mockResolvedValueOnce(shop(60, [entry(changed, true)]));
    api.post.mockRejectedValueOnce({ response: { status: 409, data: { status: 'PRICE_CHANGED', price: 40, balance: 100 } } })
        .mockResolvedValueOnce({ data: { status: 'PURCHASED', price: 40, balance: 60 } });
    const { container } = open();
    expect(screen.getByRole('status')).toHaveTextContent('betöltése');
    const buy = await screen.findByRole('button', { name: 'Kék kör megvásárlása' });
    expect(screen.getByRole('button', { name: 'Hullámok megvásárlása' })).toBeDisabled();
    expect(container.querySelector('.cosmetic-pattern-waves')).toBeVisible();
    fireEvent.click(buy);
    const dialog = screen.getByRole('dialog', { name: 'Kék kör' });
    expect(dialog.querySelector('.cosmetic-avatar.cosmetic-pattern-solid')).toBeVisible();
    fireEvent.click(within(dialog).getByRole('button', { name: 'Megerősítés · 30 RP' }));
    const newConfirmation = await within(dialog).findByRole('button', { name: 'Megerősítés · 40 RP' });
    await waitFor(() => expect(newConfirmation).toBeEnabled());
    expect(api.post).toHaveBeenCalledTimes(1);
    fireEvent.click(newConfirmation);
    expect(await screen.findByRole('button', { name: 'Kék kör beállítása' })).toBeVisible();
    expect(screen.getByText('Egyenleg: 60 RP')).toBeVisible();
    fireEvent.click(screen.getByRole('button', { name: 'Sikerüzenet bezárása' }));
    expect(screen.queryByText('Sikeres vásárlás.')).not.toBeInTheDocument();
    expect(api.post).toHaveBeenNthCalledWith(2, '/rewards/shop/blue/purchase', { price: 40 }, { skipGlobalError: true });
});

it('equips a suspended owned frame and edits the unlocked biography', async () => {
    const suspended = { ...frame, active: false };
    const bio = { text: '', visibility: 'HIDDEN' };
    api.get.mockResolvedValueOnce(shop(5, [entry(suspended, true)], bio))
        .mockResolvedValue(shop(5, [entry(suspended, true, true)], bio));
    api.put.mockResolvedValue({});
    open();
    fireEvent.click(await screen.findByRole('button', { name: 'Kék kör beállítása' }));
    expect(await screen.findByRole('button', { name: 'Kék kör levétele' })).toBeVisible();
    expect(api.put).toHaveBeenCalledWith('/rewards/equipment', { kind: 'FRAME', itemId: 'blue' }, { skipGlobalError: true });
    const input = screen.getByRole('textbox', { name: 'Bemutatkozás' });
    fireEvent.change(input, { target: { value: 'x'.repeat(161) } });
    expect(screen.getByRole('button', { name: 'Bemutatkozás mentése' })).toBeDisabled();
    fireEvent.change(input, { target: { value: 'Szia!' } });
    fireEvent.change(screen.getByLabelText('Láthatóság'), { target: { value: 'FRIENDS' } });
    vi.useFakeTimers();
    try {
        await act(async () => fireEvent.click(screen.getByRole('button', { name: 'Bemutatkozás mentése' })));
        expect(screen.getByText('A bemutatkozást mentettük.')).toBeVisible();
        await act(async () => vi.advanceTimersByTimeAsync(10000));
        expect(screen.queryByText('A bemutatkozást mentettük.')).not.toBeInTheDocument();
    } finally {
        vi.useRealTimers();
    }
    expect(api.put).toHaveBeenCalledWith('/rewards/biography', { text: 'Szia!', visibility: 'FRIENDS' }, { skipGlobalError: true });
});
