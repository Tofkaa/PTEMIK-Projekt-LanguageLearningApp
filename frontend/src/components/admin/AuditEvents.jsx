import { useEffect, useState } from 'react';
import { Alert, Badge, Button, Col, Form, Modal, Row, Table } from 'react-bootstrap';
import ListNavigation from '../ListNavigation';
import useCursorList from '../../hooks/useCursorList';
import { adminApi } from '../../services/adminApi';
import { formatToLocalTimestamp, formatToUtcForServer } from '../../utils/dateUtils';
import { editorAuditLabels } from '../../utils/editorAuditLabels';

const fields = [
    ['from', 'Időszak kezdete', 'datetime-local'],
    ['until', 'Időszak vége', 'datetime-local'],
    ['actorId', 'Végrehajtó azonosítója', 'text'],
    ['actorSystem', 'Rendszerfolyamat', 'text'],
    ['action', 'Műveletkód', 'text'],
    ['objectType', 'Objektumtípus', 'text'],
    ['objectId', 'Objektum azonosítója', 'text'],
];

const filterHelp = {
    actorId: 'A műveletet végző fiók teljes UUID-ja.',
    actorSystem: 'Automatikus műveletet végző folyamat neve vagy annak részlete.',
    action: 'A művelet neve vagy részlete, például REWARD_ITEM_CREATED vagy CREATED.',
    objectType: 'A művelettel érintett adat típusa, például REWARD_ITEM vagy REWARD_.',
    objectId: 'A módosított elem teljes UUID-ja, például egy bolti elem azonosítója.',
};

const actor = event => event.actorSystem || event.actorId || 'Azonosítatlan';
const outcome = event => (event.outcome === 'SUCCEEDED' ? 'Sikeres' : 'Sikertelen');
const actionGroups = [
    [/^(LOGIN_|LOGOUT$|TOTP_|OAUTH_|PASSWORD_)/, 'Fiókbiztonság', 'warning'],
    [/^(ACCOUNT_|ROLE_|EMAIL_)/, 'Fiók', 'info'],
    [/^(ASSIGNMENT_|CLASSROOM_)/, 'Osztályterem', 'primary'],
    [/^(CURRICULUM_|COURSE_|TOPIC_|LESSON_|EXERCISE_)/, 'Tananyag', 'success'],
    [/^(DICTIONARY_|VOCABULARY_)/, 'Szótár', 'primary'],
    [/^ACHIEVEMENT_/, 'Kitüntetés', 'success'],
    [/^REWARD_ITEM_/, 'Profilbolt', 'info'],
    [/^AUDIT_/, 'Audit', 'secondary'],
];

function AuditAction({ action }) {
    const [, label, variant] = actionGroups.find(([pattern]) => pattern.test(action)) ?? [null, 'Egyéb', 'secondary'];
    return (
        <>
            <Badge bg={variant} text={['info', 'warning'].includes(variant) ? 'dark' : undefined}>
                {label}
            </Badge>
            {editorAuditLabels[action] && <div className="mt-1 fw-semibold">{editorAuditLabels[action]}</div>}
            <div className="small mt-1">{action}</div>
        </>
    );
}

const difficulties = { EASY: 'Könnyű', MEDIUM: 'Közepes', HARD: 'Nehéz' };
const translationActions = new Set(['DICTIONARY_PROVIDER_REQUEST', 'DICTIONARY_PROVIDER_LIMITED']);
const translationSources = {
    PERSONAL_CARD: 'Szótárhub, saját kártya',
    WORD_LOOKUP: 'Szótári szókeresés',
    KNOWN_WORDS: 'Ismert szavak kötegelt felvétele',
    ADMIN_DICTIONARY_PREVIEW: 'Admin szótári előnézet',
    ADMIN_COURSE_PROBE: 'Admin kurzus szótári próbája',
};
const translationReasons = {
    LEARNER_QUOTA: 'Tanulói fordítási keret',
    PROVIDER_QUOTA: 'Szolgáltatói fordítási keret',
    PROVIDER_UNAVAILABLE: 'A fordítás sikertelen volt',
};

function AuditDetail({ event, close }) {
    const [result, setResult] = useState(null);

    useEffect(() => {
        const controller = new AbortController();
        adminApi
            .getAuditDetail(event.eventId, controller.signal)
            .then(({ data }) => {
                if (!controller.signal.aborted) setResult({ data });
            })
            .catch(() => {
                if (!controller.signal.aborted) setResult({ error: 'Az esemény részletei nem tölthetők be.' });
            });
        return () => controller.abort();
    }, [event.eventId]);

    const detail = result?.data;
    const translation = translationActions.has(detail?.action) ? detail.after : null;
    return (
        <Modal show onHide={close} size="lg" aria-labelledby="audit-detail-title" contentClassName="bg-dark text-light">
            <Modal.Header closeButton closeLabel="Bezárás" closeVariant="white">
                <Modal.Title id="audit-detail-title">{editorAuditLabels[event.action] || event.action}</Modal.Title>
            </Modal.Header>
            <Modal.Body>
                {result?.error && <Alert variant="danger">{result.error}</Alert>}
                {!result && <p role="status">Az esemény betöltése…</p>}
                {detail && (
                    <>
                        <dl className="mb-3">
                            <dt>Időpont</dt>
                            <dd>{formatToLocalTimestamp(detail.occurredAt)}</dd>
                            <dt>Végrehajtó</dt>
                            <dd>{actor(detail)}</dd>
                            <dt>Érintett objektum</dt>
                            <dd>
                                {detail.objectType} {detail.objectId}
                            </dd>
                            <dt>Eredmény</dt>
                            <dd>{outcome(detail)}</dd>
                            <dt>Eseményazonosító</dt>
                            <dd>{detail.eventId}</dd>
                            {editorAuditLabels[detail.action] && (
                                <>
                                    <dt>Műveletkód</dt>
                                    <dd>{detail.action}</dd>
                                </>
                            )}
                            {detail.subjectId && (
                                <>
                                    <dt>Érintett fiók</dt>
                                    <dd>{detail.subjectId}</dd>
                                </>
                            )}
                            {detail.reason && (
                                <>
                                    <dt>Indoklás</dt>
                                    <dd className="text-break">{translationReasons[detail.reason] || detail.reason}</dd>
                                </>
                            )}
                        </dl>
                        {detail.action === 'EXERCISE_DIFFICULTY_CHANGED' && detail.before && detail.after && (
                            <p>
                                {'Nehézség: '}
                                <strong>
                                    {difficulties[detail.before.difficulty] || detail.before.difficulty}{' → '}
                                    {difficulties[detail.after.difficulty] || detail.after.difficulty}
                                </strong>
                            </p>
                        )}
                        {['EXERCISE_COPIED', 'EXERCISE_MOVED'].includes(detail.action) &&
                            detail.before &&
                            detail.after && (
                                <p>
                                    Forráslecke: <strong>{detail.before.lessonTitle}</strong>
                                    <br />
                                    Céllecke: <strong>{detail.after.lessonTitle}</strong>
                                </p>
                            )}
                        {translation ? (
                            <dl className="mb-0">
                                <dt>Forrás</dt>
                                <dd>{translationSources[translation.source] || translation.source}</dd>
                                <dt>Keresés</dt>
                                <dd className="text-break">{translation.queries.join(' · ')}</dd>
                                <dt>Szolgáltató és nyelvirány</dt>
                                <dd>
                                    {translation.provider} · {translation.sourceLanguage} → {translation.targetLanguage}
                                </dd>
                                <dt>Kérés kezdete</dt>
                                <dd>{formatToLocalTimestamp(translation.requestedAt)}</dd>
                                <dt>Hálózati azonosító</dt>
                                <dd className="text-break">{translation.network}</dd>
                                {translation.requestId && (
                                    <>
                                        <dt>HTTP-kérés azonosítója</dt>
                                        <dd className="text-break">{translation.requestId}</dd>
                                    </>
                                )}
                            </dl>
                        ) : (
                            <Row>
                                {[
                                    ['before', 'Korábbi értékek'],
                                    ['after', 'Új értékek'],
                                ].map(([key, label]) => (
                                    <Col md={6} key={key}>
                                        <h3 className="h6">{label}</h3>
                                        {detail[key] ? (
                                            <pre className="bg-black p-3 rounded text-wrap text-break">
                                                {JSON.stringify(detail[key], null, 2)}
                                            </pre>
                                        ) : (
                                            <p className="text-secondary">Nincs rögzített érték.</p>
                                        )}
                                    </Col>
                                ))}
                            </Row>
                        )}
                    </>
                )}
            </Modal.Body>
        </Modal>
    );
}

export default function AuditEvents() {
    const [draft, setDraft] = useState({});
    const [applied, setApplied] = useState({ input: {}, filters: {} });
    const [selected, setSelected] = useState(null);
    const [canExport, setCanExport] = useState(false);
    const [exporting, setExporting] = useState(false);
    const [feedback, setFeedback] = useState('');
    const [filterOptions, setFilterOptions] = useState({});
    const { filters } = applied;
    const list = useCursorList(adminApi.getAuditEvents, filters);
    const filtersChanged = fields.some(([name]) => (draft[name] ?? '').trim() !== (applied.input[name] ?? '').trim());
    const completePeriod = filters.from && filters.until;

    useEffect(() => {
        const controller = new AbortController();
        adminApi
            .getAuditFilterOptions(controller.signal)
            .then(({ data }) => {
                if (!controller.signal.aborted) setFilterOptions(data ?? {});
            })
            .catch(() => {});
        adminApi
            .getAuditExportAccess(controller.signal)
            .then(({ data }) => {
                if (!controller.signal.aborted) setCanExport(data?.allowed === true);
            })
            .catch(() => {});
        return () => controller.abort();
    }, []);

    useEffect(() => {
        window.addEventListener('adminActionOccurred', list.reload);
        return () => window.removeEventListener('adminActionOccurred', list.reload);
    }, [list.reload]);

    function applyFilters(event) {
        event.preventDefault();
        const next = {};
        try {
            for (const [name, , type] of fields) {
                const value = draft[name]?.trim();
                if (value) next[name] = type === 'datetime-local' ? formatToUtcForServer(value) : value;
            }
        } catch (error) {
            setFeedback(error.message);
            return;
        }
        if (next.from && next.until && next.from >= next.until) {
            setFeedback('Az időszak vége legyen később a kezdeténél.');
            return;
        }
        setFeedback('');
        setApplied({ input: draft, filters: next });
        list.first();
    }

    async function download() {
        setExporting(true);
        setFeedback('');
        try {
            const { data } = await adminApi.exportAudit(filters);
            const file = URL.createObjectURL(new Blob([JSON.stringify(data, null, 2)], { type: 'application/json' }));
            const link = document.createElement('a');
            link.href = file;
            link.download = 'languageapp-audit.json';
            document.body.append(link);
            link.click();
            link.remove();
            setTimeout(() => URL.revokeObjectURL(file), 1000);
            list.first();
        } catch (error) {
            setFeedback(error.response?.data?.message || 'Az auditexport nem sikerült.');
        } finally {
            setExporting(false);
        }
    }

    return (
        <>
            <Form onSubmit={applyFilters} className="mb-3" aria-label="Auditszűrők">
                <Row className="g-2">
                    {fields.map(([name, label, type]) => (
                        <Col sm={6} xl={4} key={name}>
                            <Form.Group controlId={`audit-filter-${name}`}>
                                <Form.Label>{label}</Form.Label>
                                <Form.Control
                                    type={type}
                                    aria-describedby={filterHelp[name] ? 'audit-help-' + name : undefined}
                                    value={draft[name] ?? ''}
                                    maxLength={type === 'text' ? 100 : undefined}
                                    list={
                                        ['actorSystem', 'action', 'objectType'].includes(name)
                                            ? `audit-options-${name}`
                                            : undefined
                                    }
                                    onChange={event => {
                                        const value = event.target.value;
                                        setDraft(previous => ({ ...previous, [name]: value }));
                                    }}
                                />
                                {['actorSystem', 'action', 'objectType'].includes(name) && (
                                    <datalist id={`audit-options-${name}`}>
                                        {(filterOptions[name] ?? []).map(value => (
                                            <option key={value} value={value} />
                                        ))}
                                    </datalist>
                                )}
                                {filterHelp[name] && (
                                    <Form.Text id={'audit-help-' + name}>{filterHelp[name]}</Form.Text>
                                )}
                            </Form.Group>
                        </Col>
                    ))}
                </Row>
                <div className="d-flex flex-wrap gap-2 mt-3">
                    <Button type="submit" variant="outline-info">
                        Szűrés
                    </Button>
                    <Button
                        type="button"
                        variant="outline-secondary"
                        onClick={() => {
                            setDraft({});
                            setApplied({ input: {}, filters: {} });
                            setFeedback('');
                            list.first();
                        }}
                    >
                        Szűrők törlése
                    </Button>
                    {canExport && (
                        <Button
                            type="button"
                            variant="outline-light"
                            onClick={download}
                            disabled={
                                exporting || filtersChanged || !completePeriod || list.pending || Boolean(list.error)
                            }
                        >
                            {exporting ? 'Exportálás…' : 'Szűrt események exportálása'}
                        </Button>
                    )}
                </div>
                {canExport && !completePeriod && <Form.Text>Az exporthoz add meg és alkalmazd az időszakot.</Form.Text>}
                {canExport && completePeriod && filtersChanged && (
                    <Form.Text>Exportálás előtt alkalmazd a módosított szűrőket.</Form.Text>
                )}
            </Form>
            {feedback && (
                <Alert variant="warning" dismissible onClose={() => setFeedback('')} closeLabel="Üzenet bezárása">
                    {feedback}
                </Alert>
            )}
            <ListNavigation list={list} label="Auditesemények" position="top" />
            <div
                className="table-responsive"
                role="region"
                tabIndex={0}
                aria-label="Auditesemények táblázata"
                aria-busy={list.pending}
            >
                <Table variant="dark" hover className="align-middle audit-events-table">
                    <caption className="visually-hidden">Auditesemények és eredményük</caption>
                    <thead>
                        <tr>
                            <th scope="col">Időpont</th>
                            <th scope="col">Végrehajtó</th>
                            <th scope="col">Művelet</th>
                            <th scope="col">Érintett objektum</th>
                            <th scope="col" className="text-nowrap">
                                Eredmény
                            </th>
                            <th scope="col">Részletek</th>
                        </tr>
                    </thead>
                    <tbody>
                        {list.visibleItems.length === 0 && !list.pending && !list.error && (
                            <tr>
                                <td colSpan={6}>Nincs a szűrésnek megfelelő auditesemény.</td>
                            </tr>
                        )}
                        {list.visibleItems.map(event => (
                            <tr key={event.eventId}>
                                <td>{formatToLocalTimestamp(event.occurredAt)}</td>
                                <td>
                                    <span className="text-break">{actor(event)}</span>
                                </td>
                                <td>
                                    <AuditAction action={event.action} />
                                </td>
                                <td>
                                    {event.objectType}
                                    {event.objectId && <div className="small text-break">{event.objectId}</div>}
                                </td>
                                <td>{outcome(event)}</td>
                                <td>
                                    <Button
                                        size="sm"
                                        variant="outline-info"
                                        className="text-nowrap"
                                        disabled={list.pending}
                                        onClick={() => setSelected(event)}
                                    >
                                        Megtekintés
                                    </Button>
                                </td>
                            </tr>
                        ))}
                    </tbody>
                </Table>
            </div>
            <ListNavigation list={list} label="Auditesemények" />
            {selected && <AuditDetail key={selected.eventId} event={selected} close={() => setSelected(null)} />}
        </>
    );
}
