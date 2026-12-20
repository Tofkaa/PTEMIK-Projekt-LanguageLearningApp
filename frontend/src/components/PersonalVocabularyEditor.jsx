import { useEffect, useRef, useState } from 'react';
import { Alert, Button, Form, Modal, Spinner } from 'react-bootstrap';
import api from '../services/api';
import { rateLimitMessage } from '../utils/rateLimitMessage';
import GoogleTranslationAttribution from './GoogleTranslationAttribution';

export default function PersonalVocabularyEditor({ courseId, card, notice = '', onClose, onSaved }) {
    const [word, setWord] = useState(card?.word || '');
    const [translation, setTranslation] = useState(card?.translation || '');
    const [provider, setProvider] = useState(card?.provider);
    const [acceptedMeanings, setAcceptedMeanings] = useState(card?.personalMeaning ? card.acceptedMeanings || [] : []);
    const [busy, setBusy] = useState(false);
    const [error, setError] = useState('');
    const [hint, setHint] = useState('');
    const [retryAt, setRetryAt] = useState(0);
    const [confirmDelete, setConfirmDelete] = useState(false);
    const active = useRef(true);
    const suggesting = useRef(false);
    const suggestions = useRef(new Map());
    useEffect(() => {
        active.current = true;
        return () => {
            active.current = false;
        };
    }, []);
    useEffect(() => {
        if (!retryAt) return;
        const timer = setTimeout(() => setRetryAt(0), Math.max(0, retryAt - Date.now()));
        return () => clearTimeout(timer);
    }, [retryAt]);
    const message = e => e.response?.data?.message || 'A művelet nem sikerült. Próbáld újra.';
    const eligibleWord = /\p{L}/u.test(word);
    const suggest = async external => {
        if (suggesting.current || (external && (!eligibleWord || retryAt > Date.now()))) return;
        suggesting.current = true;
        setBusy(true);
        setError('');
        setHint('');
        try {
            const key = JSON.stringify([courseId, word.trim().toLowerCase().normalize('NFC')]);
            let data = suggestions.current.get(key);
            if (!data) {
                if (external) setRetryAt(Date.now() + 3000);
                ({ data } = await api.post('/vocabulary/suggest', { courseId, word, external }, { skipGlobalError: true }));
                if (data.translation) suggestions.current.set(key, data);
            }
            if (!active.current) return;
            if (data.translation) {
                setTranslation(data.translation);
                setProvider(data.provider);
                setHint(
                    data.source === 'OWN_CARD'
                        ? 'A saját meglévő kártyád jelentését töltöttük be. Nem jön létre új példány.'
                        : 'Eltárolt közös jelentés betöltve. Változatlan mentéssel teljes XP jár, a napi saját XP-kereten kívül.'
                );
            } else {
                setHint(
                    'Ehhez az idegen szóhoz nincs eltárolt jelentés sem a saját kártyáidban, sem a közös fordítástárban. Megadhatod kézzel, vagy kérhetsz szótári segítséget.'
                );
            }
        } catch (e) {
            if (!active.current) return;
            const status = e.response?.status;
            if (status === 429 || (external && status === 503)) {
                const header = Number(e.response.headers?.['retry-after']);
                const seconds = Number.isFinite(header) && header > 0 && header <= 86400 ? header : 60;
                setRetryAt(Date.now() + seconds * 1000);
            }
            setError(status === 429 ? rateLimitMessage(e) : message(e));
        } finally {
            suggesting.current = false;
            if (active.current) setBusy(false);
        }
    };
    const save = async event => {
        event.preventDefault();
        setBusy(true);
        setError('');
        try {
            const payload = { courseId, word, translation, acceptedMeanings, version: card?.version };
            const { data } = card
                ? await api.put(`/vocabulary/cards/${card.vocabularyId}`, payload)
                : await api.post('/vocabulary/cards', payload);
            if (active.current) {
                const result = data.existing
                    ? 'Ez a szó már szerepel a kurzusod szótárában. A meglévő kártyát nyitottuk meg, új példány és új felvételi keret felhasználása nélkül.'
                    : data.personalMeaning === false
                      ? `A kártya mentése sikeres. Közös jelentésű: teljes XP-t ér, nem fogyasztja a napi saját XP-keretet.${data.translation !== translation.trim() ? ` A megadott változat elfogadott közös jelentés; a kártyán a fő jelentés jelenik meg: ${data.translation}.` : ''}`
                      : 'A kártya mentése sikeres.';
                onSaved(result, data.existing ? data : null);
            }
        } catch (e) {
            if (active.current) setError(message(e));
        } finally {
            if (active.current) setBusy(false);
        }
    };
    const remove = async () => {
        setBusy(true);
        setError('');
        try {
            await api.delete(`/vocabulary/cards/${card.vocabularyId}`, { params: { courseId, version: card.version } });
            if (active.current) onSaved('A saját kártyát és SRS-haladását töröltük.');
        } catch (e) {
            if (active.current) setError(message(e));
        } finally {
            if (active.current) setBusy(false);
        }
    };
    return (
        <Modal show onHide={busy ? undefined : onClose} centered contentClassName="bg-dark text-light">
            <Modal.Header closeButton={!busy}>
                <Modal.Title>{card ? 'Jelentés szerkesztése' : 'Új szó felvétele'}</Modal.Title>
            </Modal.Header>
            <Form onSubmit={save}>
                <Modal.Body>
                    {notice && (
                        <Alert variant="info" role="status">
                            {notice}
                        </Alert>
                    )}
                    {error && (
                        <Alert variant="danger" role="alert">
                            {error}
                        </Alert>
                    )}
                    {hint && (
                        <Alert variant="info" role="status">
                            {hint}
                        </Alert>
                    )}
                    <Form.Group className="mb-3" controlId="personal-word">
                        <Form.Label>Idegen nyelvű szó</Form.Label>
                        <Form.Control
                            required
                            maxLength={100}
                            value={word}
                            disabled={busy || Boolean(card && !card.manuallyAdded)}
                            aria-describedby="personal-word-help"
                            onChange={e => {
                                setWord(e.target.value);
                                setHint('');
                            }}
                        />
                    </Form.Group>
                    <p id="personal-word-help" className="small text-body-secondary">
                        Szót vagy többszavas kifejezést is megadhatsz a kurzus célnyelvén.
                    </p>
                    <Form.Group className="mb-3" controlId="personal-translation">
                        <Form.Label>Magyar jelentés</Form.Label>
                        <Form.Control
                            required
                            maxLength={200}
                            value={translation}
                            disabled={busy}
                            onChange={e => {
                                setTranslation(e.target.value);
                                setProvider(undefined);
                            }}
                        />
                        <GoogleTranslationAttribution provider={provider} />
                    </Form.Group>
                    <Form.Group className="mb-3">
                        <Form.Label>További saját magyar jelentések (legfeljebb 10)</Form.Label>
                        {acceptedMeanings.map((value, index) => (
                            <div key={index} className="d-flex gap-2 mb-2 align-items-start">
                                <Form.Control
                                    style={{ minWidth: 0 }}
                                    aria-label={`Saját alternatív jelentés ${index + 1}`}
                                    required
                                    maxLength={200}
                                    value={value}
                                    disabled={busy}
                                    onChange={e =>
                                        setAcceptedMeanings(previous =>
                                            previous.map((item, i) => (i === index ? e.target.value : item))
                                        )
                                    }
                                />
                                <Button
                                    type="button"
                                    variant="outline-danger"
                                    className="flex-shrink-0 text-nowrap"
                                    disabled={busy}
                                    aria-label={`Saját alternatív jelentés ${index + 1} törlése`}
                                    onClick={() =>
                                        setAcceptedMeanings(previous => previous.filter((_, i) => i !== index))
                                    }
                                >
                                    Törlés
                                </Button>
                            </div>
                        ))}
                        <Button
                            type="button"
                            variant="outline-info"
                            disabled={busy || acceptedMeanings.length >= 10}
                            onClick={() => setAcceptedMeanings(previous => [...previous, ''])}
                        >
                            Saját jelentés hozzáadása
                        </Button>
                        <Form.Text className="d-block text-body-secondary">
                            Ezek csak a te kártyádhoz tartoznak. Ha saját változatot adsz meg, a kártya saját
                            jelentésűvé válik; a közös fordítástár nem módosul.
                        </Form.Text>
                    </Form.Group>
                    <div className="d-flex gap-2 flex-wrap">
                        <Button
                            type="button"
                            variant="outline-info"
                            disabled={busy || !word.trim()}
                            onClick={() => suggest(false)}
                        >
                            Eltárolt jelentés
                        </Button>
                        <Button
                            type="button"
                            variant="outline-info"
                            disabled={busy || !eligibleWord || Boolean(retryAt)}
                            onClick={() => suggest(true)}
                        >
                            Szótári segítség
                        </Button>
                    </div>
                    {retryAt > 0 && !error && (
                        <Form.Text>A szótári segítséghez még várni kell.</Form.Text>
                    )}
                    {card && typeof card.personalMeaning === 'boolean' && (
                        <Alert variant="secondary" className="mt-3 mb-0">
                            {card.personalMeaning
                                ? 'Saját jelentés: csökkentett XP, a napi saját XP-keretből.'
                                : 'Automatikus jutalmazás: a kézzel felvett közös jelentés is teljes XP-t ér, és nem fogyasztja a napi saját XP-keretet.'}
                        </Alert>
                    )}
                    <p className="small mt-3 mb-0">
                        A kézi felvétel és a saját jelentés különböző besorolás. A saját jelentés csak a te kártyádat
                        módosítja. A szerkesztés megőrzi az SRS-haladást. Változatlan közös jelentéssel a felvett szó
                        teljes XP-t ér; saját jelentéssel csökkentett XP-t, napi keretig.
                    </p>
                    {card?.manuallyAdded && (
                        <div className="mt-3">
                            {confirmDelete ? (
                                <Alert variant="warning">
                                    A törlés a kártya SRS-haladását is eltávolítja.
                                    <div className="d-flex gap-2 mt-2">
                                        <Button type="button" variant="danger" disabled={busy} onClick={remove}>
                                            Végleges törlés
                                        </Button>
                                        <Button
                                            type="button"
                                            variant="secondary"
                                            disabled={busy}
                                            onClick={() => setConfirmDelete(false)}
                                        >
                                            Mégse
                                        </Button>
                                    </div>
                                </Alert>
                            ) : (
                                <Button
                                    type="button"
                                    variant="outline-danger"
                                    disabled={busy}
                                    onClick={() => setConfirmDelete(true)}
                                >
                                    Saját kártya törlése
                                </Button>
                            )}
                        </div>
                    )}
                </Modal.Body>
                <Modal.Footer>
                    <Button type="button" variant="secondary" disabled={busy} onClick={onClose}>
                        Bezárás
                    </Button>
                    <Button type="submit" variant="info" disabled={busy || !word.trim() || !translation.trim()}>
                        {busy && <Spinner size="sm" className="me-2" />}Mentés
                    </Button>
                </Modal.Footer>
            </Form>
        </Modal>
    );
}
