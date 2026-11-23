import { Button, Form } from 'react-bootstrap';
import './ListControls.css';
import ListNavigation from './ListNavigation';
import { useEffect, useRef } from 'react';

export default function ListToolbar({
    list,
    label,
    query,
    setQuery,
    direction,
    setDirection,
    disabled = false,
    searchLabel,
    placeholder = 'Keresés…',
}) {
    const busy = list.pending || disabled;
    const attachTop = list.attachTop;
    const toolbarRef = useRef(null);
    useEffect(() => {
        attachTop?.(toolbarRef.current);
        return () => attachTop?.(null);
    }, [attachTop]);
    return (
        <div className="list-controls" ref={toolbarRef} tabIndex={-1}>
            <div className="list-toolbar" role="group" aria-label={`${label} szűrése`}>
                {setQuery && (
                    <div className="list-search">
                        <svg aria-hidden="true" viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="1.8">
                            <circle cx="10.5" cy="10.5" r="6.5" />
                            <path d="m16 16 4.5 4.5" />
                        </svg>
                        <Form.Control
                            type="search"
                            aria-label={searchLabel || `${label} keresése`}
                            placeholder={placeholder}
                            value={query}
                            maxLength={100}
                            aria-disabled={disabled}
                            onChange={e => {
                                if (!disabled) setQuery(e.target.value);
                            }}
                        />
                    </div>
                )}
                {setDirection && (
                    <Form.Select
                        aria-label={`${label} sorrendje`}
                        className="list-order"
                        value={direction}
                        aria-disabled={disabled}
                        onChange={e => {
                            if (!disabled) setDirection(e.target.value);
                        }}
                    >
                        <option value="ASC">Növekvő</option>
                        <option value="DESC">Csökkenő</option>
                    </Form.Select>
                )}
                <Button
                    type="button"
                    variant="link"
                    className="list-refresh"
                    aria-label={`${label} frissítése`}
                    title="Frissítés"
                    aria-disabled={busy}
                    aria-busy={list.pending}
                    onClick={() => {
                        if (!busy) list.first();
                    }}
                >
                    <svg
                        aria-hidden="true"
                        viewBox="0 0 24 24"
                        fill="none"
                        stroke="currentColor"
                        strokeWidth="1.8"
                        strokeLinecap="round"
                        strokeLinejoin="round"
                    >
                        <path d="M20 7v5h-5M4 17v-5h5" />
                        <path d="M6.1 7a7 7 0 0 1 11.6-1L20 9M4 15l2.3 3A7 7 0 0 0 17.9 17" />
                    </svg>
                </Button>
            </div>
            <ListNavigation list={list} label={label} disabled={disabled} position="top" anchor={false} />
        </div>
    );
}
