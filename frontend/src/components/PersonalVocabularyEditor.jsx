import { useEffect, useRef, useState } from 'react';
import { Alert, Button, Form, Modal, Spinner } from 'react-bootstrap';
import api from '../services/api';

export default function PersonalVocabularyEditor({ courseId, card, onClose, onSaved }) {
    const [word, setWord] = useState(card?.word || '');
    const [translation, setTranslation] = useState(card?.translation || '');
    const [busy, setBusy] = useState(false);
    const [error, setError] = useState('');
    const [hint, setHint] = useState('');
    const [confirmDelete, setConfirmDelete] = useState(false);
    const active = useRef(true);
    const suggestion = useRef(0);
    useEffect(() => { active.current = true; return () => { active.current = false; }; }, []);
    const message = e => e.response?.data?.message || 'A művelet nem sikerült. Próbáld újra.';
    const suggest = async external => {
        const request = ++suggestion.current;
        setBusy(true); setError(''); setHint('');
        try {
            const { data } = await api.post('/vocabulary/suggest', { courseId, word, external });
            if (!active.current || request !== suggestion.current) return;
            if (data.translation) { setTranslation(data.translation); setHint('Szótári javaslat betöltve. Mentés előtt ellenőrizheted és módosíthatod.'); }
            else setHint('Nincs eltárolt közös jelentés. Megadhatod kézzel, vagy kérhetsz külső szótári segítséget.');
        } catch (e) { if (active.current && request === suggestion.current) setError(message(e)); }
        finally { if (active.current && request === suggestion.current) setBusy(false); }
    };
    const save = async event => {
        event.preventDefault(); setBusy(true); setError('');
        try {
            const payload = { courseId, word, translation, version: card?.version };
            const { data } = card ? await api.put(`/vocabulary/cards/${card.vocabularyId}`, payload) : await api.post('/vocabulary/cards', payload);
            if (active.current) onSaved(data.existing ? 'Ez a szó már szerepel a kurzusod szótárában. A meglévő kártyát mutatjuk.' : 'A kártya mentése sikeres.', data.existing ? data : null);
        } catch (e) { if (active.current) setError(message(e)); }
        finally { if (active.current) setBusy(false); }
    };
    const remove = async () => {
        setBusy(true); setError('');
        try {
            await api.delete(`/vocabulary/cards/${card.vocabularyId}`, { params: { courseId, version: card.version } });
            if (active.current) onSaved('A saját kártyát és SRS-haladását töröltük.');
        } catch (e) { if (active.current) setError(message(e)); }
        finally { if (active.current) setBusy(false); }
    };
    return <Modal show onHide={busy ? undefined : onClose} centered contentClassName="bg-dark text-light">
        <Modal.Header closeButton={!busy}><Modal.Title>{card ? 'Jelentés szerkesztése' : 'Új szó felvétele'}</Modal.Title></Modal.Header>
        <Form onSubmit={save}>
            <Modal.Body>
                {error && <Alert variant="danger" role="alert">{error}</Alert>}
                {hint && <Alert variant="info" role="status">{hint}</Alert>}
                <Form.Group className="mb-3" controlId="personal-word"><Form.Label>Idegen nyelvű szó</Form.Label>
                    <Form.Control required maxLength={100} value={word} disabled={busy || Boolean(card && !card.manuallyAdded)}
                        onChange={e => { ++suggestion.current; setWord(e.target.value); setHint(''); }} /></Form.Group>
                <Form.Group className="mb-3" controlId="personal-translation"><Form.Label>Magyar jelentés</Form.Label>
                    <Form.Control required maxLength={200} value={translation} disabled={busy} onChange={e => setTranslation(e.target.value)} /></Form.Group>
                <div className="d-flex gap-2 flex-wrap">
                    <Button type="button" variant="outline-info" disabled={busy || !word.trim()} onClick={() => suggest(false)}>Eltárolt jelentés</Button>
                    <Button type="button" variant="outline-info" disabled={busy || !word.trim()} onClick={() => suggest(true)}>Szótári segítség</Button>
                </div>
                <p className="small mt-3 mb-0">A saját jelentés csak a te kártyádat módosítja. A szerkesztés megőrzi az SRS-haladást. Változatlan közös jelentéssel a felvett szó teljes XP-t ér; saját jelentéssel fél XP-t, napi keretig.</p>
                {card?.manuallyAdded && <div className="mt-3">
                    {confirmDelete ? <Alert variant="warning">A törlés a kártya SRS-haladását is eltávolítja.
                        <div className="d-flex gap-2 mt-2"><Button type="button" variant="danger" disabled={busy} onClick={remove}>Végleges törlés</Button>
                            <Button type="button" variant="secondary" disabled={busy} onClick={() => setConfirmDelete(false)}>Mégse</Button></div></Alert>
                        : <Button type="button" variant="outline-danger" disabled={busy} onClick={() => setConfirmDelete(true)}>Saját kártya törlése</Button>}
                </div>}
            </Modal.Body>
            <Modal.Footer><Button type="button" variant="secondary" disabled={busy} onClick={onClose}>Bezárás</Button>
                <Button type="submit" variant="info" disabled={busy || !word.trim() || !translation.trim()}>{busy && <Spinner size="sm" className="me-2" />}Mentés</Button></Modal.Footer>
        </Form>
    </Modal>;
}
