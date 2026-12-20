import { Button } from 'react-bootstrap';
import './ListControls.css';
import { useEffect, useRef } from 'react';

export default function ListNavigation({ list, label, disabled = false, position = 'bottom', anchor = true }) {
    const busy = list.pending || disabled;
    const top = position === 'top';
    const attachTop = top && anchor ? list.attachTop : undefined;
    const navigationRef = useRef(null);
    useEffect(() => { attachTop?.(navigationRef.current); return () => attachTop?.(null); }, [attachTop]);
    return <div className={top ? 'list-navigation-top' : 'list-footer'} ref={navigationRef} tabIndex={top && anchor ? -1 : undefined}>
        {!top && list.error && <div className="list-error">
            <span role="alert">{list.error}</span>
            <Button type="button" size="sm" variant="outline-info" aria-disabled={busy} aria-busy={list.pending}
                onClick={() => { if (!busy) list.reload(); }}>Újrapróbálás</Button>
        </div>}
        <nav className="list-pagination" aria-label={`${label} lapozása${top ? ' felül' : ''}`}>
            <span className="list-page-summary" role={top ? undefined : 'status'} aria-atomic={top ? undefined : 'true'}>
                {list.pending ? 'Betöltés…' : `${list.page}. oldal · ${list.items.length} elem`}
            </span>
            {(list.pending || list.hasPrevious || list.hasNext) && <div className="list-page-actions">
                <Button type="button" size="sm" variant="outline-secondary" aria-label="Előző oldal"
                    aria-disabled={busy || !list.hasPrevious} onClick={() => { if (!busy && list.hasPrevious) list.previous(!top); }}>
                    <span aria-hidden="true">‹</span> Előző
                </Button>
                <span className="list-page-number" aria-hidden="true">{list.page}</span>
                <Button type="button" size="sm" variant="outline-secondary" aria-label="Következő oldal"
                    aria-disabled={busy || !list.hasNext} onClick={() => { if (!busy && list.hasNext) list.next(!top); }}>
                    Következő <span aria-hidden="true">›</span>
                </Button>
            </div>}
        </nav>
    </div>;
}
