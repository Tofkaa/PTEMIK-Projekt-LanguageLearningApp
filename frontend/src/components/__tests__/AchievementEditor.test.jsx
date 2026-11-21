import { act, cleanup, fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import { afterEach, expect, it, vi } from 'vitest';
import AchievementManager from '../admin/AchievementManager';
import AdminContentFeedback from '../admin/AdminContentFeedback';
import { adminApi } from '../../services/adminApi';

vi.mock('../../services/adminApi', () => ({
    adminApi: { getAllAchievements: vi.fn(), previewAchievements: vi.fn(), importAchievements: vi.fn(), editAchievement: vi.fn() },
}));
afterEach(() => {
    cleanup();
    vi.useRealTimers();
    vi.unstubAllGlobals();
    vi.restoreAllMocks();
    vi.clearAllMocks();
});

it('downloads the same achievement list accepted by the existing file import', async () => {
    adminApi.getAllAchievements.mockResolvedValue({ data: [] });
    adminApi.importAchievements.mockResolvedValue({});
    adminApi.previewAchievements.mockImplementation(async items => ({
        data: items.map(item => ({ ...item, active: true, rewardPoints: 10 })),
    }));
    const createUrl = vi.fn().mockReturnValue('blob:awards');
    vi.stubGlobal('URL', Object.assign(class extends URL {}, { createObjectURL: createUrl, revokeObjectURL: vi.fn() }));
    vi.spyOn(HTMLAnchorElement.prototype, 'click').mockImplementation(() => {});
    render(<AchievementManager />);
    fireEvent.click(screen.getByRole('button', { name: 'Vizuális szerkesztő' }));
    const fill = (label, value) => fireEvent.change(screen.getByLabelText(label), { target: { value } });
    expect(screen.queryByLabelText('Küszöbérték')).not.toBeInTheDocument();
    fill('Név', 'Szorgalmas tanuló');
    fill('Leírás', 'Végezz el tíz leckét.');
    fireEvent.click(screen.getByRole('button', { name: 'Érem' }));
    fill('Megszerzés feltétele', 'LESSON_COUNT');
    fill('Küszöbérték', '10');
    fireEvent.click(screen.getByRole('button', { name: 'JSON letöltése' }));
    expect(adminApi.importAchievements).not.toHaveBeenCalled();
    const blob = createUrl.mock.calls[0][0];
    const items = [{ name: 'Szorgalmas tanuló', description: 'Végezz el tíz leckét.', iconUrl: 'svg:medal',
        criteria: { type: 'LESSON_COUNT', target: 10 } }];
    const check = screen.getByRole('button', { name: 'Ellenőrzés és előnézet' });
    fireEvent.click(check);
    let save = await screen.findByRole('button', { name: 'Ellenőrzött kitüntetések mentése' });
    expect(adminApi.previewAchievements).toHaveBeenNthCalledWith(1, items);
    expect(adminApi.importAchievements).not.toHaveBeenCalled();
    expect(screen.getByRole('region', { name: 'Kitüntetések előnézete' })).toHaveTextContent('10 RP megszerzéskor');
    fill('Küszöbérték', '11');
    expect(save).not.toBeInTheDocument();
    fill('Küszöbérték', '10');
    fireEvent.click(check);
    save = await screen.findByRole('button', { name: 'Ellenőrzött kitüntetések mentése' });
    fireEvent.click(save);
    await waitFor(() => expect(adminApi.importAchievements).toHaveBeenNthCalledWith(1, items));
    await screen.findByText('Kitüntetések sikeresen mentve.');

    fireEvent.change(screen.getByLabelText('Kitüntetések JSON-fájlja'), {
        target: { files: [new File([blob], 'kituntetesek.json')] },
    });
    fireEvent.click(screen.getByRole('button', { name: 'JSON ellenőrzése és előnézet' }));
    expect(await screen.findByRole('button', { name: 'Ellenőrzött kitüntetések mentése' })).toBeInTheDocument();
    expect(adminApi.previewAchievements).toHaveBeenNthCalledWith(3, items);
    expect(adminApi.importAchievements).toHaveBeenCalledTimes(1);
});

it.each([{ error: 'Hibás adat' }, { success: 'Mentve' }])('automatically dismisses an editor notification', message => {
    vi.useFakeTimers();
    const dismiss = vi.fn();
    render(<AdminContentFeedback {...message} onDismiss={dismiss} />);
    act(() => vi.advanceTimersByTime(14000));
    expect(dismiss).toHaveBeenCalledTimes(1);
});

it('edits the existing award’s appearance without importing a new award', async () => {
    const award = { achievementId: 'award', name: 'Első lecke', description: 'Egy lecke', iconUrl: '🏅',
        criteria: { type: 'FIRST_LESSON' }, active: true };
    adminApi.getAllAchievements.mockResolvedValue({ data: [award] });
    adminApi.editAchievement.mockResolvedValue({ data: { ...award, name: 'Kezdő lépés', iconUrl: 'svg:star' } });
    render(<AchievementManager />);
    fireEvent.click(await screen.findByRole('button', { name: 'Szerkesztés: Első lecke' }));
    const dialog = await screen.findByRole('dialog', { name: 'Kitüntetés szerkesztése' });
    fireEvent.change(within(dialog).getByLabelText('Név'), { target: { value: 'Kezdő lépés' } });
    fireEvent.click(within(dialog).getByRole('button', { name: 'Csillag' }));
    fireEvent.click(within(dialog).getByRole('button', { name: 'Módosítások mentése' }));
    await screen.findByRole('button', { name: 'Szerkesztés: Kezdő lépés' });
    expect(adminApi.editAchievement).toHaveBeenCalledExactlyOnceWith('award', {
        expected: { name: 'Első lecke', description: 'Egy lecke', iconUrl: '🏅' },
        value: { name: 'Kezdő lépés', description: 'Egy lecke', iconUrl: 'svg:star' },
    });
    expect(adminApi.importAchievements).not.toHaveBeenCalled();
});
