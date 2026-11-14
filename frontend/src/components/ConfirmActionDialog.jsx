import { useId, useRef, useState } from 'react';
import { Button, Modal } from 'react-bootstrap';
import LearningFeedback from './LearningFeedback';

export default function ConfirmActionDialog({ title, children, confirmLabel, onConfirm, onClose, errorMessage }) {
    const id = useId();
    const [busy, setBusy] = useState(false);
    const [error, setError] = useState('');
    const inFlight = useRef(false);

    async function confirm() {
        if (inFlight.current) return;
        inFlight.current = true;
        setBusy(true);
        setError('');
        try {
            await onConfirm();
            onClose();
        } catch {
            setError(errorMessage);
            setBusy(false);
            inFlight.current = false;
        }
    }

    return <Modal show centered contentClassName="bg-body" onHide={busy ? undefined : onClose}
        aria-labelledby={id + '-title'} aria-describedby={id + '-description'}>
        <Modal.Header closeButton={!busy} closeLabel="Bezárás">
            <Modal.Title id={id + '-title'}>{title}</Modal.Title>
        </Modal.Header>
        <Modal.Body>
            <div id={id + '-description'}>{children}</div>
            <LearningFeedback error={error} />
        </Modal.Body>
        <Modal.Footer>
            <Button autoFocus variant="secondary" disabled={busy} onClick={onClose}>Mégse</Button>
            <Button variant="danger" disabled={busy} aria-busy={busy} onClick={confirm}>{busy ? 'Folyamatban…' : confirmLabel}</Button>
        </Modal.Footer>
    </Modal>;
}
