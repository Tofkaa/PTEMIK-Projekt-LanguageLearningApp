/** Scroll only the exercise's scrollable ancestors; stop immediately when the gesture ends. */
export function startWordBankAutoScroll(root, x, y, onScroll) {
    let frame,
        stopped = false;
    const tick = () => {
        if (stopped || !root?.isConnected) return;
        const page = document.scrollingElement || document.documentElement;
        const ancestors = [];
        for (let node = root.parentElement; node; node = node.parentElement) {
            if (
                node !== page &&
                /auto|scroll/.test(getComputedStyle(node).overflowY) &&
                node.scrollHeight > node.clientHeight
            )
                ancestors.push(node);
        }
        // A modal's scroll boundary must not move the obscured page underneath it.
        if (!root.closest('.modal, [aria-modal="true"]')) ancestors.push(page);
        for (const node of ancestors) {
            const rect =
                node === page
                    ? { top: 0, bottom: window.innerHeight, left: 0, right: window.innerWidth }
                    : node.getBoundingClientRect();
            const top = Math.max(0, rect.top),
                bottom = Math.min(window.innerHeight, rect.bottom);
            if (x < rect.left || x > rect.right || y < top || y > bottom || bottom <= top) continue;
            const edge = Math.min(60, (bottom - top) / 3);
            const direction = y < top + edge ? -1 : y > bottom - edge ? 1 : 0;
            if (!direction) continue;
            const distance = direction < 0 ? y - top : bottom - y;
            const speed = Math.max(2, Math.round(18 * (1 - distance / edge)));
            const previous = node.scrollTop;
            node.scrollTop = Math.max(0, Math.min(node.scrollHeight - node.clientHeight, previous + direction * speed));
            if (node.scrollTop !== previous) {
                onScroll();
                break;
            }
        }
        frame = requestAnimationFrame(tick);
    };
    frame = requestAnimationFrame(tick);
    return () => {
        stopped = true;
        cancelAnimationFrame(frame);
    };
}
