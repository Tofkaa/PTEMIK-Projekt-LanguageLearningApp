import { Button, Form } from 'react-bootstrap';

export default function ListNavigation({ list, label, query, setQuery, direction, setDirection, disabled = false }) {
    return <nav className="d-flex flex-wrap align-items-center gap-3 my-3" aria-label={`${label} lapozása`}>
        {setQuery && <Form.Control type="search" aria-label={`${label} keresése`} placeholder="Keresés…"
            style={{ maxWidth: 320 }} value={query} maxLength={100} aria-disabled={disabled} onChange={e => { if (!disabled) setQuery(e.target.value); }} />}
        {setDirection && <Form.Select aria-label={`${label} sorrendje`} style={{ maxWidth: 220 }} value={direction}
            aria-disabled={disabled} onChange={e => { if (!disabled) setDirection(e.target.value); }}><option value="ASC">Növekvő</option><option value="DESC">Csökkenő</option></Form.Select>}
        <Button type="button" variant="outline-info" aria-disabled={list.pending || disabled || !list.hasPrevious}
            onClick={() => { if (!disabled) list.previous(); }}>Előző oldal</Button>
        <span role="status" aria-atomic="true">{list.page}. oldal · {list.items.length} elem{list.pending ? ' · Betöltés…' : ''}</span>
        <Button type="button" variant="outline-info" aria-disabled={list.pending || disabled || !list.hasNext}
            onClick={() => { if (!disabled) list.next(); }}>Következő oldal</Button>
        <Button type="button" variant="outline-secondary" aria-disabled={list.pending || disabled} onClick={() => { if (!list.pending && !disabled) list.reload(); }}>{list.error ? 'Újrapróbálás' : 'Lista újratöltése'}</Button>
        <Button type="button" variant="outline-secondary" aria-disabled={list.pending || disabled} onClick={() => { if (!list.pending && !disabled) list.first(); }}>Frissítés az elejéről</Button>
        {list.error && <span role="alert">{list.error}</span>}
    </nav>;
}
