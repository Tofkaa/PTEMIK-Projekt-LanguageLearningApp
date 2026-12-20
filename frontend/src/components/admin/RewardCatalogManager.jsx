import TimedSuccessFeedback from '../TimedSuccessFeedback';
import { useCallback, useEffect, useRef, useState } from 'react';
import { Alert, Button, Card, Form, Modal } from 'react-bootstrap';
import api from '../../services/api';
import CosmeticPreview from '../profile/CosmeticPreview';
import { ITEM_KINDS } from '../profile/cosmeticAppearance';

const path = '/admin/reward-catalog';
const options = { skipGlobalError: true };
const patterns = {
    FRAME: ['SOLID', 'BOTANICAL', 'STARS'],
    BACKGROUND: ['SOLID', 'PAPER', 'WAVES', 'STARS'],
};
const names = {
    SOLID: 'Egyszínű',
    BOTANICAL: 'Levélminta',
    STARS: 'Csillagminta',
    PAPER: 'Papírtextúra',
    WAVES: 'Hullámok',
};
const initial = {
    kind: 'FRAME',
    name: '',
    description: '',
    price: '30',
    appearance: { color: '#1876c6', accent: '#58b7ed', pattern: 'SOLID' },
    revision: 0,
};

function ItemEditor({ item, onClose, onSave, busy, error }) {
    const [draft, setDraft] = useState({ ...item, price: String(item.price) });
    const set = (key, value) => setDraft(previous => ({ ...previous, [key]: value }));
    const setAppearance = (key, value) => set('appearance', { ...draft.appearance, [key]: value });
    const biography = draft.kind === 'BIOGRAPHY';
    const price = Number(draft.price);
    return (
        <Modal show onHide={onClose} aria-labelledby="catalog-editor-title" centered>
            <Form
                onSubmit={event => {
                    event.preventDefault();
                    onSave({
                        kind: draft.kind,
                        name: draft.name,
                        description: draft.description,
                        price,
                        appearance: draft.appearance,
                        revision: draft.revision,
                    });
                }}
            >
                <Modal.Header closeButton={!busy}>
                    <Modal.Title id="catalog-editor-title">
                        {item.id ? 'Bolti elem szerkesztése' : 'Új bolti elem'}
                    </Modal.Title>
                </Modal.Header>
                <Modal.Body>
                    {error && <Alert variant="danger">{error}</Alert>}
                    <fieldset disabled={busy} className="d-grid gap-2">
                        {!item.id && (
                            <Form.Group controlId="catalog-kind">
                                <Form.Label>Típus</Form.Label>
                                <Form.Select
                                    value={draft.kind}
                                    onChange={event => {
                                        setDraft(previous => ({
                                            ...previous,
                                            kind: event.target.value,
                                            appearance: { ...previous.appearance, pattern: 'SOLID' },
                                        }));
                                    }}
                                >
                                    <option value="FRAME">Avatarkeret</option>
                                    <option value="BACKGROUND">Profilháttér</option>
                                </Form.Select>
                            </Form.Group>
                        )}
                        {!biography && (
                            <>
                                <Form.Group controlId="catalog-name">
                                    <Form.Label>Név</Form.Label>
                                    <Form.Control
                                        required
                                        value={draft.name}
                                        maxLength={80}
                                        onChange={event => set('name', event.target.value)}
                                    />
                                </Form.Group>
                                <Form.Group controlId="catalog-description">
                                    <Form.Label>Leírás</Form.Label>
                                    <Form.Control
                                        as="textarea"
                                        rows={2}
                                        value={draft.description}
                                        maxLength={300}
                                        onChange={event => set('description', event.target.value)}
                                    />
                                </Form.Group>
                                <Form.Group controlId="catalog-color">
                                    <Form.Label>Alapszín</Form.Label>
                                    <Form.Control
                                        type="color"
                                        value={draft.appearance.color}
                                        onChange={event => setAppearance('color', event.target.value)}
                                    />
                                </Form.Group>
                                <Form.Group controlId="catalog-accent">
                                    <Form.Label>Minta színe</Form.Label>
                                    <Form.Control
                                        type="color"
                                        value={draft.appearance.accent}
                                        onChange={event => setAppearance('accent', event.target.value)}
                                    />
                                </Form.Group>
                                <Form.Group controlId="catalog-pattern">
                                    <Form.Label>Minta</Form.Label>
                                    <Form.Select
                                        value={draft.appearance.pattern}
                                        onChange={event => setAppearance('pattern', event.target.value)}
                                    >
                                        {patterns[draft.kind].map(pattern => (
                                            <option key={pattern} value={pattern}>
                                                {names[pattern]}
                                            </option>
                                        ))}
                                    </Form.Select>
                                </Form.Group>
                            </>
                        )}
                        <Form.Group controlId="catalog-price">
                            <Form.Label>Ár (RP)</Form.Label>
                            <Form.Control
                                required
                                type="number"
                                min={0}
                                max={1000000}
                                step={1}
                                value={draft.price}
                                onChange={event => set('price', event.target.value)}
                            />
                        </Form.Group>
                        <CosmeticPreview item={draft} />
                    </fieldset>
                </Modal.Body>
                <Modal.Footer>
                    <Button variant="secondary" disabled={busy} onClick={onClose}>
                        Mégse
                    </Button>
                    <Button type="submit" variant="info" disabled={busy || !draft.price || !Number.isInteger(price)}>
                        Mentés
                    </Button>
                </Modal.Footer>
            </Form>
        </Modal>
    );
}

export default function RewardCatalogManager() {
    const [items, setItems] = useState(null);
    const [editing, setEditing] = useState(null);
    const [busy, setBusy] = useState(false);
    const [error, setError] = useState('');
    const [editorError, setEditorError] = useState('');
    const [notice, setNotice] = useState('');
    const heading = useRef(null);

    const load = useCallback(async signal => {
        try {
            const { data } = await api.get(path, { ...options, signal });
            if (!signal?.aborted) setItems(data);
        } catch (failure) {
            if (!signal?.aborted) setError(failure.response?.data?.message || 'A kínálat betöltése sikertelen.');
        }
    }, []);

    useEffect(() => {
        const controller = new AbortController();
        void load(controller.signal);
        return () => controller.abort();
    }, [load]);

    function open(item) {
        setEditorError('');
        setNotice('');
        setEditing(item);
    }

    async function save(details) {
        setBusy(true);
        setError('');
        setEditorError('');
        try {
            if (editing.id) await api.put(path + '/' + editing.id, details, options);
            else await api.post(path, details, options);
            setEditing(null);
            setNotice('A bolti elemet mentettük.');
            await load();
        } catch (failure) {
            setEditorError(failure.response?.data?.message || 'A mentés sikertelen.');
            if (failure.response?.status === 409) await load();
        } finally {
            setBusy(false);
        }
    }

    async function availability(item) {
        setBusy(true);
        setNotice('');
        setError('');
        try {
            await api.patch(
                path + '/' + item.id + '/availability',
                { active: !item.active, revision: item.revision },
                options
            );
            setNotice(item.active ? 'A bolti elemet felfüggesztettük.' : 'A bolti elemet visszaállítottuk.');
            await load();
        } catch (failure) {
            setError(failure.response?.data?.message || 'Az állapot módosítása sikertelen.');
            if (failure.response?.status === 409) await load();
        } finally {
            setBusy(false);
        }
    }

    return (
        <>
            <div className="d-flex justify-content-between flex-wrap gap-2 mb-3">
                <h2 ref={heading} tabIndex={-1} className="h4 mb-0">
                    Profilbolt kínálata
                </h2>
                <Button variant="info" disabled={busy} onClick={() => open(initial)}>
                    Új bolti elem
                </Button>
            </div>
            {error && (
                <Alert variant="danger">
                    {error}
                    {!items && (
                        <Button
                            size="sm"
                            className="ms-2"
                            onClick={() => {
                                setError('');
                                void load();
                            }}
                        >
                            Újrapróbálás
                        </Button>
                    )}
                </Alert>
            )}
            <TimedSuccessFeedback
                message={notice ? { id: notice, text: notice } : null}
                focusTarget={heading}
                onDismiss={() => setNotice('')}
            />
            {!items && !error && <p role="status">Kínálat betöltése…</p>}
            {items?.length === 0 && <p>A kínálat üres.</p>}
            <div className="row g-3">
                {items?.map(item => (
                    <div className="col-sm-6 col-xl-4" key={item.id}>
                        <Card className="h-100">
                            <Card.Body className="d-flex flex-column gap-2">
                                <CosmeticPreview item={item} />
                                <h3 className="h5 mb-0">{item.name}</h3>
                                <p className="mb-1">
                                    {ITEM_KINDS[item.kind]} · {item.price}{' RP · '}
                                    {item.active ? 'Aktív' : 'Felfüggesztve'}
                                </p>
                                <div className="d-flex flex-wrap gap-2 mt-auto">
                                    <Button
                                        size="sm"
                                        disabled={busy}
                                        variant="outline-info"
                                        aria-label={item.name + ' szerkesztése'}
                                        onClick={() => open(item)}
                                    >
                                        Szerkesztés
                                    </Button>
                                    <Button
                                        size="sm"
                                        disabled={busy}
                                        variant={item.active ? 'outline-warning' : 'outline-success'}
                                        aria-label={item.name + (item.active ? ' felfüggesztése' : ' visszaállítása')}
                                        onClick={() => availability(item)}
                                    >
                                        {item.active ? 'Felfüggesztés' : 'Visszaállítás'}
                                    </Button>
                                </div>
                            </Card.Body>
                        </Card>
                    </div>
                ))}
            </div>
            {editing && (
                <ItemEditor
                    item={editing}
                    onClose={() => !busy && setEditing(null)}
                    onSave={save}
                    busy={busy}
                    error={editorError}
                />
            )}
        </>
    );
}
