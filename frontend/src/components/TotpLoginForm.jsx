import { useState } from 'react';
import { Button, Form } from 'react-bootstrap';
import axios from 'axios';
import { useAuth } from '../context/AuthContext';
import { rateLimitMessage } from '../utils/rateLimitMessage';
import LearningFeedback from './LearningFeedback';

export default function TotpLoginForm({ pending, onComplete, onCancel }) {
    const { completeTotp } = useAuth();
    const [code, setCode] = useState('');
    const [useRecovery, setUseRecovery] = useState(false);
    const [rememberDevice, setRememberDevice] = useState(false);
    const [busy, setBusy] = useState(false);
    const [error, setError] = useState('');

    const submit = async (event) => {
        event.preventDefault();
        if (busy) return;
        setBusy(true);
        setError('');
        try {
            await completeTotp(pending, code.trim(), !useRecovery && rememberDevice);
            onComplete();
        } catch (failure) {
            if (!axios.isCancel(failure)) {
                setError(failure.response?.status === 429 ? rateLimitMessage(failure)
                    : failure.response?.data?.message || 'A belépés most nem sikerült. Próbáld újra.');
                setCode('');
            }
        } finally {
            setBusy(false);
        }
    };

    return <Form onSubmit={submit} className="text-start">
        <h2 className="h4">Kétfaktoros hitelesítés</h2>
        <LearningFeedback error={error} />
        <Form.Group controlId="totp-login-code" className="mb-3">
            <Form.Label>{useRecovery ? 'Egyszer használható mentőkód' : 'Az authenticator alkalmazás 6 jegyű kódja'}</Form.Label>
            <Form.Control value={code} onChange={event => setCode(event.target.value)}
                inputMode={useRecovery ? 'text' : 'numeric'} autoComplete="one-time-code"
                maxLength={useRecovery ? 20 : 6} required disabled={busy} autoFocus />
        </Form.Group>
        {!useRecovery && <Form.Check id="totp-remember-device" className="mb-2"
            label="Megjegyzem ezt az eszközt legfeljebb 30 napra"
            checked={rememberDevice} disabled={busy}
            onChange={event => setRememberDevice(event.target.checked)} />}
        {!useRecovery && <p className="small">A kijelentkezés törli az eszköz bizalmát.</p>}
        <div className="d-flex flex-wrap gap-2">
            <Button type="submit" disabled={busy}>Belépés megerősítése</Button>
            <Button type="button" variant="outline-secondary" disabled={busy} onClick={() => {
                setUseRecovery(!useRecovery);
                setCode('');
                setError('');
            }}>{useRecovery ? 'Authenticator kód megadása' : 'Mentőkód használata'}</Button>
            <Button type="button" variant="outline-secondary" disabled={busy} onClick={onCancel}>Vissza a belépéshez</Button>
        </div>
    </Form>;
}
