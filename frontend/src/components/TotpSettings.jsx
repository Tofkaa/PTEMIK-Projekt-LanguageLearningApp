import { useEffect, useState } from 'react';
import { Button, Form } from 'react-bootstrap';
import { QRCodeSVG } from 'qrcode.react';
import api from '../services/api.jsx';
import { authSnapshot, queueAuthCookieOperation, storeRotatedAccessToken } from '../services/authSession';
import { rateLimitMessage } from '../utils/rateLimitMessage';
import LearningFeedback from './LearningFeedback';

const endpoint = '/users/me/totp';
const requestOptions = { skipGlobalError: true };
const dateLabel = value => new Date(value).toLocaleString('hu-HU');

export default function TotpSettings({ onEnabledChange }) {
    const [status, setStatus] = useState(null);
    const [enrollment, setEnrollment] = useState(null);
    const [action, setAction] = useState('');
    const [password, setPassword] = useState('');
    const [code, setCode] = useState('');
    const [recoveryCodes, setRecoveryCodes] = useState([]);
    const [error, setError] = useState('');
    const [notice, setNotice] = useState('');
    const [busy, setBusy] = useState(false);

    const showError = failure => setError(failure.response?.status === 429 ? rateLimitMessage(failure)
        : failure.response?.data?.message || 'A kétfaktoros beállítás most nem érhető el.');

    useEffect(() => {
        const controller = new AbortController();
        api.get(endpoint, { ...requestOptions, signal: controller.signal })
            .then(({ data }) => {
                if (controller.signal.aborted) return;
                setStatus(data);
                onEnabledChange?.(data.enabled);
            })
            .catch(failure => { if (!controller.signal.aborted) showError(failure); });
        return () => controller.abort();
    }, [onEnabledChange]);

    const select = next => {
        setAction(next);
        setPassword('');
        setCode('');
        setError('');
        setNotice('');
        setEnrollment(null);
    };

    const submit = async event => {
        event.preventDefault();
        if (busy) return;
        setBusy(true);
        setError('');
        try {
            if (action === 'enrollment' || action === 'replace') {
                const { data } = await api.post(endpoint + '/enrollment', { password, code: code.trim() }, requestOptions);
                select('enable');
                setEnrollment(data);
                return;
            }
            const { epoch } = authSnapshot();
            const data = await queueAuthCookieOperation(epoch, async () => {
                const response = await api.post(endpoint + '/' + action, {
                    password, code: code.trim(), rememberSession: Boolean(localStorage.getItem('token')),
                }, { ...requestOptions, _authEpoch: epoch, _skipAuthReplay: true, timeout: 15000 });
                storeRotatedAccessToken(response.data.accessToken, epoch);
                return response.data;
            });
            select('');
            if (data.codes.length) setRecoveryCodes(data.codes);
            onEnabledChange?.(action !== 'disable');
            setNotice(action === 'disable' ? 'A kétfaktoros hitelesítés kikapcsolva.'
                : action === 'enable' ? 'A kétfaktoros hitelesítés bekapcsolva.' : 'Az új mentőkódok elkészültek.');
            setStatus((await api.get(endpoint, requestOptions)).data);
        } catch (failure) {
            showError(failure);
        } finally {
            setBusy(false);
        }
    };

    const cancel = async () => {
        if (!enrollment) {
            select('');
            return;
        }
        setBusy(true);
        setError('');
        try {
            await api.delete(endpoint + '/enrollment', requestOptions);
            select('');
        } catch (failure) {
            showError(failure);
        } finally {
            setBusy(false);
        }
    };

    const revoke = async id => {
        if (busy) return;
        setBusy(true);
        setError('');
        try {
            await api.delete(endpoint + '/devices/' + id, requestOptions);
            setStatus(current => ({ ...current, devices: current.devices.filter(device => device.id !== id) }));
            setNotice('Az eszköz bizalma visszavonva.');
        } catch (failure) {
            showError(failure);
        } finally {
            setBusy(false);
        }
    };

    const downloadRecoveryCodes = () => {
        const text = ['LanguageApp – egyszer használható mentőkódok', '', ...recoveryCodes, ''].join('\n');
        const url = URL.createObjectURL(new Blob([text], { type: 'text/plain;charset=utf-8' }));
        const link = document.createElement('a');
        link.href = url;
        link.download = 'languageapp-mentokodok.txt';
        document.body.appendChild(link);
        link.click();
        link.remove();
        setTimeout(() => URL.revokeObjectURL(url), 1000);
    };

    return <section aria-labelledby="totp-settings-heading" className="mb-4">
        <h2 id="totp-settings-heading" className="h5">Kétfaktoros hitelesítés</h2>
        <LearningFeedback error={error} feedback={notice ? { type: 'success', msg: notice } : null} />
        {!status && !error && <p role="status">Betöltés…</p>}
        {status && !status.available && <p>A kétfaktoros beállítás jelenleg nem érhető el.</p>}
        {status && <p>Állapot: {status.enabled ? 'Bekapcsolva' : 'Kikapcsolva'}</p>}
        {recoveryCodes.length > 0 && <div className="border rounded p-3 mb-3">
            <h3 className="h6">Egyszer használható mentőkódok</h3>
            <p>Mentsd el őket biztonságos helyre. Ezek a kódok most láthatók.</p>
            <ul>{recoveryCodes.map(value => <li key={value}><code>{value}</code></li>)}</ul>
            <div className="d-flex flex-wrap gap-2">
                <Button type="button" onClick={downloadRecoveryCodes}>Mentőkódok letöltése</Button>
                <Button type="button" variant="outline-secondary" onClick={() => setRecoveryCodes([])}>Lista bezárása</Button>
            </div>
        </div>}
        {status?.available && !action && recoveryCodes.length === 0 && <div className="d-flex flex-wrap gap-2 mb-3">
            {status.enabled ? <>
                <Button type="button" variant="outline-info" onClick={() => select('recovery-codes')}>Új mentőkódok</Button>
                <Button type="button" variant="outline-info" onClick={() => select('replace')}>Hitelesítő alkalmazás cseréje</Button>
                <Button type="button" variant="outline-danger" onClick={() => select('disable')}>Kikapcsolás</Button>
            </> : <Button type="button" onClick={() => select('enrollment')}>Beállítás indítása</Button>}
        </div>}
        {action && <Form onSubmit={submit} className="mb-3">
            {enrollment && <div className="mb-3">
                <p>Olvasd be a QR-kódot a hitelesítő alkalmazásban, vagy add meg kézzel a kulcsot.</p>
                <QRCodeSVG value={enrollment.uri} title="A hitelesítő alkalmazás beállításához szükséges QR-kód"
                    size={180} marginSize={4} className="mb-2" />
                <p className="mb-2">Beállítási kulcs <code className="text-break">{enrollment.secret}</code></p>
                <p className="small mb-2">Időalapú kód, 6 számjegy, 30 másodperces időköz.</p>
            </div>}
            {action === 'recovery-codes' && <p>Az új kódok érvénytelenítik a korábbi mentőkódokat és a megjegyzett eszközöket.</p>}
            {action === 'replace' && <p>A régi hitelesítő az új beállítás megerősítéséig működik.</p>}
            {action === 'disable' && <p>A kikapcsolás után a belépéshez elég lesz az első hitelesítési lépés.</p>}
            {action !== 'enable' && (status?.passwordRequired
                ? <Form.Group controlId="totp-settings-password" className="mb-3">
                    <Form.Label>Jelenlegi jelszó</Form.Label>
                    <Form.Control type="password" autoComplete="current-password" maxLength={200} required
                        value={password} onChange={event => setPassword(event.target.value)} disabled={busy} />
                </Form.Group>
                : <p>Közösségi fióknál az elmúlt 5 percben végzett belépés szükséges.</p>)}
            {action !== 'enrollment' && <Form.Group controlId="totp-settings-code" className="mb-3">
                <Form.Label>{action === 'enable' ? 'Az új authenticator alkalmazás 6 jegyű kódja'
                    : 'Az authenticator 6 jegyű kódja vagy egy mentőkód'}</Form.Label>
                <Form.Control inputMode={action === 'enable' ? 'numeric' : 'text'} autoComplete="one-time-code"
                    maxLength={action === 'enable' ? 6 : 20} required
                    value={code} onChange={event => setCode(event.target.value)} disabled={busy} />
            </Form.Group>}
            <div className="d-flex flex-wrap gap-2">
                <Button type="submit" disabled={busy}>{{
                    enrollment: 'Beállítási kulcs megjelenítése',
                    replace: 'Új beállítási kulcs megjelenítése',
                    enable: 'Bekapcsolás',
                    'recovery-codes': 'Új mentőkódok létrehozása',
                    disable: 'Kétfaktoros hitelesítés kikapcsolása',
                }[action]}</Button>
                <Button type="button" variant="outline-secondary" onClick={cancel} disabled={busy}>Mégse</Button>
            </div>
        </Form>}
        {status?.enabled && <>
            <p>Felhasználható mentőkódok száma: {status.remainingRecoveryCodes}</p>
            <h3 className="h6">Megjegyzett eszközök</h3>
            {status.devices.length === 0 ? <p>Nincs megjegyzett eszköz.</p> : <ul className="ps-3">
                {status.devices.map(device => {
                    const label = device.label || 'Ismeretlen eszköz';
                    return <li key={device.id} className="mb-2">
                        <strong>{label}</strong>
                        <div>
                            Megjegyezve: {dateLabel(device.createdAt)} · Lejárat: {dateLabel(device.expiresAt)}{' '}
                            <Button type="button" size="sm" variant="outline-danger" disabled={busy}
                                aria-label={`Visszavonás: ${label}, megjegyezve: ${dateLabel(device.createdAt)}`}
                                onClick={() => revoke(device.id)}>Visszavonás</Button>
                        </div>
                    </li>;
                })}
            </ul>}
        </>}
    </section>;
}
