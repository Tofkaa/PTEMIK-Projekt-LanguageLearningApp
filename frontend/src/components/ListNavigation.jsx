import { Button } from 'react-bootstrap';
import './ListControls.css';

export default function ListNavigation({ list, label, disabled = false }) {
    const busy = list.pending || disabled;
    return <div className="list-footer">
        {list.error && <div className="list-error">
            <span role="alert">{list.error}</span>
            <Button type="button" size="sm" variant="outline-info" aria-disabled={busy} aria-busy={list.pending}
                onClick={() => { if (!busy) list.reload(); }}>Újrapróbálás</Button>
        </div>}
        <nav className="list-pagination" aria-label={`${label} lapozása`}>
            <span className="list-page-summary" role="status" aria-atomic="true">
                {list.pending ? 'Betöltés…' : `${list.page}. oldal · ${list.items.length} elem`}
            </span>
            {(list.pending || list.hasPrevious || list.hasNext) && <div className="list-page-actions">
                <Button type="button" size="sm" variant="outline-secondary" aria-label="Előző oldal"
                    aria-disabled={busy || !list.hasPrevious} onClick={() => { if (!busy && list.hasPrevious) list.previous(); }}>
                    <span aria-hidden="true">‹</span> Előző
                </Button>
                <span className="list-page-number" aria-hidden="true">{list.page}</span>
                <Button type="button" size="sm" variant="outline-secondary" aria-label="Következő oldal"
                    aria-disabled={busy || !list.hasNext} onClick={() => { if (!busy && list.hasNext) list.next(); }}>
                    Következő <span aria-hidden="true">›</span>
                </Button>
            </div>}
        </nav>
    </div>;
}
