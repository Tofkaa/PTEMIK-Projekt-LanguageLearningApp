import { useEffect, useState } from 'react';
import { Button, Form, Modal } from 'react-bootstrap';
import api from '../../services/api.jsx';
import { rateLimitMessage } from '../../utils/rateLimitMessage';
import LearningFeedback from '../LearningFeedback';

export default function TotpRecoveryDialog({ target, onCancel, onSuccess }) {
    const [status, setStatus] = useState(null);
    const [password, setPassword] = useState('');
    const [code, setCode] = useState('');
    const [reason, setReason] = useState('');
    const [identityVerified, setIdentityVerified] = useState(false);
    const [error, setError] = useState('');
    const [busy, setBusy] = useState(false);

    useEffect(() => {
        const controller = new AbortController();
        api.get('/users/me/totp', { skipGlobalError: true, signal: controller.signal })
            .then(({ data }) => setStatus(data))
            .catch(() => { if (!controller.signal.aborted) setError('A saját hitelesítési állapot nem tölthető be.'); });
        return () => controller.abort();
    }, []);

    const submit = async event => {
        event.preventDefault();
        if (busy || !status || !identityVerified || !reason.trim()) return;
        setBusy(true);
        setError('');
        try {
            await api.post(`/admin/users/${target.userId}/totp-recovery`,
                { password, code: code.trim(), identityVerified, reason: reason.trim() }, { skipGlobalError: true });
            onSuccess();
        } catch (failure) {
            setError(failure.response?.status === 429 ? rateLimitMessage(failure)
                : failure.response?.data?.message || 'A helyreállítás most nem sikerült.');
        } finally {
            setPassword('');
            setCode('');
            setBusy(false);
        }
    };

    return <Modal show onHide={() => { if (!busy) onCancel(); }} aria-labelledby="totp-recovery-title">
        <Form onSubmit={submit}>
            <Modal.Header closeButton={!busy}>
                <Modal.Title id="totp-recovery-title" as="h2" className="h5">Kétfaktoros hozzáférés helyreállítása</Modal.Title>
            </Modal.Header>
            <Modal.Body>
                <p>{target.name} ({target.email})</p>
                <p>A művelet kikapcsolja a kétfaktoros hitelesítést, visszavonja a fiók munkameneteit és értesíti a felhasználót.</p>
                <LearningFeedback error={error} />
                <Form.Check id="totp-recovery-identity" className="mb-3" required disabled={busy}
                    checked={identityVerified} onChange={event => setIdentityVerified(event.target.checked)}
                    label="Előre ismert kapcsolattartási csatornán ellenőriztem a személyazonosságot." />
                <Form.Group controlId="totp-recovery-reason" className="mb-3">
                    <Form.Label>Indoklás a rendszernaplóhoz</Form.Label>
                    <Form.Control as="textarea" rows={2} value={reason} onChange={event => setReason(event.target.value)}
                        required maxLength={500} disabled={busy} />
                    <Form.Text>Röviden rögzítsd az ellenőrzés módját. Okmányszám és biztonsági kód ide ne kerüljön.</Form.Text>
                </Form.Group>
                {status && (status.passwordRequired
                    ? <Form.Group controlId="totp-recovery-password" className="mb-3">
                        <Form.Label>Saját jelenlegi jelszavad</Form.Label>
                        <Form.Control type="password" autoComplete="current-password" required maxLength={200}
                            value={password} onChange={event => setPassword(event.target.value)} disabled={busy} />
                    </Form.Group>
                    : <p>Közösségi adminfióknál az elmúlt 5 percben végzett belépés szükséges.</p>)}
                {status?.enabled && <Form.Group controlId="totp-recovery-code">
                    <Form.Label>Saját authenticator kódod</Form.Label>
                    <Form.Control inputMode="numeric" autoComplete="one-time-code" required maxLength={6}
                        value={code} onChange={event => setCode(event.target.value)} disabled={busy} />
                </Form.Group>}
            </Modal.Body>
            <Modal.Footer>
                <Button type="button" variant="secondary" onClick={onCancel} disabled={busy}>Mégse</Button>
                <Button type="submit" variant="danger" disabled={busy || !status || !identityVerified || !reason.trim()}>
                    Helyreállítás megerősítése
                </Button>
            </Modal.Footer>
        </Form>
    </Modal>;
}
