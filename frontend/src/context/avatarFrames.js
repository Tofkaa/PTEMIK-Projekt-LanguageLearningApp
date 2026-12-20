import { createContext, useContext, useEffect, useSyncExternalStore } from 'react';

export const AvatarFramesContext = createContext(null);

const empty = () => undefined;
const unsubscribe = () => () => {};

export function useAvatarFrame(userId, provided) {
    const store = useContext(AvatarFramesContext);
    useEffect(() => {
        if (provided === undefined && userId) store?.request(userId);
    }, [store, userId, provided]);
    const cached = useSyncExternalStore(store?.subscribe ?? unsubscribe, () => store?.get(userId), empty);
    return provided === undefined ? cached : provided;
}
