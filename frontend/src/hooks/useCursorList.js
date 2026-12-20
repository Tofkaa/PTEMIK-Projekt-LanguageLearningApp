import { useCallback, useEffect, useEffectEvent, useRef, useState } from 'react';
import { getAuthEpoch } from '../services/authSession';
const EMPTY = [];
const UUID_QUERY = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i;

// Bounded pages; optionally reuse a complete catalog for local text searches.
export default function useCursorList(fetchPage, params = {}, scope = '', searchValues) {
    const key = JSON.stringify([getAuthEpoch(), scope, params]);
    const baseParams = { ...params };
    delete baseParams.q;
    const baseKey = JSON.stringify([getAuthEpoch(), scope, baseParams]);
    // Reuse only a proven complete, unsearched page; never search a partial page locally.
    const [complete, setComplete] = useState(null);
    const [position, setPosition] = useState({ key, cursors: [null] });
    if (position.key !== key) setPosition({ key, cursors: [null] });
    const cursors = position.key === key ? position.cursors : [null];
    const cursor = cursors.at(-1);
    const [result, setResult] = useState({ key: '', cursor: null, items: [], nextCursor: null });
    const [failure, setFailure] = useState(null);
    const [settled, setSettled] = useState(false);
    const [revision, setRevision] = useState(0);
    const supportsLocal = Boolean(searchValues);
    const local = supportsLocal && !UUID_QUERY.test((params.q || '').trim())
        && complete?.key === baseKey && complete.revision === revision;
    const topRef = useRef(null);
    const attachTop = useCallback(node => { topRef.current = node; }, []);
    const navigation = useRef(null);
    const fetchLatest = useEffectEvent(fetchPage);
    const serialized = JSON.stringify(params);
    const requestKey = JSON.stringify([key, cursor, revision]);
    const error = failure?.key === requestKey ? failure.message : '';
    const reload = useCallback(() => setRevision(v => v + 1), [setRevision]);
    useEffect(() => {
        if (local) return;
        let active = true;
        const controller = new AbortController();
        const requested = { ...JSON.parse(serialized), cursor: cursor || undefined, limit: 25 };
        const start = () => fetchLatest(requested, controller.signal)
            .then(response => {
                if (!active) return;
                // During a rolling update an older backend can still return the legacy array.
                const data = Array.isArray(response.data) ? { items: response.data } : response.data;
                if (supportsLocal && !requested.q?.trim() && !requested.cursor) {
                    setComplete(!Array.isArray(response.data) && data.hasMore === false && !data.nextCursor
                        && Array.isArray(data.items) && data.items.length <= 25
                        ? { key: baseKey, revision, items: data.items } : null);
                }
                setResult({ key, cursor, revision, items: data.items || [], nextCursor: data.nextCursor || null });
                setFailure(null);
                setSettled(true);
            }).catch(() => { if (active) {
                setFailure({ key: requestKey, message: 'Nem sikerült betölteni a listát. Próbáld újra!' }); setSettled(true);
            } });
        const timer = JSON.parse(serialized).q ? setTimeout(start, 200) : undefined;
        if (timer === undefined) start();
        return () => { active = false; clearTimeout(timer); controller.abort(); };
    }, [key, baseKey, serialized, cursor, revision, requestKey, local, supportsLocal]);
    const current = result.key === key && result.cursor === cursor;
    const pending = !local && (!current || result.revision !== revision) && !error;
    const items = local ? complete.items.filter(item => searchValues(item).some(value =>
        String(value ?? '').toLowerCase().includes((params.q || '').trim().toLowerCase()))) : current ? result.items : EMPTY;
    const previousItems = pending && !current && result.key === key ? result.items : null;
    useEffect(() => {
        const intent = navigation.current;
        if (!intent) return;
        if (intent.key !== key) { navigation.current = null; return; }
        if (pending || error || intent.cursor !== cursor) return;
        navigation.current = null;
        const top = topRef.current;
        top?.scrollIntoView?.({ block: 'start', behavior: 'instant' });
        // Move focus with a bottom-pager action, unless the user already moved elsewhere.
        if (top && document.activeElement === intent.origin && !top.contains(intent.origin)) {
            const equivalent = [...top.querySelectorAll('button')].find(button => button.getAttribute('aria-label') === intent.action);
            (equivalent || top).focus({ preventScroll: true });
        }
    }, [pending, error, key, cursor]);
    const moveTo = (nextCursors, fromBottom) => {
        const origin = document.activeElement;
        navigation.current = fromBottom ? { key, cursor: nextCursors.at(-1), origin, action: origin?.getAttribute('aria-label') } : null;
        setPosition({ key, cursors: nextCursors });
    };
    return {
        attachTop,
        items, previousItems, visibleItems: previousItems ?? items,
        setItems: update => {
            setResult(prev => ({ ...prev, items: typeof update === 'function' ? update(prev.items) : update }));
            if (local) setComplete(prev => ({ ...prev, items: typeof update === 'function' ? update(prev.items) : update }));
        },
        isLoading: !settled && !error, pending, error, reload,
        page: local ? 1 : cursors.length,
        hasPrevious: !local && cursors.length > 1,
        hasNext: !local && current && Boolean(result.nextCursor),
        next: fromBottom => { if (!pending && current && result.nextCursor) moveTo([...cursors, result.nextCursor], fromBottom); },
        previous: fromBottom => { if (!pending && cursors.length > 1) moveTo(cursors.slice(0, -1), fromBottom); },
        first: () => { setPosition({ key, cursors: [null] }); reload(); },
    };
}
