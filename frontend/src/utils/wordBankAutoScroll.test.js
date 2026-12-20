import { afterEach, beforeEach, expect, it, vi } from 'vitest';
import { startWordBankAutoScroll } from './wordBankAutoScroll';

beforeEach(() => {
    vi.useFakeTimers();
    vi.stubGlobal('requestAnimationFrame', callback => setTimeout(callback, 16));
    vi.stubGlobal('cancelAnimationFrame', timer => clearTimeout(timer));
});
afterEach(() => {
    document.body.replaceChildren();
    vi.restoreAllMocks();
    vi.useRealTimers();
    vi.unstubAllGlobals();
});
function fixture(top = 50) {
    const parent = document.createElement('div'),
        root = document.createElement('fieldset');
    parent.style.overflowY = 'auto';
    parent.append(root);
    document.body.append(parent);
    Object.defineProperties(parent, { scrollHeight: { value: 500 }, clientHeight: { value: 200 } });
    parent.getBoundingClientRect = () => ({ top: 100, bottom: 300, left: 0, right: 300 });
    parent.scrollTop = top;
    return { parent, root };
}
it('scrolls a modal or other scrollable ancestor near its edge while the pointer is held still', () => {
    const { parent, root } = fixture(),
        changed = vi.fn();
    const stop = startWordBankAutoScroll(root, 150, 290, changed);
    vi.advanceTimersByTime(48);
    expect(parent.scrollTop).toBeGreaterThan(50);
    expect(changed).toHaveBeenCalledTimes(3);
    stop();
    const position = parent.scrollTop;
    vi.advanceTimersByTime(100);
    expect(parent.scrollTop).toBe(position);
});
it('scrolls upward without crossing the top bound and does nothing away from the edges', () => {
    const { parent, root } = fixture(5),
        changed = vi.fn();
    const stop = startWordBankAutoScroll(root, 150, 110, changed);
    vi.advanceTimersByTime(48);
    expect(parent.scrollTop).toBe(0);
    expect(changed).toHaveBeenCalledTimes(1);
    stop();
    const center = startWordBankAutoScroll(root, 150, 200, changed);
    vi.advanceTimersByTime(32);
    expect(parent.scrollTop).toBe(0);
    expect(changed).toHaveBeenCalledTimes(1);
    center();
});
it('does not scroll when the pointer is outside the container or the exercise is removed', () => {
    const { parent, root } = fixture(),
        changed = vi.fn();
    const stop = startWordBankAutoScroll(root, 350, 290, changed);
    vi.advanceTimersByTime(32);
    expect(parent.scrollTop).toBe(50);
    expect(changed).not.toHaveBeenCalled();
    stop();
    const removed = startWordBankAutoScroll(root, 150, 290, changed);
    root.remove();
    vi.advanceTimersByTime(32);
    expect(changed).not.toHaveBeenCalled();
    removed();
});

it('does not scroll the underlying page when a modal has reached its own scroll boundary', () => {
    const { parent, root } = fixture(300);
    parent.classList.add('modal');
    parent.getBoundingClientRect = () => ({ top: 100, bottom: window.innerHeight, left: 0, right: 300 });
    const page = document.scrollingElement || document.documentElement;
    vi.spyOn(page, 'scrollHeight', 'get').mockReturnValue(2000);
    vi.spyOn(page, 'clientHeight', 'get').mockReturnValue(window.innerHeight);
    page.scrollTop = 50;
    const changed = vi.fn();
    const stop = startWordBankAutoScroll(root, 150, window.innerHeight - 5, changed);
    vi.advanceTimersByTime(48);
    expect(parent.scrollTop).toBe(300);
    expect(page.scrollTop).toBe(50);
    expect(changed).not.toHaveBeenCalled();
    stop();
    page.scrollTop = 0;
});
