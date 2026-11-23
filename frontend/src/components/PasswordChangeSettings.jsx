import UiIcon from './UiIcon';
import { useState } from 'react';
import { Form, Button, Spinner } from 'react-bootstrap';
import { useAuth } from '../context/AuthContext.jsx';
import { useNavigate } from 'react-router-dom';
import api from '../services/api.jsx';
import LearningFeedback from './LearningFeedback';
import AccountChangeFactorField from './AccountChangeFactorField';
import { passwordError, PASSWORD_REQUIREMENTS } from '../utils/passwordPolicy';

export default function PasswordChangeSettings({ secondFactorRequired }) {
    const { logout } = useAuth();
    const navigate = useNavigate();
    const [passwords, setPasswords] = useState({ currentPassword: '', newPassword: '', confirmPassword: '' });
    const [secondFactorCode, setSecondFactorCode] = useState('');
    const [isUpdatingPassword, setIsUpdatingPassword] = useState(false);
    const [passwordMessage, setPasswordMessage] = useState({ type: '', text: '' });

    // --- PASSWORD CHANGE LOGIC
    const handleSavePassword = async (e) => {
        e.preventDefault();
        if (isUpdatingPassword || (secondFactorRequired && !secondFactorCode.trim())) return;
        setPasswordMessage({ type: '', text: '' });

        if (passwords.newPassword !== passwords.confirmPassword) {
            setPasswordMessage({ type: 'danger', text: 'Az új jelszavak nem egyeznek!' });
            return;
        }

        const policyError = passwordError(passwords.newPassword);
        if (policyError) { setPasswordMessage({ type: 'danger', text: policyError }); return; }

        setIsUpdatingPassword(true);
        try {
            await api.put('/users/me/password', {
                currentPassword: passwords.currentPassword,
                newPassword: passwords.newPassword,
                ...(secondFactorRequired && { secondFactorCode: secondFactorCode.trim() }),
            });

            setPasswords({ currentPassword: '', newPassword: '', confirmPassword: '' });
            setSecondFactorCode('');
            // Clear local authentication immediately; logout serializes cookie cleanup with refresh/login.
            void logout();
            navigate('/login', { replace: true, state: { successMessage:
                'Jelszavad sikeresen módosult. Minden eszközön kijelentkeztettünk. Jelentkezz be az új jelszavaddal.' } });
        } catch (err) {
            const errorMsg = err.response?.data?.message || err.response?.data || 'Hiba történt a jelszó módosításakor.';
            setPasswordMessage({ type: 'danger', text: typeof errorMsg === 'string' ? errorMsg : 'Hiba történt!' });
        } finally {
            setIsUpdatingPassword(false);
        }
    };


    return (<>
        {/* --- PASSWORD CHANGE --- */}
        <h2 className="h5 fw-bold text-info mb-3"><UiIcon name="lock" className="me-1" />Jelszó módosítása</h2>

        <LearningFeedback label="Jelszó" error={passwordMessage.type === 'danger' ? passwordMessage.text : ''}
            feedback={passwordMessage.type === 'success' ? { type: 'success', msg: passwordMessage.text } : null} />

        <p id="settings-password-session-help" className="text-light opacity-75">
            A jelszó módosítása után minden eszközön kijelentkeztetünk, ezen az eszközön is újra be kell lépned.
        </p>
        <Form onSubmit={handleSavePassword} aria-describedby="settings-password-session-help" style={{ maxWidth: '500px' }}>
            <Form.Group className="mb-3" controlId="settings-current-password">
                <Form.Label className="text-light opacity-75">Jelenlegi jelszó</Form.Label>
                <Form.Control
                    type="password"
                    autoComplete="current-password"
                    className="bg-secondary bg-opacity-25 text-light border-secondary"
                    value={passwords.currentPassword}
                    onChange={(e) => setPasswords({ ...passwords, currentPassword: e.target.value })}
                    required
                    readOnly={isUpdatingPassword}
                />
            </Form.Group>

            <Form.Group className="mb-3" controlId="settings-new-password">
                <Form.Label className="text-light opacity-75">Új jelszó</Form.Label>
                <Form.Control
                    type="password"
                    autoComplete="new-password"
                    className="bg-secondary bg-opacity-25 text-light border-secondary"
                    placeholder="Legalább 15 karakter"
                    aria-describedby="settings-password-requirements"
                    value={passwords.newPassword}
                    onChange={(e) => setPasswords({ ...passwords, newPassword: e.target.value })}
                    minLength={15}
                    required
                    readOnly={isUpdatingPassword}
                />
            </Form.Group>

            <p id="settings-password-requirements" className="small">{PASSWORD_REQUIREMENTS}</p>
            <Form.Group className="mb-4" controlId="settings-confirm-password">
                <Form.Label className="text-light opacity-75">Új jelszó megerősítése</Form.Label>
                <Form.Control
                    type="password"
                    autoComplete="new-password"
                    className="bg-secondary bg-opacity-25 text-light border-secondary"
                    value={passwords.confirmPassword}
                    onChange={(e) => setPasswords({ ...passwords, confirmPassword: e.target.value })}
                    minLength={15}
                    required
                    readOnly={isUpdatingPassword}
                />
            </Form.Group>

            {secondFactorRequired && <AccountChangeFactorField id="settings-password-factor" value={secondFactorCode}
                onChange={setSecondFactorCode} busy={isUpdatingPassword} />}
            <Button
                variant="info"
                type="submit"
                className="fw-bold text-dark px-4"
                aria-disabled={isUpdatingPassword || !passwords.currentPassword || !passwords.newPassword ||
                    !passwords.confirmPassword || (secondFactorRequired && !secondFactorCode.trim())}
                aria-busy={isUpdatingPassword}
            >
                {isUpdatingPassword && <Spinner size="sm" aria-hidden="true" className="me-2" />}Jelszó frissítése
            </Button>
        </Form>

    </>);
}
