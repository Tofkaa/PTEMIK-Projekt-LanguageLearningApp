import { useEffect, useRef } from 'react';

/**
 * Announces a new question/result without reacting to typing or timer updates.
 * Players can supply a stable top anchor so focus does not hide their progress
 * header when the next question has a different height.
 */
export default function useStageFocus(stage, scrollAnchor) {
    const headingRef = useRef(null);
    useEffect(() => {
        if (scrollAnchor?.current) {
            headingRef.current?.focus({ preventScroll: true });
            scrollAnchor.current.scrollIntoView?.({ block: 'start', behavior: 'instant' });
        } else {
            headingRef.current?.focus();
        }
    }, [stage, scrollAnchor]);
    return headingRef;
}
