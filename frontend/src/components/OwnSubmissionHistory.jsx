import { useEffect, useState } from 'react';
import { Button, Modal } from 'react-bootstrap';
import { assignmentApi } from '../services/assignmentApi';
import useCursorList from '../hooks/useCursorList';
import { formatToLocalTimestamp } from '../utils/dateUtils';
import ListNavigation from './ListNavigation';

function OwnSubmission({ submission, close }) {
    const [result, setResult] = useState(null);
    useEffect(() => {
        const controller = new AbortController();
        assignmentApi.getPublishedSession(submission.sessionId, controller.signal)
            .then(({ data }) => {
                if (!controller.signal.aborted) setResult({ data });
            })
            .catch(() => {
                if (!controller.signal.aborted) setResult({ error: true });
            });
        return () => controller.abort();
    }, [submission.sessionId]);

    const data = result?.data;
    return (
        <Modal show onHide={close} aria-labelledby="own-submission-title" contentClassName="bg-dark text-light">
            <Modal.Header closeButton closeVariant="white" closeLabel="Bezárás">
                <Modal.Title id="own-submission-title">{submission.assignmentTitle}</Modal.Title>
            </Modal.Header>
            <Modal.Body>
                {!result && <p role="status">Beadás betöltése…</p>}
                {result?.error && <p role="alert">A beadás nem tölthető be.</p>}
                {data && (data.resultsAvailable ? (
                    <>
                        <p>Eredmény {(data.teacherScore ?? data.finalScore) ?? '—'}%</p>
                        {data.teacherComment && <p>{data.teacherComment}</p>}
                        {data.answers?.length > 0 && (
                            <ol>
                                {data.answers.map((answer, index) => (
                                    <li key={index}>
                                        <div>{answer.question}</div>
                                        <div>Saját válasz: {answer.studentAnswer || '—'}</div>
                                    </li>
                                ))}
                            </ol>
                        )}
                    </>
                ) : <p>Az eredmény közzétételre vár.</p>)}
            </Modal.Body>
        </Modal>
    );
}

export default function OwnSubmissionHistory({ userId }) {
    const list = useCursorList(assignmentApi.getOwnSubmissionHistory, {}, userId);
    const [selected, setSelected] = useState(null);
    return (
        <section className="mb-4" aria-label="Korábbi saját beadások">
            {list.pending && <p role="status">Beadások betöltése…</p>}
            {list.error && (
                <p role="alert">{list.error} <Button size="sm" onClick={list.reload}>Újrapróbálás</Button></p>
            )}
            {!list.pending && !list.error && list.items.length === 0 && <p>Nincs lezárt saját beadásod.</p>}
            {list.items.length > 0 && (
                <ul className="list-unstyled">
                    {list.items.map(submission => (
                        <li key={submission.sessionId} className="mb-2">
                            <Button variant="link" className="p-0" onClick={() => setSelected(submission)}>
                                {submission.assignmentTitle}
                            </Button>
                            <span> · {submission.classroomName} · {formatToLocalTimestamp(submission.finishedAt)}</span>
                        </li>
                    ))}
                </ul>
            )}
            <ListNavigation list={list} label="Korábbi beadások" />
            {selected && <OwnSubmission submission={selected} close={() => setSelected(null)} />}
        </section>
    );
}
