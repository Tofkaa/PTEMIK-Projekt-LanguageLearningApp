import { useCallback, useEffect, useEffectEvent, useState } from 'react';
import { getAuthEpoch } from '../services/authSession';
const EMPTY = [];

// One page in memory. Query/account changes reset navigation and invalidate in-flight responses.
export default function useCursorList(fetchPage, params = {}, scope = '') {
    const key = JSON.stringify([getAuthEpoch(), scope, params]);
    const [position, setPosition] = useState({ key, cursors: [null] });
    if (position.key !== key) setPosition({ key, cursors: [null] });
    const cursors = position.key === key ? position.cursors : [null];
    const cursor = cursors.at(-1);
    const [result, setResult] = useState({ key: '', cursor: null, items: [], nextCursor: null });
    const [failure, setFailure] = useState(null);
    const [settled, setSettled] = useState(false);
    const [revision, setRevision] = useState(0);
    const fetchLatest = useEffectEvent(fetchPage);
    const serialized = JSON.stringify(params);
    const requestKey = JSON.stringify([key, cursor, revision]);
    const error = failure?.key === requestKey ? failure.message : '';
    const reload = useCallback(() => setRevision(v => v + 1), [setRevision]);
    useEffect(() => {
        let active = true;
        const controller = new AbortController();
        const start = () => fetchLatest({ ...JSON.parse(serialized), cursor: cursor || undefined, limit: 25 }, controller.signal)
            .then(response => {
                if (!active) return;
                // During a rolling update an older backend can still return the legacy array.
                const data = Array.isArray(response.data) ? { items: response.data } : response.data;
                setResult({ key, cursor, revision, items: data.items || [], nextCursor: data.nextCursor || null });
                setFailure(null);
                setSettled(true);
            }).catch(() => { if (active) {
                setFailure({ key: requestKey, message: 'Nem sikerült betölteni a listát. Próbáld újra!' }); setSettled(true);
            } });
        const timer = JSON.parse(serialized).q ? setTimeout(start, 200) : undefined;
        if (timer === undefined) start();
        return () => { active = false; clearTimeout(timer); controller.abort(); };
    }, [key, serialized, cursor, revision, requestKey]);
    const current = result.key === key && result.cursor === cursor;
    const pending = (!current || result.revision !== revision) && !error;
    return {
        items: current ? result.items : EMPTY,
        setItems: update => setResult(prev => ({ ...prev, items: typeof update === 'function' ? update(prev.items) : update })),
        isLoading: !settled && !error, pending, error, reload,
        page: cursors.length,
        hasPrevious: cursors.length > 1,
        hasNext: current && Boolean(result.nextCursor),
        next: () => { if (!pending && current && result.nextCursor) setPosition({ key, cursors: [...cursors, result.nextCursor] }); },
        previous: () => { if (!pending && cursors.length > 1) setPosition({ key, cursors: cursors.slice(0, -1) }); },
        first: () => { setPosition({ key, cursors: [null] }); reload(); },
    };
}
