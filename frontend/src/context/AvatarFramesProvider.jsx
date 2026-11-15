import { useMemo } from 'react';
import api from '../services/api';
import { useAuth } from './AuthContext';
import { AvatarFramesContext } from './avatarFrames';

function createStore() {
    const cache = new Map();
    const pending = new Set();
    const running = new Set();
    const listeners = new Set();
    let scheduled = false;

    async function flush() {
        scheduled = false;
        const ids = [...pending].slice(0, 100);
        if (!ids.length) return;
        ids.forEach(id => {
            pending.delete(id);
            running.add(id);
        });
        if (pending.size) schedule();
        const initial = ids.map(id => cache.get(id));
        try {
            const { data } = await api.post('/rewards/frames', { userIds: ids }, { skipGlobalError: true });
            ids.forEach((id, index) => {
                if (cache.get(id) === initial[index]) cache.set(id, { frame: data[id] ?? null, until: Date.now() + 60_000 });
            });
            if (cache.size > 1000) {
                for (const [id, value] of cache) {
                    if (value.until < Date.now()) cache.delete(id);
                }
            }
            listeners.forEach(listener => listener());
        } catch {
            // The avatar and its link remain usable when decorations cannot load.
        } finally {
            ids.forEach(id => running.delete(id));
        }
    }

    function schedule() {
        if (scheduled) return;
        scheduled = true;
        setTimeout(flush, 0);
    }

    return {
        get: id => cache.get(id)?.frame,
        request(id) {
            if (running.has(id) || cache.get(id)?.until > Date.now()) return;
            pending.add(id);
            schedule();
        },
        set(id, frame) {
            cache.set(id, { frame, until: Date.now() + 60_000 });
            listeners.forEach(listener => listener());
        },
        subscribe(listener) {
            listeners.add(listener);
            return () => listeners.delete(listener);
        },
    };
}

export default function AvatarFramesProvider({ children }) {
    const viewer = useAuth()?.user;
    const sessionKey = viewer?.userId ? viewer.userId + ':' + Boolean(viewer.verified ?? viewer.isVerified) : '';
    const store = useMemo(() => sessionKey ? createStore() : null, [sessionKey]);
    return <AvatarFramesContext.Provider value={store}>{children}</AvatarFramesContext.Provider>;
}
