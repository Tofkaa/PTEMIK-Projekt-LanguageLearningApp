import { useEffect, useRef, useState } from 'react';
import { Alert, Badge, Button, ButtonGroup, Form, Modal, Spinner, Table } from 'react-bootstrap';
import api from '../../services/api';
import { useAuth } from '../../context/AuthContext';
import { getAuthEpoch } from '../../services/authSession';
import useCursorList from '../../hooks/useCursorList';
import ListNavigation from '../ListNavigation';
import { formatToLocalTimestamp } from '../../utils/dateUtils';
import LearningFeedback from '../LearningFeedback';
import GoogleTranslationAttribution from '../GoogleTranslationAttribution';

const failure = error => error.response?.data?.message || 'A művelet nem sikerült. Próbáld újra.';
const auditChanged = () => window.dispatchEvent(new Event('adminActionOccurred'));

export default function DictionaryManager() {
    const { user } = useAuth();
    // Clear open editors and provider previews when the administrator session changes.
    return <DictionaryTools key={JSON.stringify([getAuthEpoch(), user?.userId])} />;
}

function DictionaryTools() {
    const [mode, setMode] = useState('shared');
    return (
        <>
            <ButtonGroup className="mb-4" aria-label="Szótárkezelés típusa">
                <Button
                    variant={mode === 'shared' ? 'info' : 'outline-info'}
                    aria-pressed={mode === 'shared'}
                    onClick={() => setMode('shared')}
                >
                    Közös fordítástár
                </Button>
                <Button
                    variant={mode === 'support' ? 'info' : 'outline-info'}
                    aria-pressed={mode === 'support'}
                    onClick={() => setMode('support')}
                >
                    Tanulói kártyák
                </Button>
            </ButtonGroup>
            {mode === 'shared' ? <SharedTranslations /> : <SupportCards />}
        </>
    );
}

function SharedTranslations() {
    const [q, setQ] = useState(''),
        [language, setLanguage] = useState(''),
        [state, setState] = useState('ALL');
    const [selected, setSelected] = useState(null),
        [notice, setNotice] = useState('');
    const list = useCursorList((params, signal) => api.get('/admin/dictionary', { params, signal }), {
        q,
        language,
        state,
    });
    const [languages, setLanguages] = useState(null);
    const [languageError, setLanguageError] = useState(false);
    const [attempt, setAttempt] = useState(0);
    useEffect(() => {
        const controller = new AbortController();
        api.get('/admin/dictionary/source-languages', { signal: controller.signal, skipGlobalError: true })
            .then(({ data }) => {
                if (!controller.signal.aborted)
                    setLanguages(Array.isArray(data) ? data.filter(code => typeof code === 'string' && code) : []);
            })
            .catch(() => {
                if (!controller.signal.aborted) setLanguageError(true);
            });
        return () => controller.abort();
    }, [attempt]);
    return (
        <>
            <p>
                A javítás minden kapcsolt, közös jelentésű kártyán megjelenik, az SRS-haladás megtartásával. A saját
                jelentéseket nem írja felül.
            </p>
            <LearningFeedback
                feedback={notice ? { type: 'success', msg: notice } : null}
                onDismiss={() => setNotice('')}
            />
            <Form.Label htmlFor="dictionary-query">Keresés szó, jelentés vagy teljes UUID alapján</Form.Label>
            <Form.Control
                id="dictionary-query"
                maxLength={100}
                value={q}
                onChange={e => setQ(e.target.value)}
                className="mb-3"
            />
            <div className="d-flex gap-3 flex-wrap mb-3">
                <Form.Group controlId="dictionary-language">
                    <Form.Label>Forrásnyelv kódja</Form.Label>
                    <Form.Select value={language} disabled={!languages} onChange={e => setLanguage(e.target.value)}>
                        <option value="">Minden nyelv</option>
                        {languages?.map(code => (
                            <option key={code} value={code}>
                                {code}
                            </option>
                        ))}
                    </Form.Select>
                    {languageError && (
                        <Button
                            size="sm"
                            variant="link"
                            onClick={() => {
                                setLanguageError(false);
                                setAttempt(value => value + 1);
                            }}
                        >
                            Nyelvkódok újratöltése
                        </Button>
                    )}
                </Form.Group>
                <Form.Group controlId="dictionary-state">
                    <Form.Label>Fordítás állapota</Form.Label>
                    <Form.Select value={state} onChange={e => setState(e.target.value)}>
                        <option value="ALL">Összes</option>
                        <option value="ACTIVE">Használható</option>
                        <option value="INVALID">Felülvizsgálat alatt</option>
                        <option value="MISSING">Hiányzó jelentés</option>
                    </Form.Select>
                </Form.Group>
            </div>
            <ReadStatus list={list} />
            <ListNavigation list={list} label="Közös fordítások" position="top" />
            <Table responsive variant="dark" className="admin-dictionary-table" aria-busy={list.pending}>
                <caption className="visually-hidden">Közös fordítások és kapcsolt kártyák</caption>
                <thead>
                    <tr>
                        <th scope="col">Szó / nyelv</th>
                        <th scope="col">Magyar jelentés</th>
                        <th scope="col">Állapot</th>
                        <th scope="col">Kapcsolt kártyák</th>
                        <th scope="col" className="dictionary-action">
                            Művelet
                        </th>
                    </tr>
                </thead>
                <tbody>
                    {list.visibleItems.map(row => (
                        <tr key={row.translationId}>
                            <th scope="row">
                                {row.word} ({row.sourceLanguage})
                            </th>
                            <td>
                                {row.acceptedMeanings?.length > 0 && <span className="small">Fő jelentés: </span>}
                                {row.translation || 'Nincs jelentés'}
                                {row.provider === 'GOOGLE_TRANSLATE' && (
                                    <div>
                                        <GoogleTranslationAttribution provider={row.provider} />
                                    </div>
                                )}
                                {row.provider === 'MYMEMORY' && (
                                    <div className="small text-secondary">Forrás: MyMemory</div>
                                )}
                                {!row.invalidated && row.acceptedMeanings?.length > 0 && (
                                    <div className="small text-secondary">
                                        További elfogadott jelentések: {row.acceptedMeanings.join(', ')}
                                    </div>
                                )}
                            </td>
                            <td>
                                <Badge bg={row.invalidated ? 'warning' : row.translation ? 'success' : 'secondary'}>
                                    {row.invalidated
                                        ? 'Felülvizsgálat alatt'
                                        : row.translation
                                          ? 'Használható'
                                          : 'Hiányzó'}
                                </Badge>{' '}
                                {row.origin}
                            </td>
                            <td>{row.linkedCards}</td>
                            <td className="dictionary-action">
                                <Button
                                    disabled={list.pending}
                                    variant="outline-info"
                                    size="sm"
                                    onClick={() => setSelected(row)}
                                    aria-label={`${row.word} közös fordításának kezelése`}
                                >
                                    Kezelés
                                </Button>
                            </td>
                        </tr>
                    ))}
                </tbody>
            </Table>
            {!list.pending && !list.items.length && !list.error && <p>Nincs a szűrésnek megfelelő közös fordítás.</p>}
            <ListNavigation list={list} label="Közös fordítások" />
            {selected && (
                <TranslationEditor
                    key={selected.translationId}
                    row={selected}
                    onClose={() => {
                        setSelected(null);
                        list.reload();
                    }}
                    onSaved={message => {
                        setSelected(null);
                        setNotice(message);
                        list.reload();
                        auditChanged();
                    }}
                />
            )}
        </>
    );
}

function ReadStatus({ list }) {
    return (
        <>
            {list.isLoading && (
                <Spinner animation="border" role="status">
                    <span className="visually-hidden">Betöltés</span>
                </Spinner>
            )}
            {list.error && (
                <Alert variant="danger">
                    {'A lista nem tölthető be. '}
                    <Button variant="outline-danger" onClick={list.reload}>
                        Újrapróbálás
                    </Button>
                </Alert>
            )}
        </>
    );
}

function TranslationEditor({ row, onClose, onSaved }) {
    const [translation, setTranslation] = useState(row.translation || ''),
        [reason, setReason] = useState('');
    const [acceptedMeanings, setAcceptedMeanings] = useState(row.acceptedMeanings || []);
    const [proposal, setProposal] = useState(null),
        [confirm, setConfirm] = useState(false);
    const [busy, setBusy] = useState(false),
        [error, setError] = useState('');
    const alive = useRef(true);
    useEffect(() => {
        alive.current = true;
        return () => {
            alive.current = false;
        };
    }, []);
    const run = async action => {
        if (busy) return;
        setBusy(true);
        setError('');
        try {
            const body = { version: row.version, translation, acceptedMeanings, reason };
            const base = `/admin/dictionary/${row.translationId}`;
            if (action === 'preview') {
                const response = await api.post(`${base}/preview`, body);
                if (alive.current) {
                    setProposal(response.data);
                    auditChanged();
                }
            } else {
                if (action === 'save') await api.put(base, body);
                else if (action === 'invalidate') await api.post(`${base}/invalidate`, body);
                else await api.post(`${base}/accept`, { previewToken: proposal.previewToken, reason });
                if (alive.current)
                    onSaved(
                        action === 'invalidate'
                            ? 'A közös fordítás és kapcsolt kártyái felülvizsgálat alatt állnak. Az SRS-haladás megmaradt.'
                            : 'A jelentést és kapcsolt kártyáit frissítettük, az SRS-haladás megtartásával.'
                    );
            }
        } catch (e) {
            if (alive.current) setError(failure(e));
        } finally {
            if (alive.current) setBusy(false);
        }
    };
    return (
        <Modal show centered contentClassName="bg-dark text-light" onHide={busy ? undefined : onClose}>
            <Modal.Header closeButton={!busy}>
                <Modal.Title>{row.word} – közös fordítás</Modal.Title>
            </Modal.Header>
            <Form
                onSubmit={e => {
                    e.preventDefault();
                    void run('save');
                }}
            >
                <Modal.Body>
                    {error && (
                        <Alert variant="danger" role="alert">
                            {error}
                        </Alert>
                    )}
                    <p>
                        Nyelvpár: {row.sourceLanguage} → {row.targetLanguage}{'. Érintett kapcsolt kártyák: '}
                        {row.linkedCards}.
                    </p>
                    <Form.Group controlId="shared-meaning" className="mb-3">
                        <Form.Label>Javított magyar jelentés</Form.Label>
                        <Form.Control
                            required
                            maxLength={200}
                            value={translation}
                            disabled={busy}
                            onChange={e => setTranslation(e.target.value)}
                        />
                    </Form.Group>
                    <Form.Group className="mb-3">
                        <Form.Label>További elfogadott magyar jelentések (legfeljebb 10)</Form.Label>
                        {acceptedMeanings.map((value, index) => (
                            <div key={index} className="d-flex gap-2 mb-2 align-items-start">
                                <Form.Control
                                    className="min-w-0"
                                    style={{ minWidth: 0 }}
                                    aria-label={`Alternatív jelentés ${index + 1}`}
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
                                    aria-label={`Alternatív jelentés ${index + 1} törlése`}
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
                            Jelentés hozzáadása
                        </Button>
                    </Form.Group>
                    <Form.Group controlId="shared-reason" className="mb-3">
                        <Form.Label>Adminisztrátori indoklás</Form.Label>
                        <Form.Control
                            required
                            maxLength={500}
                            value={reason}
                            disabled={busy}
                            onChange={e => setReason(e.target.value)}
                        />
                    </Form.Group>
                    <Button
                        type="button"
                        variant="outline-info"
                        disabled={busy || !reason.trim()}
                        onClick={() => run('preview')}
                    >
                        Új szótári javaslat lekérése
                    </Button>
                    {proposal && (
                        <Alert variant="info" className="mt-3">
                            <p>
                                Új szótári javaslat: <strong>{proposal.translation}</strong>
                            </p>
                            <GoogleTranslationAttribution provider={proposal.provider} />
                            <p>
                                A lekérés még nem módosította az eltárolt jelentést. A javaslat 15 percig fogadható el.
                                Elfogadása csak a fő jelentést módosítja; a szerkesztett alternatívákat külön mentsd.
                            </p>
                            <Button type="button" disabled={busy || !reason.trim()} onClick={() => run('accept')}>
                                Javaslat elfogadása és mentése
                            </Button>
                        </Alert>
                    )}
                    <div className="mt-3">
                        {confirm ? (
                            <Alert variant="warning">
                                A kapcsolt kártyák átmenetileg nem lesznek gyakorolhatók. Az SRS-haladás és a korábbi
                                jelentés megmarad.
                                <div className="mt-2 d-flex gap-2">
                                    <Button
                                        type="button"
                                        variant="danger"
                                        disabled={busy || !reason.trim()}
                                        onClick={() => run('invalidate')}
                                    >
                                        Érvénytelenítés megerősítése
                                    </Button>
                                    <Button
                                        type="button"
                                        variant="secondary"
                                        disabled={busy}
                                        onClick={() => setConfirm(false)}
                                    >
                                        Mégse
                                    </Button>
                                </div>
                            </Alert>
                        ) : (
                            <Button
                                type="button"
                                variant="outline-warning"
                                disabled={busy || !reason.trim() || row.invalidated}
                                onClick={() => setConfirm(true)}
                            >
                                Érvénytelenítés
                            </Button>
                        )}
                    </div>
                </Modal.Body>
                <Modal.Footer>
                    <Button type="button" variant="secondary" disabled={busy} onClick={onClose}>
                        Bezárás
                    </Button>
                    <Button type="submit" variant="info" disabled={busy || !translation.trim() || !reason.trim()}>
                        Közös javítás mentése
                    </Button>
                </Modal.Footer>
            </Form>
        </Modal>
    );
}

function SupportCards() {
    const [q, setQ] = useState(''),
        [selected, setSelected] = useState(null);
    const users = useCursorList((params, signal) => api.get('/admin/users', { params, signal }), { q });
    if (selected)
        return (
            <>
                <p>
                    <strong>{selected.name}</strong> – {selected.email}
                </p>
                <Button variant="outline-secondary" className="mb-3" onClick={() => setSelected(null)}>
                    Másik felhasználó kiválasztása
                </Button>
                <UserCards key={selected.userId} owner={selected.userId} />
            </>
        );
    return (
        <>
            <p>
                Támogatási kéréshez vagy hibabejelentéshez válassz ki egy konkrét felhasználót. Javításhoz és törléshez
                kötelező indoklás tartozik.
            </p>
            <Form.Label htmlFor="support-user-search">
                Felhasználó keresése név, e-mail vagy teljes UUID alapján
            </Form.Label>
            <Form.Control
                id="support-user-search"
                maxLength={100}
                value={q}
                onChange={e => setQ(e.target.value)}
                className="mb-3"
            />
            <ReadStatus list={users} />
            <ListNavigation list={users} label="Támogatási felhasználók" position="top" />
            <Table responsive variant="dark" aria-busy={users.pending}>
                <thead>
                    <tr>
                        <th scope="col">Felhasználó</th>
                        <th scope="col">E-mail</th>
                        <th scope="col">Kártyák</th>
                    </tr>
                </thead>
                <tbody>
                    {users.visibleItems.map(row => (
                        <tr key={row.userId}>
                            <th scope="row">{row.name}</th>
                            <td>{row.email}</td>
                            <td>
                                <Button
                                    size="sm"
                                    variant="outline-info"
                                    disabled={users.pending || row.role === 'DELETED'}
                                    onClick={() => setSelected(row)}
                                    aria-label={`${row.email} kártyáinak megnyitása`}
                                >
                                    Megnyitás
                                </Button>
                            </td>
                        </tr>
                    ))}
                </tbody>
            </Table>
            <ListNavigation list={users} label="Támogatási felhasználók" />
        </>
    );
}

function UserCards({ owner }) {
    const [q, setQ] = useState(''),
        [selected, setSelected] = useState(null),
        [notice, setNotice] = useState('');
    const list = useCursorList(
        (params, signal) => api.get(`/admin/dictionary/users/${owner}/cards`, { params, signal }),
        { q },
        owner
    );
    return (
        <>
            <LearningFeedback
                feedback={notice ? { type: 'success', msg: notice } : null}
                onDismiss={() => setNotice('')}
            />
            <Form.Label htmlFor="support-card-query">Keresés szó, jelentés, kurzus vagy teljes UUID alapján</Form.Label>
            <Form.Control
                id="support-card-query"
                maxLength={100}
                value={q}
                onChange={e => setQ(e.target.value)}
                className="mb-3"
            />
            <ReadStatus list={list} />
            <ListNavigation list={list} label="Tanulói kártyák" position="top" />
            <Table responsive variant="dark" className="admin-dictionary-table" aria-busy={list.pending}>
                <thead>
                    <tr>
                        <th scope="col">Szó / kurzus</th>
                        <th scope="col">Jelentés</th>
                        <th scope="col">SRS</th>
                        <th scope="col" className="dictionary-action">
                            Művelet
                        </th>
                    </tr>
                </thead>
                <tbody>
                    {list.visibleItems.map(row => (
                        <tr key={row.vocabularyId}>
                            <th scope="row">
                                {row.word}
                                <div className="small fw-normal">{row.courseTitle}</div>
                            </th>
                            <td>
                                {row.translation}
                                {row.manuallyAdded && (
                                    <Badge bg="secondary" className="ms-2">
                                        Kézzel felvett
                                    </Badge>
                                )}
                                {row.personalMeaning && (
                                    <Badge bg="info" className="ms-2">
                                        Saját jelentés
                                    </Badge>
                                )}
                                {row.suspended && (
                                    <Badge bg="warning" className="ms-2">
                                        Felülvizsgálat alatt
                                    </Badge>
                                )}
                            </td>
                            <td>
                                Szint {row.srsLevel}
                                <div className="small">{formatToLocalTimestamp(row.nextPracticeAt)}</div>
                            </td>
                            <td className="dictionary-action">
                                <Button
                                    disabled={list.pending}
                                    variant="outline-info"
                                    size="sm"
                                    onClick={() => setSelected(row)}
                                    aria-label={`${row.word} tanulói kártyájának kezelése`}
                                >
                                    Kezelés
                                </Button>
                            </td>
                        </tr>
                    ))}
                </tbody>
            </Table>
            {!list.pending && !list.items.length && !list.error && (
                <p>A felhasználónak nincs a keresésnek megfelelő kártyája.</p>
            )}
            <ListNavigation list={list} label="Tanulói kártyák" />
            {selected && (
                <SupportEditor
                    key={selected.vocabularyId}
                    owner={owner}
                    row={selected}
                    onClose={() => {
                        setSelected(null);
                        list.reload();
                    }}
                    onSaved={message => {
                        setSelected(null);
                        setNotice(message);
                        list.reload();
                        auditChanged();
                    }}
                />
            )}
        </>
    );
}

function SupportEditor({ owner, row, onClose, onSaved }) {
    const [translation, setTranslation] = useState(row.translation),
        [reason, setReason] = useState('');
    const [confirm, setConfirm] = useState(false),
        [busy, setBusy] = useState(false),
        [error, setError] = useState('');
    const alive = useRef(true);
    useEffect(() => {
        alive.current = true;
        return () => {
            alive.current = false;
        };
    }, []);
    const run = async remove => {
        if (busy) return;
        setBusy(true);
        setError('');
        try {
            const data = { translation, reason, version: row.version };
            const path = `/admin/dictionary/users/${owner}/cards/${row.vocabularyId}`;
            if (remove) await api.delete(path, { data });
            else await api.put(path, data);
            if (alive.current)
                onSaved(
                    remove
                        ? 'A kártyát és SRS-haladását töröltük. A napi felvételi keret nem változott.'
                        : 'Az egyéni jelentést javítottuk, az SRS-adatok és a személyes besorolás megtartásával.'
                );
        } catch (e) {
            if (alive.current) setError(failure(e));
        } finally {
            if (alive.current) setBusy(false);
        }
    };
    return (
        <Modal show centered contentClassName="bg-dark text-light" onHide={busy ? undefined : onClose}>
            <Modal.Header closeButton={!busy}>
                <Modal.Title>{row.word} – egyéni kártyajavítás</Modal.Title>
            </Modal.Header>
            <Form
                onSubmit={e => {
                    e.preventDefault();
                    void run(false);
                }}
            >
                <Modal.Body>
                    {error && (
                        <Alert variant="danger" role="alert">
                            {error}
                        </Alert>
                    )}
                    <p>
                        Csak ez a kártya változik. Az SRS-szint és ismétlési időpont megmarad. A közös fordításhoz
                        tartozó kapcsolat megszűnik, így egy későbbi közös javítás nem írja felül ezt az egyéni
                        javítást.
                    </p>
                    <Form.Group className="mb-3" controlId="support-meaning">
                        <Form.Label>Javított magyar jelentés</Form.Label>
                        <Form.Control
                            required
                            maxLength={200}
                            disabled={busy}
                            value={translation}
                            onChange={e => setTranslation(e.target.value)}
                        />
                    </Form.Group>
                    <Form.Group className="mb-3" controlId="support-reason">
                        <Form.Label>Támogatási indoklás</Form.Label>
                        <Form.Control
                            required
                            maxLength={500}
                            disabled={busy}
                            value={reason}
                            onChange={e => setReason(e.target.value)}
                        />
                    </Form.Group>
                    {confirm ? (
                        <Alert variant="warning">
                            A törlés a kártya teljes SRS-haladását is eltávolítja.
                            <div className="d-flex gap-2 mt-2">
                                <Button
                                    type="button"
                                    variant="danger"
                                    disabled={busy || !reason.trim()}
                                    onClick={() => run(true)}
                                >
                                    Kártyatörlés megerősítése
                                </Button>
                                <Button
                                    type="button"
                                    variant="secondary"
                                    disabled={busy}
                                    onClick={() => setConfirm(false)}
                                >
                                    Mégse
                                </Button>
                            </div>
                        </Alert>
                    ) : (
                        <Button
                            type="button"
                            variant="outline-danger"
                            disabled={busy || !reason.trim()}
                            onClick={() => setConfirm(true)}
                        >
                            Kártya törlése
                        </Button>
                    )}
                </Modal.Body>
                <Modal.Footer>
                    <Button type="button" variant="secondary" disabled={busy} onClick={onClose}>
                        Bezárás
                    </Button>
                    <Button type="submit" variant="info" disabled={busy || !reason.trim() || !translation.trim()}>
                        Egyéni javítás mentése
                    </Button>
                </Modal.Footer>
            </Form>
        </Modal>
    );
}
