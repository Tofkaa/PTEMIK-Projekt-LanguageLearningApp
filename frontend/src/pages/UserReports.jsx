import { useEffect, useState } from 'react';
import { Alert, Badge, Button, Card, Form, Spinner, Table } from 'react-bootstrap';
import api from '../services/api';
import useCursorList from '../hooks/useCursorList';
import ListNavigation from '../components/ListNavigation';
import { formatToLocalTimestamp } from '../utils/dateUtils';
import { reportCategories, reportStatuses, reportStatusColors } from '../utils/reportLabels';

const errorMessage = error => error.response?.data?.message || 'A művelet nem sikerült. Próbáld újra.';

export default function UserReports() {
    const [contact, setContact] = useState(undefined);
    const [contactError, setContactError] = useState(false);
    const [category, setCategory] = useState('OTHER');
    const [title, setTitle] = useState('');
    const [description, setDescription] = useState('');
    const [emailExpected, setEmailExpected] = useState(false);
    const [created, setCreated] = useState(null);
    const [busy, setBusy] = useState(false);
    const [error, setError] = useState('');
    const [copyNotice, setCopyNotice] = useState('');
    const list = useCursorList((params, signal) => api.get('/reports', { params, signal }));
    useEffect(() => {
        const controller = new AbortController();
        api.get('/reports/contact', { signal: controller.signal })
            .then(({ data }) => {
                if (!controller.signal.aborted) setContact(data.email || null);
            })
            .catch(() => {
                if (!controller.signal.aborted) setContactError(true);
            });
        return () => controller.abort();
    }, []);
    useEffect(() => {
        if (!copyNotice) return undefined;
        const timer = window.setTimeout(() => setCopyNotice(''), 4000);
        return () => window.clearTimeout(timer);
    }, [copyNotice]);
    const submit = async event => {
        event.preventDefault();
        if (busy) return;
        setBusy(true);
        setError('');
        try {
            const { data } = await api.post('/reports', {
                category,
                title,
                description,
                emailExpected: Boolean(contact && emailExpected),
            });
            setCreated(data);
            setTitle('');
            setDescription('');
            setEmailExpected(false);
            list.reload();
        } catch (failure) {
            setError(errorMessage(failure));
        } finally {
            setBusy(false);
        }
    };
    const copy = async (value, label) => {
        try {
            await navigator.clipboard.writeText(value);
            setCopyNotice(`${label} vágólapra másolva.`);
        } catch {
            setError('A másolás nem sikerült. Jelöld ki és másold ki a szöveget.');
        }
    };
    return (
        <div className="container py-4 text-light" style={{ maxWidth: 900 }}>
            <h1 className="h2 mb-3">Visszajelzés küldése</h1>
            <p>Hibát, tananyaggal kapcsolatos észrevételt vagy javaslatot itt küldhetsz az adminisztrátoroknak.</p>
            <p className="small text-secondary">Jelszót és belépési kódot ne írj a bejelentésbe.</p>
            {error && (
                <Alert variant="danger" role="alert">
                    {error}
                </Alert>
            )}
            {copyNotice && (
                <Alert variant="success" role="status" dismissible onClose={() => setCopyNotice('')}>
                    {copyNotice}
                </Alert>
            )}
            {created && (
                <Alert variant="success" role="status">
                    <strong>Bejelentés rögzítve.</strong> Azonosító: <code>{created.reference}</code>{' '}
                    <Button
                        size="sm"
                        variant="outline-success"
                        onClick={() => void copy(created.reference, 'Azonosító')}
                    >
                        Azonosító másolása
                    </Button>
                    <div className="mt-2 text-break">
                        {'Ha e-mailben hivatkozol erre az ügyre, pontosan ez legyen a tárgy: '}
                        <code>{created.emailSubject}</code>{' '}
                        <Button
                            size="sm"
                            variant="outline-success"
                            onClick={() => void copy(created.emailSubject, 'E-mail tárgya')}
                        >
                            Tárgy másolása
                        </Button>
                    </div>
                    {created.emailExpected && contact && (
                        <div className="mt-2">
                            <a href={`mailto:${contact}?subject=${encodeURIComponent(created.emailSubject)}`}>
                                E-mail írása
                            </a>
                            <p className="mb-0 small">
                                A levélküldő alkalmazásban külön küldd el az e-mailt; innen nem látjuk, hogy
                                megérkezett-e.
                            </p>
                        </div>
                    )}
                </Alert>
            )}
            <Card bg="dark" text="light" className="border-secondary mb-4">
                <Card.Body>
                    <Form onSubmit={submit}>
                        <Form.Group className="mb-3" controlId="report-category">
                            <Form.Label>Kategória</Form.Label>
                            <Form.Select
                                value={category}
                                disabled={busy}
                                onChange={event => setCategory(event.target.value)}
                            >
                                {Object.entries(reportCategories).map(([value, label]) => (
                                    <option key={value} value={value}>
                                        {label}
                                    </option>
                                ))}
                            </Form.Select>
                        </Form.Group>
                        <Form.Group className="mb-3" controlId="report-title">
                            <Form.Label>Rövid cím</Form.Label>
                            <Form.Control
                                required
                                maxLength={120}
                                value={title}
                                disabled={busy}
                                onChange={event => setTitle(event.target.value)}
                            />
                        </Form.Group>
                        <Form.Group className="mb-3" controlId="report-description">
                            <Form.Label>Leírás</Form.Label>
                            <Form.Control
                                as="textarea"
                                rows={5}
                                required
                                maxLength={4000}
                                value={description}
                                disabled={busy}
                                onChange={event => setDescription(event.target.value)}
                            />
                        </Form.Group>
                        {contact && (
                            <div className="mb-3">
                                <p className="mb-1">
                                    Adminisztrátori kapcsolattartó: <a href={`mailto:${contact}`}>{contact}</a>
                                </p>
                                <Form.Check
                                    id="report-email"
                                    type="checkbox"
                                    label="További részleteket e-mailben is küldök"
                                    checked={emailExpected}
                                    disabled={busy}
                                    onChange={event => setEmailExpected(event.target.checked)}
                                />
                            </div>
                        )}
                        {contact === null && !contactError && (
                            <p className="small text-secondary">
                                E-mailes kiegészítés jelenleg nincs beállítva. A bejelentést itt továbbra is
                                elküldheted.
                            </p>
                        )}
                        {contactError && (
                            <p className="small text-warning">
                                A kapcsolattartó cím most nem tölthető be. A bejelentés e nélkül is elküldhető.
                            </p>
                        )}
                        <Button type="submit" variant="info" disabled={busy || !title.trim() || !description.trim()}>
                            {busy && <Spinner size="sm" className="me-2" />}Bejelentés küldése
                        </Button>
                    </Form>
                </Card.Body>
            </Card>
            <h2 className="h4">Korábbi bejelentéseim</h2>
            {list.error && (
                <Alert variant="danger">
                    A lista nem tölthető be. <Button onClick={list.reload}>Újrapróbálás</Button>
                </Alert>
            )}
            <ListNavigation list={list} label="Saját bejelentések" position="top" />
            <Table responsive variant="dark" aria-busy={list.pending}>
                <thead>
                    <tr>
                        <th scope="col">Azonosító</th>
                        <th scope="col">Cím és kategória</th>
                        <th scope="col">Beküldve</th>
                        <th scope="col">Állapot</th>
                    </tr>
                </thead>
                <tbody>
                    {list.visibleItems.map(report => (
                        <tr key={report.reportId}>
                            <th scope="row">
                                <code className="text-break" style={{ overflowWrap: 'anywhere' }}>
                                    {report.reference}
                                </code>
                                <div className="small fw-normal mt-1 text-break" style={{ overflowWrap: 'anywhere' }}>
                                    E-mail tárgya: <code>{report.emailSubject}</code>
                                </div>
                                <Button
                                    size="sm"
                                    variant="outline-info"
                                    className="mt-1"
                                    onClick={() => void copy(report.emailSubject, 'E-mail tárgya')}
                                    aria-label={`${report.reference} e-mail-tárgyának másolása`}
                                >
                                    Tárgy másolása
                                </Button>
                            </th>
                            <td>
                                {report.title}
                                <div className="small text-secondary">{reportCategories[report.category]}</div>
                            </td>
                            <td>{formatToLocalTimestamp(report.createdAt)}</td>
                            <td>
                                <Badge
                                    bg={reportStatusColors[report.status]}
                                    text={['DUE', 'IN_PROGRESS'].includes(report.status) ? 'dark' : undefined}
                                >
                                    {reportStatuses[report.status]}
                                </Badge>
                            </td>
                        </tr>
                    ))}
                </tbody>
            </Table>
            {!list.pending && !list.error && list.items.length === 0 && <p>Még nincs bejelentésed.</p>}
            <ListNavigation list={list} label="Saját bejelentések" />
        </div>
    );
}
