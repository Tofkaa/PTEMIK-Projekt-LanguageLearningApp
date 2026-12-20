import { act, cleanup, fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import { afterEach, expect, it, vi } from 'vitest';
import { useState } from 'react';
import useCursorList from './useCursorList';
import ListNavigation from '../components/ListNavigation';
import ListToolbar from '../components/ListToolbar';

afterEach(() => {
    cleanup();
    vi.restoreAllMocks();
});
const topPager = () => within(screen.getByRole('navigation', { name: 'Tesztlista lapozása felül' }));
function View({ fetchPage, scope = 'student-en', searchValues }) {
    const [query, setQuery] = useState('');
    const [direction, setDirection] = useState('ASC');
    const list = useCursorList(fetchPage, { q: query, direction }, scope, searchValues);
    return (
        <>
            <ListToolbar
                list={list}
                label="Tesztlista"
                query={query}
                setQuery={setQuery}
                direction={direction}
                setDirection={setDirection}
            />
            <ul aria-busy={list.pending}>
                {(list.previousItems ?? list.items).map(item => (
                    <li key={item.id}>{item.label}</li>
                ))}
            </ul>
            <ListNavigation list={list} label="Tesztlista" />
        </>
    );
}
const response = (label, nextCursor = null) => ({
    data: { items: [{ id: label, label }], nextCursor, hasMore: Boolean(nextCursor) },
});
it('keeps a single page mounted, navigates both ways and preserves keyboard focus', async () => {
    const fetchPage = vi.fn(async params => (params.cursor ? response('Second') : response('First', 'after-first')));
    const { container } = render(<View fetchPage={fetchPage} />);
    await screen.findByText('First');
    const top = container.querySelector('.list-controls');
    top.scrollIntoView = vi.fn();
    const next = topPager().getByRole('button', { name: 'Következő oldal' });
    next.focus();
    fireEvent.click(next);
    await screen.findByText('Second');
    expect(screen.queryByText('First')).not.toBeInTheDocument();
    expect(next).toHaveFocus();
    expect(top.scrollIntoView).not.toHaveBeenCalled();
    expect(fetchPage).toHaveBeenLastCalledWith(
        expect.objectContaining({ cursor: 'after-first', limit: 25 }),
        expect.any(AbortSignal)
    );
    fireEvent.click(next);
    expect(fetchPage).toHaveBeenCalledTimes(2);
    fireEvent.click(topPager().getByRole('button', { name: 'Előző oldal' }));
    await screen.findByText('First');
});
it('resets navigation on every search/order change, including returning to an earlier query', async () => {
    const fetchPage = vi.fn(async params => response(`${params.q || 'all'}-${params.cursor || 'first'}`, 'more'));
    render(<View fetchPage={fetchPage} />);
    await screen.findByText('all-first');
    fireEvent.click(topPager().getByRole('button', { name: 'Következő oldal' }));
    await screen.findByText('all-more');
    const search = screen.getByRole('searchbox');
    search.focus();
    fireEvent.change(search, { target: { value: 'new' } });
    await screen.findByText('new-first');
    expect(search).toHaveFocus();
    fireEvent.change(search, { target: { value: '' } });
    await screen.findByText('all-first');
    fireEvent.change(screen.getByRole('combobox'), { target: { value: 'DESC' } });
    await waitFor(() =>
        expect(fetchPage).toHaveBeenLastCalledWith(
            expect.objectContaining({ cursor: undefined, direction: 'DESC' }),
            expect.any(AbortSignal)
        )
    );
});
it('aborts old work and ignores a delayed response after switching course or account', async () => {
    let finish;
    const fetchPage = vi
        .fn()
        .mockImplementationOnce(
            () =>
                new Promise(resolve => {
                    finish = resolve;
                })
        )
        .mockResolvedValue(response('German'));
    const view = render(<View fetchPage={fetchPage} />);
    await waitFor(() => expect(fetchPage).toHaveBeenCalledTimes(1));
    view.rerender(<View fetchPage={fetchPage} scope="other-student-de" />);
    await screen.findByText('German');
    expect(fetchPage.mock.calls[0][1].aborted).toBe(true);
    await act(async () => finish(response('Old English')));
    expect(screen.queryByText('Old English')).not.toBeInTheDocument();
});
it('retains controls and focuses an in-place retry after a failed page request', async () => {
    const fetchPage = vi.fn().mockRejectedValueOnce(new Error('offline')).mockResolvedValue(response('Recovered'));
    render(<View fetchPage={fetchPage} />);
    await screen.findByRole('alert');
    const retry = screen.getByRole('button', { name: 'Újrapróbálás' });
    retry.focus();
    fireEvent.click(retry);
    await screen.findByText('Recovered');
    expect(screen.queryByRole('alert')).not.toBeInTheDocument();
});
it('ignores duplicate navigation while a new page is loading', async () => {
    let finish;
    const fetchPage = vi
        .fn()
        .mockResolvedValueOnce(response('First', 'more'))
        .mockImplementationOnce(
            () =>
                new Promise(resolve => {
                    finish = resolve;
                })
        );
    render(<View fetchPage={fetchPage} />);
    await screen.findByText('First');
    const next = topPager().getByRole('button', { name: 'Következő oldal' });
    fireEvent.click(next);
    fireEvent.click(next);
    expect(fetchPage).toHaveBeenCalledTimes(2);
    expect(screen.getByText('First')).toBeVisible();
    expect(screen.getByRole('list')).toHaveAttribute('aria-busy', 'true');
    await act(async () => finish(response('Second')));
    await screen.findByText('Second');
    expect(screen.queryByText('First')).not.toBeInTheDocument();
    expect(screen.getByRole('list')).toHaveAttribute('aria-busy', 'false');
});

it('uses one refresh action that returns to the first page while keeping search and order', async () => {
    const fetchPage = vi.fn(async params => response(`${params.q || 'all'}-${params.cursor || 'first'}`, 'more'));
    render(<View fetchPage={fetchPage} />);
    await screen.findByText('all-first');
    fireEvent.change(screen.getByRole('searchbox'), { target: { value: 'anna' } });
    await screen.findByText('anna-first');
    fireEvent.change(screen.getByRole('combobox'), { target: { value: 'DESC' } });
    await waitFor(() =>
        expect(fetchPage).toHaveBeenLastCalledWith(
            expect.objectContaining({ direction: 'DESC' }),
            expect.any(AbortSignal)
        )
    );
    fireEvent.click(topPager().getByRole('button', { name: 'Következő oldal' }));
    await screen.findByText('anna-more');
    const refresh = screen.getByRole('button', { name: 'Tesztlista frissítése' });
    refresh.focus();
    fireEvent.click(refresh);
    await screen.findByText('anna-first');
    expect(refresh).toHaveFocus();
    expect(fetchPage).toHaveBeenLastCalledWith(
        expect.objectContaining({ q: 'anna', direction: 'DESC', cursor: undefined }),
        expect.any(AbortSignal)
    );
    expect(screen.queryByRole('button', { name: /Lista újratöltése|Frissítés az elejéről/ })).not.toBeInTheDocument();
    expect(
        screen
            .getByRole('list')
            .compareDocumentPosition(screen.getByRole('navigation', { name: 'Tesztlista lapozása' })) &
            Node.DOCUMENT_POSITION_FOLLOWING
    ).toBeTruthy();
});

it('shows just the item summary on a single-page list, keeping refresh above the list', async () => {
    render(<View fetchPage={vi.fn(async () => response('Only page'))} />);
    await screen.findByText('Only page');
    expect(screen.queryByRole('button', { name: 'Előző oldal' })).not.toBeInTheDocument();
    expect(screen.queryByRole('button', { name: 'Következő oldal' })).not.toBeInTheDocument();
    expect(screen.getByRole('status')).toHaveTextContent('1. oldal · 1 elem');
    expect(screen.getByRole('button', { name: 'Tesztlista frissítése' })).toBeInTheDocument();
});

it('scrolls to the list top after a bottom-page request finishes and moves focus to its upper counterpart', async () => {
    let finish;
    const fetchPage = vi
        .fn()
        .mockResolvedValueOnce(response('First', 'more'))
        .mockImplementationOnce(
            () =>
                new Promise(resolve => {
                    finish = resolve;
                })
        );
    const { container } = render(<View fetchPage={fetchPage} />);
    await screen.findByText('First');
    const top = container.querySelector('.list-controls');
    top.scrollIntoView = vi.fn();
    const bottomNext = within(screen.getByRole('navigation', { name: 'Tesztlista lapozása' })).getByRole('button', {
        name: 'Következő oldal',
    });
    bottomNext.focus();
    fireEvent.click(bottomNext);
    expect(top.scrollIntoView).not.toHaveBeenCalled();
    await act(async () => finish(response('Second')));
    await screen.findByText('Second');
    expect(top.scrollIntoView).toHaveBeenCalledExactlyOnceWith({ block: 'start', behavior: 'instant' });
    expect(topPager().getByRole('button', { name: 'Következő oldal' })).toHaveFocus();
});

it('does not steal focus if the user moves away while the next page is loading', async () => {
    let finish;
    const fetchPage = vi
        .fn()
        .mockResolvedValueOnce(response('First', 'more'))
        .mockImplementationOnce(
            () =>
                new Promise(resolve => {
                    finish = resolve;
                })
        );
    render(
        <>
            <button>Másik művelet</button>
            <View fetchPage={fetchPage} />
        </>
    );
    await screen.findByText('First');
    fireEvent.click(
        within(screen.getByRole('navigation', { name: 'Tesztlista lapozása' })).getByRole('button', {
            name: 'Következő oldal',
        })
    );
    const other = screen.getByRole('button', { name: 'Másik művelet' });
    other.focus();
    await act(async () => finish(response('Second')));
    await screen.findByText('Second');
    expect(other).toHaveFocus();
});

const labelValues = row => [row.label];
const catalog = {
    data: {
        items: [
            { id: 1, label: 'Árvíz %_!' },
            { id: 2, label: 'Beta' },
        ],
        nextCursor: null,
        hasMore: false,
    },
};
it('searches a proven complete catalog locally, including empty matches, whitespace and literal wildcards', async () => {
    const fetchPage = vi.fn().mockResolvedValue(catalog);
    render(<View fetchPage={fetchPage} searchValues={labelValues} />);
    await screen.findByText('Beta');
    const search = screen.getByRole('searchbox');
    fireEvent.change(search, { target: { value: '  ÁRVÍZ  ' } });
    expect(screen.getByText('Árvíz %_!')).toBeInTheDocument();
    expect(screen.queryByText('Beta')).not.toBeInTheDocument();
    fireEvent.change(search, { target: { value: '%_!' } });
    expect(screen.getByText('Árvíz %_!')).toBeInTheDocument();
    fireEvent.change(search, { target: { value: 'missing' } });
    expect(screen.getByRole('list').children).toHaveLength(0);
    fireEvent.change(search, { target: { value: '' } });
    expect(screen.getByText('Beta')).toBeInTheDocument();
    await new Promise(resolve => setTimeout(resolve, 250));
    expect(fetchPage).toHaveBeenCalledTimes(1);
});
it('keeps server search for incomplete pages and legacy arrays', async () => {
    const fetchPage = vi
        .fn()
        .mockResolvedValueOnce(response('First', 'more'))
        .mockResolvedValueOnce({ data: catalog.data.items })
        .mockResolvedValue(response('Remote'));
    render(<View fetchPage={fetchPage} searchValues={labelValues} />);
    await screen.findByText('First');
    fireEvent.change(screen.getByRole('searchbox'), { target: { value: 'beta' } });
    await screen.findByText('Beta');
    fireEvent.change(screen.getByRole('searchbox'), { target: { value: 'remote' } });
    await screen.findByText('Remote');
    expect(fetchPage).toHaveBeenCalledTimes(3);
});
it('uses server search for a full UUID even when a complete page is cached', async () => {
    const id = '11eb8d06-2316-4f7e-91ea-93e30c4b3e02';
    const fetchPage = vi.fn().mockResolvedValueOnce(catalog).mockResolvedValueOnce(response('UUID match'));
    render(<View fetchPage={fetchPage} searchValues={labelValues} />);
    await screen.findByText('Beta');
    fireEvent.change(screen.getByRole('searchbox'), { target: { value: id } });
    await screen.findByText('UUID match');
    expect(fetchPage).toHaveBeenLastCalledWith(expect.objectContaining({ q: id }), expect.any(AbortSignal));
});
it('invalidates local search on refresh, ordering and account changes', async () => {
    const fetchPage = vi.fn().mockResolvedValue(catalog);
    const view = render(<View fetchPage={fetchPage} searchValues={labelValues} />);
    await screen.findByText('Beta');
    fireEvent.change(screen.getByRole('searchbox'), { target: { value: 'beta' } });
    fireEvent.click(screen.getByRole('button', { name: 'Tesztlista frissítése' }));
    await waitFor(() => expect(fetchPage).toHaveBeenCalledTimes(2));
    expect(fetchPage).toHaveBeenLastCalledWith(expect.objectContaining({ q: 'beta' }), expect.any(AbortSignal));
    fireEvent.change(screen.getByRole('searchbox'), { target: { value: '' } });
    await waitFor(() => expect(fetchPage).toHaveBeenCalledTimes(3));
    await screen.findByText('Beta');
    fireEvent.change(screen.getByRole('combobox'), { target: { value: 'DESC' } });
    await waitFor(() => expect(fetchPage).toHaveBeenCalledTimes(4));
    view.rerender(<View fetchPage={fetchPage} scope="other-account" searchValues={labelValues} />);
    await waitFor(() => expect(fetchPage).toHaveBeenCalledTimes(5));
});
