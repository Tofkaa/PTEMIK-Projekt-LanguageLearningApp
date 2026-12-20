import { useEffect, useId, useState } from 'react';
import { Button, Modal } from 'react-bootstrap';
import api from '../services/api';

function useCourseOverview(courseId) {
    const [result, setResult] = useState(null);

    useEffect(() => {
        const controller = new AbortController();
        async function loadOverview() {
            try {
                const { data } = await api.get(`/courses/${encodeURIComponent(courseId)}/overview`, {
                    signal: controller.signal,
                    skipGlobalError: true,
                });
                if (!controller.signal.aborted) setResult({ courseId, overview: data });
            } catch {
                if (!controller.signal.aborted) setResult({ courseId, failed: true });
            }
        }
        void loadOverview();
        return () => controller.abort();
    }, [courseId]);

    return result?.courseId === courseId ? result : null;
}

function OverviewContent({ result, showTitle }) {
    if (!result) return <p role="status" className="mb-0">Kurzusbemutató betöltése…</p>;
    if (result.failed) return <p role="alert" className="mb-0">A kurzusbemutatót nem sikerült betölteni.</p>;

    const { title, description, topics } = result.overview;
    return (
        <>
            {showTitle && <h2 className="h6">{title}</h2>}
            {description && <p style={{ whiteSpace: 'pre-wrap', overflowWrap: 'anywhere' }}>{description}</p>}
            <p className="fw-semibold mb-1">Témakörök</p>
            {topics.length ? (
                <ul className="mb-0">
                    {topics.map((name, index) => <li key={index}>{name}</li>)}
                </ul>
            ) : (
                <p className="mb-0">A kurzushoz jelenleg nincs aktív témakör.</p>
            )}
        </>
    );
}

function InlineOverview({ courseId }) {
    const result = useCourseOverview(courseId);
    return <div className="pt-2"><OverviewContent result={result} showTitle /></div>;
}

export function CourseIntroPreview({ courseId }) {
    const [expanded, setExpanded] = useState(false);
    return (
        <details className="mt-3" onToggle={event => setExpanded(event.currentTarget.open)}>
            <summary>Kurzusbemutató</summary>
            {expanded && <InlineOverview key={courseId} courseId={courseId} />}
        </details>
    );
}

export function CourseIntroDialog({ courseId, title, joining, onJoin, onClose }) {
    const result = useCourseOverview(courseId);
    const titleId = useId();
    const [busy, setBusy] = useState(false);
    const [joinFailed, setJoinFailed] = useState(false);

    async function join() {
        setBusy(true);
        setJoinFailed(false);
        try {
            if (!(await onJoin(courseId))) setJoinFailed(true);
        } finally {
            setBusy(false);
        }
    }

    return (
        <Modal
            show
            onHide={busy ? undefined : onClose}
            keyboard={!busy}
            backdrop={busy ? 'static' : true}
            aria-labelledby={titleId}
            scrollable
        >
            <Modal.Header closeButton={!busy} closeLabel="Bezárás">
                <Modal.Title id={titleId}>{result?.overview?.title || title}</Modal.Title>
            </Modal.Header>
            <Modal.Body>
                <OverviewContent result={result} />
                {joinFailed && <p role="alert" className="text-danger mt-3 mb-0">A beiratkozás nem sikerült. Próbáld újra.</p>}
            </Modal.Body>
            <Modal.Footer>
                <Button variant="secondary" onClick={onClose} disabled={busy} autoFocus>
                    {joining ? 'Mégse' : 'Bezárás'}
                </Button>
                {joining && (
                    <Button variant="primary" onClick={() => void join()} disabled={busy || !result?.overview}>
                        {busy ? 'Beiratkozás…' : 'Beiratkozom'}
                    </Button>
                )}
            </Modal.Footer>
        </Modal>
    );
}
