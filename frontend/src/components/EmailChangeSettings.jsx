import UiIcon from './UiIcon';
import { useState, useRef, useEffect } from 'react';
import { Form, Button, Spinner } from 'react-bootstrap';
import { useAuth } from '../context/AuthContext.jsx';
import { useNavigate } from 'react-router-dom';
import api from '../services/api.jsx';
import LearningFeedback from './LearningFeedback';
import AccountChangeFactorField from './AccountChangeFactorField';

export default function EmailChangeSettings({ secondFactorRequired }) {
    const { user, logout } = useAuth();
    const navigate = useNavigate();
    const [emailStep, setEmailStep] = useState('REQUEST'); // 'REQUEST' vagy 'VERIFY'
    const [emailForm, setEmailForm] = useState({ newEmail: '', currentPassword: '', otpCode: '' });
    const [secondFactorCode, setSecondFactorCode] = useState('');
    const [isProcessingEmail, setIsProcessingEmail] = useState(false);
    const [emailMessage, setEmailMessage] = useState({ type: '', text: '' });
    const emailCodeRef = useRef(null);
    const emailRequestRef = useRef(null);
    const previousEmailStep = useRef(emailStep);
    useEffect(() => {
        if (emailStep === 'VERIFY') emailCodeRef.current?.focus();
        else if (previousEmailStep.current === 'VERIFY') emailRequestRef.current?.focus();
        previousEmailStep.current = emailStep;
    }, [emailStep]);

    const handleRequestEmailChange = async (e) => {
        e.preventDefault();
        if (isProcessingEmail || (secondFactorRequired && !secondFactorCode.trim())) return;
        setEmailMessage({ type: '', text: '' });
        setIsProcessingEmail(true);

        try {
            await api.post('/users/me/email-change/request', {
                newEmail: emailForm.newEmail.trim(),
                currentPassword: emailForm.currentPassword,
                ...(secondFactorRequired && { secondFactorCode: secondFactorCode.trim() }),
            });
            setSecondFactorCode('');
            setEmailStep('VERIFY');
            setEmailMessage({
                type: 'info',
                text: `Küldtünk egy 6-jegyű ellenőrző kódot a(z) ${emailForm.newEmail} címre! (15 percig érvényes)`
            });
        } catch (err) {
            const errorMsg = err.response?.data?.message || err.response?.data || 'Hiba történt a kérés indításakor.';
            setEmailMessage({ type: 'danger', text: typeof errorMsg === 'string' ? errorMsg : 'Hiba történt!' });
        } finally {
            setIsProcessingEmail(false);
        }
    };

    const handleVerifyEmailChange = async (e) => {
        e.preventDefault();
        if (isProcessingEmail || emailForm.otpCode.length !== 6) return;
        setEmailMessage({ type: '', text: '' });
        setIsProcessingEmail(true);

        try {
            await api.post('/users/me/email-change/verify', {
                otpCode: emailForm.otpCode.trim()
            });
            await logout();
            navigate('/login', { replace: true, state: { successMessage: 'E-mail cím sikeresen frissítve! Jelentkezz be az új e-mail címeddel.' } });
        } catch (err) {
            const errorMsg = err.response?.data?.message || err.response?.data || 'Hibás vagy lejárt ellenőrző kód.';
            setEmailMessage({ type: 'danger', text: typeof errorMsg === 'string' ? errorMsg : 'Hiba történt!' });
            setIsProcessingEmail(false);
        }
    };


    return (<>
        {/* --- E-MAIL ADDRESS CHANGE (OTP FLOW) --- */}
        <h2 className="h5 fw-bold text-info mb-3"><UiIcon name="mail" className="me-1" />E-mail cím módosítása</h2>
        <p className="text-secondary small mb-3">
            Jelenlegi e-mail címed: <strong className="text-light">{user.email}</strong>
        </p>

        <LearningFeedback label="E-mail cím" error={emailMessage.type === 'danger' ? emailMessage.text : ''}
            feedback={emailMessage.type !== 'danger' && emailMessage.text ? { type: emailMessage.type, msg: emailMessage.text } : null} />

        {emailStep === 'REQUEST' ? (
            <Form onSubmit={handleRequestEmailChange} className="mb-5 pb-4 border-bottom border-secondary" style={{ maxWidth: '500px' }}>
                <Form.Group className="mb-3" controlId="settings-new-email">
                    <Form.Label className="text-light opacity-75">Új e-mail cím</Form.Label>
                    <Form.Control
                        type="email"
                        autoComplete="email"
                        className="bg-secondary bg-opacity-25 text-light border-secondary"
                        placeholder="uj.cim@pelda.hu"
                        aria-describedby="settings-email-request-help"
                        value={emailForm.newEmail}
                        onChange={(e) => setEmailForm({ ...emailForm, newEmail: e.target.value })}
                        required
                        readOnly={isProcessingEmail}
                    />
                </Form.Group>

                <Form.Group className="mb-4" controlId="settings-email-password">
                    <Form.Label className="text-light opacity-75">Jelenlegi jelszó (megerősítéshez)</Form.Label>
                    <Form.Control
                        type="password"
                        autoComplete="current-password"
                        className="bg-secondary bg-opacity-25 text-light border-secondary"
                        value={emailForm.currentPassword}
                        onChange={(e) => setEmailForm({ ...emailForm, currentPassword: e.target.value })}
                        required
                        readOnly={isProcessingEmail}
                    />
                </Form.Group>

                {secondFactorRequired && <AccountChangeFactorField id="settings-email-factor" value={secondFactorCode}
                    onChange={setSecondFactorCode} busy={isProcessingEmail} />}
                <p id="settings-email-request-help" className="small text-secondary">
                    Az ellenőrző kód a kérés indításától számított 15 percig érvényes. Lejárat után új kódot kérhetsz.
                </p>
                <Button
                    ref={emailRequestRef}
                    variant="info"
                    type="submit"
                    className="fw-bold text-dark px-4"
                    aria-disabled={isProcessingEmail || !emailForm.newEmail || !emailForm.currentPassword ||
                        (secondFactorRequired && !secondFactorCode.trim())}
                    aria-busy={isProcessingEmail}
                >
                    {isProcessingEmail && <Spinner size="sm" aria-hidden="true" className="me-2" />}Ellenőrző kód küldése
                </Button>
            </Form>
        ) : (
            <Form onSubmit={handleVerifyEmailChange} className="mb-5 pb-4 border-bottom border-secondary" style={{ maxWidth: '500px' }}>
                <Form.Group className="mb-4" controlId="settings-email-code">
                    <Form.Label className="text-light opacity-75">6-jegyű ellenőrző kód (OTP)</Form.Label>
                    <Form.Control
                        ref={emailCodeRef}
                        type="text"
                        inputMode="numeric"
                        autoComplete="one-time-code"
                        aria-describedby="settings-code-help"
                        className="bg-secondary bg-opacity-25 text-light border-info fs-4 text-center font-monospace tracking-wide"
                        placeholder="123456"
                        maxLength={6}
                        value={emailForm.otpCode}
                        onChange={(e) => setEmailForm({ ...emailForm, otpCode: e.target.value.replace(/\D/g, '') })}
                        required
                        readOnly={isProcessingEmail}
                    />
                    <Form.Text id="settings-code-help" className="text-secondary">
                        Add meg az új e-mail címre küldött 6 számjegyű kódot. A kódot be is másolhatod.
                        {' '}Öt hibás próbálkozás után új kódot kell kérned. Ha lejárt vagy elfogytak a próbálkozások, a Mégse gombbal visszatérhetsz az új kód kéréséhez; a megadott adataid megmaradnak.
                    </Form.Text>
                </Form.Group>

                <div className="d-flex gap-2">
                    <Button
                        variant="success"
                        type="submit"
                        className="fw-bold px-4"
                        aria-disabled={isProcessingEmail || emailForm.otpCode.length !== 6}
                        aria-busy={isProcessingEmail}
                    >
                        {isProcessingEmail && <Spinner size="sm" aria-hidden="true" className="me-2" />}Kód megerősítése
                    </Button>
                    <Button
                        variant="outline-secondary"
                        type="button"
                        disabled={isProcessingEmail}
                        onClick={() => {
                            setEmailStep('REQUEST');
                            setEmailMessage({ type: '', text: '' });
                            setEmailForm({ ...emailForm, otpCode: '' });
                        }}
                    >
                        Mégse
                    </Button>
                </div>
            </Form>
        )}


    </>);
}
