import { useEffect, useState } from 'react';
import { Alert, Badge, Button, Form, Modal, Spinner, Table } from 'react-bootstrap';
import { Link } from 'react-router-dom';
import api from '../../services/api';
import useCursorList from '../../hooks/useCursorList';
import ListNavigation from '../ListNavigation';
import { formatToLocalTimestamp } from '../../utils/dateUtils';
import { reportCategories, reportStatuses, reportStatusColors } from '../../utils/reportLabels';

const failure = error => error.response?.data?.message || 'A művelet nem sikerült. Próbáld újra.';

function ReporterProfileLink({ report }) {
    const name = report.reporterTag ? `${report.reporterName}#${report.reporterTag}` : report.reporterName;
    if (!report.reporterId) return name;

    return (
        <Link className="link-info" to={`/profile/${report.reporterId}`} state={{ fromProfileLink: true }}>
            {name}
        </Link>
    );
}

export default function UserReportManager() {
    const [q, setQ] = useState(''),
        [state, setState] = useState('ALL'),
        [category, setCategory] = useState('ALL');
    const [selected, setSelected] = useState(null),
        [error, setError] = useState(''),
        [busy, setBusy] = useState(false);
    const [status, setStatus] = useState('DUE'),
        [emailReceived, setEmailReceived] = useState(false);
    const [openCount, setOpenCount] = useState(null);
    const list = useCursorList((params, signal) => api.get('/admin/reports', { params, signal }), {
        q,
        state,
        category,
    });
    const refreshCount = () =>
        api
            .get('/admin/reports/open-count')
            .then(({ data }) => setOpenCount(data.open))
            .catch(() => setOpenCount(null));
    useEffect(() => {
        void refreshCount();
    }, []);
    const refresh = () => {
        list.reload();
        void refreshCount();
    };
    const open = async id => {
        setError('');
        setBusy(true);
        try {
            const { data } = await api.get(`/admin/reports/${id}`);
            setSelected(data);
            setStatus(data.status);
            setEmailReceived(Boolean(data.emailReceivedAt));
        } catch (err) {
            setError(failure(err));
        } finally {
            setBusy(false);
        }
    };
    const save = async event => {
        event.preventDefault();
        if (busy || !selected) return;
        setBusy(true);
        setError('');
        try {
            const { data } = await api.put(`/admin/reports/${selected.reportId}`, {
                version: selected.version,
                status,
                emailReceived,
            });
            setSelected(data);
            refresh();
            window.dispatchEvent(new Event('adminActionOccurred'));
        } catch (err) {
            setError(failure(err));
        } finally {
            setBusy(false);
        }
    };
    const reloadDetail = () => {
        if (selected) void open(selected.reportId);
    };
    const copySubject = async () => {
        try {
            await navigator.clipboard.writeText(selected.emailSubject);
        } catch {
            setError('A másolás nem sikerült. Jelöld ki és másold ki a tárgyat.');
        }
    };
    return (
        <>
            <p>
                Nyitott ügyek: <strong>{openCount === null ? '–' : openCount}</strong>{' '}
                <Button size="sm" variant="outline-info" onClick={refresh}>
                    Frissítés
                </Button>
            </p>
            {error && !selected && (
                <Alert variant="danger" role="alert">
                    {error}
                </Alert>
            )}
            <div className="d-flex gap-3 flex-wrap mb-3">
                <Form.Group controlId="reports-search">
                    <Form.Label>Ügyazonosító, cím vagy beküldő</Form.Label>
                    <Form.Control maxLength={100} value={q} onChange={event => setQ(event.target.value)} />
                </Form.Group>
                <Form.Group controlId="reports-state">
                    <Form.Label>Állapot</Form.Label>
                    <Form.Select value={state} onChange={event => setState(event.target.value)}>
                        <option value="ALL">Összes</option>
                        {Object.entries(reportStatuses).map(([value, label]) => (
                            <option key={value} value={value}>
                                {label}
                            </option>
                        ))}
                    </Form.Select>
                </Form.Group>
                <Form.Group controlId="reports-category">
                    <Form.Label>Kategória</Form.Label>
                    <Form.Select value={category} onChange={event => setCategory(event.target.value)}>
                        <option value="ALL">Összes</option>
                        {Object.entries(reportCategories).map(([value, label]) => (
                            <option key={value} value={value}>
                                {label}
                            </option>
                        ))}
                    </Form.Select>
                </Form.Group>
            </div>
            {list.error && (
                <Alert variant="danger">
                    A lista nem tölthető be. <Button onClick={refresh}>Újrapróbálás</Button>
                </Alert>
            )}
            <ListNavigation list={list} label="Bejelentések" position="top" />
            <Table responsive variant="dark" className="admin-reports-table" aria-busy={list.pending}>
                <thead>
                    <tr>
                        <th scope="col">Azonosító</th>
                        <th scope="col" className="report-sender">
                            Beküldő
                        </th>
                        <th scope="col">Kategória és cím</th>
                        <th scope="col">Beküldve</th>
                        <th scope="col">E-mail</th>
                        <th scope="col" className="report-status">
                            Állapot
                        </th>
                        <th scope="col" className="report-action">
                            Művelet
                        </th>
                    </tr>
                </thead>
                <tbody>
                    {list.visibleItems.map(report => (
                        <tr key={report.reportId}>
                            <th scope="row">
                                <code className="text-break" style={{ overflowWrap: 'anywhere' }}>
                                    {report.reference}
                                </code>
                            </th>
                            <td className="report-sender text-break" style={{ overflowWrap: 'anywhere' }}>
                                <strong>
                                    <ReporterProfileLink report={report} />
                                </strong>
                                <div className="small">{report.reporterEmail}</div>
                            </td>
                            <td className="text-break" style={{ overflowWrap: 'anywhere' }}>
                                {reportCategories[report.category]}
                                <div>{report.title}</div>
                            </td>
                            <td>{formatToLocalTimestamp(report.createdAt)}</td>
                            <td>
                                {report.emailExpected
                                    ? report.emailReceivedAt
                                        ? 'E-mail beérkezett'
                                        : 'E-mailes kiegészítés várható'
                                    : 'Nem jelzett e-mailt'}
                            </td>
                            <td className="report-status">
                                <Badge
                                    bg={reportStatusColors[report.status]}
                                    text={['DUE', 'IN_PROGRESS'].includes(report.status) ? 'dark' : undefined}
                                >
                                    {reportStatuses[report.status]}
                                </Badge>
                            </td>
                            <td className="report-action">
                                <Button
                                    size="sm"
                                    variant="outline-info"
                                    disabled={busy || list.pending}
                                    onClick={() => void open(report.reportId)}
                                    aria-label={`${report.reference} megnyitása`}
                                >
                                    Megnyitás
                                </Button>
                            </td>
                        </tr>
                    ))}
                </tbody>
            </Table>
            {!list.pending && !list.error && list.items.length === 0 && <p>Nincs a szűrésnek megfelelő bejelentés.</p>}
            <ListNavigation list={list} label="Bejelentések" />
            <Modal
                show={Boolean(selected)}
                centered
                contentClassName="bg-dark text-light"
                onHide={
                    busy
                        ? undefined
                        : () => {
                              setSelected(null);
                              setError('');
                          }
                }
            >
                {selected && (
                    <Form onSubmit={save}>
                        <Modal.Header closeButton={!busy}>
                            <Modal.Title className="text-break" style={{ overflowWrap: 'anywhere', minWidth: 0 }}>
                                {selected.reference}
                            </Modal.Title>
                        </Modal.Header>
                        <Modal.Body>
                            {error && (
                                <Alert variant="danger" role="alert">
                                    {error}{' '}
                                    <Button size="sm" onClick={reloadDetail}>
                                        Újratöltés
                                    </Button>
                                </Alert>
                            )}
                            <p>
                                <strong>{selected.title}</strong> · {reportCategories[selected.category]}
                            </p>
                            <p className="text-break" style={{ overflowWrap: 'anywhere' }}>
                                Beküldő: <ReporterProfileLink report={selected} />
                                <br />
                                E-mail: {selected.reporterEmail}
                                <br />
                                Fiókazonosító: <code>{selected.reporterId}</code>
                                <br />
                                Beküldve: {formatToLocalTimestamp(selected.createdAt)}
                            </p>
                            <p className="text-break" style={{ whiteSpace: 'pre-wrap' }}>
                                {selected.description}
                            </p>
                            <p className="text-break" style={{ overflowWrap: 'anywhere' }}>
                                E-mail tárgya: <code>{selected.emailSubject}</code>{' '}
                                <Button
                                    type="button"
                                    size="sm"
                                    variant="outline-info"
                                    onClick={() => void copySubject()}
                                >
                                    Tárgy másolása
                                </Button>
                            </p>
                            <p>{selected.emailExpected ? 'E-mailes kiegészítés várható' : 'Nem jelzett e-mailt'}</p>
                            <Form.Group controlId="report-update-status" className="mb-3">
                                <Form.Label>
                                    {'Ügy állapota '}
                                    <Badge
                                        aria-hidden="true"
                                        bg={reportStatusColors[status]}
                                        text={['DUE', 'IN_PROGRESS'].includes(status) ? 'dark' : undefined}
                                    >
                                        {reportStatuses[status]}
                                    </Badge>
                                </Form.Label>
                                <Form.Select
                                    value={status}
                                    disabled={busy}
                                    onChange={event => setStatus(event.target.value)}
                                >
                                    {Object.entries(reportStatuses).map(([value, label]) => (
                                        <option key={value} value={value}>
                                            {label}
                                        </option>
                                    ))}
                                </Form.Select>
                            </Form.Group>
                            {selected.emailExpected && (
                                <Form.Check
                                    id="report-email-received"
                                    type="checkbox"
                                    label="E-mail beérkezett (postaládában ellenőrizve)"
                                    checked={emailReceived}
                                    disabled={busy}
                                    onChange={event => setEmailReceived(event.target.checked)}
                                />
                            )}
                        </Modal.Body>
                        <Modal.Footer>
                            <Button type="button" variant="secondary" disabled={busy} onClick={() => setSelected(null)}>
                                Bezárás
                            </Button>
                            <Button type="submit" variant="info" disabled={busy}>
                                {busy && <Spinner size="sm" className="me-2" />}Mentés
                            </Button>
                        </Modal.Footer>
                    </Form>
                )}
            </Modal>
        </>
    );
}
