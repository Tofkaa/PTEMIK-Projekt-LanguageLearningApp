import UiIcon from '../components/UiIcon';
import CoursePicker from '../components/CoursePicker';
import { CourseIntroPreview } from '../components/CourseIntro';
import { oauthAuthorizationUrl } from '../utils/oauthAuthorization';
import { passwordError, PASSWORD_REQUIREMENTS } from '../utils/passwordPolicy';
import { readInvitation } from '../utils/invitationIntent';
import { useState, useEffect } from 'react';
import { Link, useNavigate } from 'react-router-dom';
import { Form, Button, Card, Container, Row, Col, ButtonGroup, ToggleButton } from 'react-bootstrap';
import api from '../services/api.jsx';
import axios from 'axios';
import { beginAuthentication, queueAuthCookieOperation } from '../services/authSession';
import ThemeToggle from '../components/ThemeToggle.jsx';
import { useTheme } from '../context/ThemeContext.jsx';
import LearningFeedback from '../components/LearningFeedback';
import useStageFocus from '../hooks/useStageFocus';

const Register = () => {
    const { theme } = useTheme();
    const [name, setName] = useState(sessionStorage.getItem('reg_name') || '');
    const [email, setEmail] = useState(sessionStorage.getItem('reg_email') || '');
    const [password, setPassword] = useState('');
    const [confirmPassword, setConfirmPassword] = useState('');
    const [preferredDifficulty, setPreferredDifficulty] = useState(
        sessionStorage.getItem('reg_preferredDifficulty') || 'DYNAMIC'
    );
    const [role, setRole] = useState(sessionStorage.getItem('reg_role') || 'STUDENT');
    const [courseId, setCourseId] = useState(sessionStorage.getItem('reg_courseId') || '');

    const [acceptTerms, setAcceptTerms] = useState(sessionStorage.getItem('reg_acceptTerms') === 'true');

    const [error, setError] = useState('');
    const [isSubmitting, setIsSubmitting] = useState(false);
    const [isRegistered, setIsRegistered] = useState(false);
    const [hasInvitation] = useState(() => Boolean(readInvitation()));
    const headingRef = useStageFocus(isRegistered);

    const navigate = useNavigate();

    useEffect(() => {
        sessionStorage.setItem('reg_name', name);
        sessionStorage.setItem('reg_email', email);
        sessionStorage.setItem('reg_preferredDifficulty', preferredDifficulty);
        sessionStorage.setItem('reg_role', role);
        sessionStorage.setItem('reg_courseId', courseId);
        sessionStorage.setItem('reg_acceptTerms', acceptTerms.toString());
    }, [name, email, password, confirmPassword, preferredDifficulty, role, courseId, acceptTerms]);

    const handleSubmit = async e => {
        e.preventDefault();
        setError('');

        if (password !== confirmPassword) {
            setError('A két jelszó nem egyezik! Kérlek, próbáld újra.');
            return;
        }

        const policyError = passwordError(password);
        if (policyError) {
            setError(policyError);
            return;
        }

        if (!courseId) {
            setError('Válassz kurzust a regisztrációhoz.');
            return;
        }
        setIsSubmitting(true);
        const epoch = beginAuthentication(false);

        try {
            await queueAuthCookieOperation(epoch, () =>
                api.post(
                    '/auth/register',
                    {
                        name,
                        email,
                        password,
                        preferredDifficulty,
                        role,
                        courseId,
                        acceptTerms,
                    },
                    { _authEpoch: epoch, timeout: 15000, skipGlobalError: true }
                )
            );

            setIsRegistered(true);

            sessionStorage.removeItem('reg_name');
            sessionStorage.removeItem('reg_email');
            sessionStorage.removeItem('reg_password');
            sessionStorage.removeItem('reg_confirmPassword');
            sessionStorage.removeItem('reg_preferredDifficulty');
            sessionStorage.removeItem('reg_role');
            sessionStorage.removeItem('reg_courseCode');
            sessionStorage.removeItem('reg_courseId');
            sessionStorage.removeItem('reg_acceptTerms');
        } catch (err) {
            if (axios.isCancel(err)) return;

            if (err.response && err.response.data) {
                setError(err.response.data.message || 'Hiba történt a regisztráció során. (Foglalt email?)');
            } else {
                setError('Nem sikerült csatlakozni a szerverhez.');
            }
        } finally {
            setIsSubmitting(false);
        }
    };

    if (isRegistered) {
        return (
            <Container className="mt-5 position-relative">
                <div className="position-absolute top-0 end-0 p-3" style={{ zIndex: 1000 }}>
                    <ThemeToggle />
                </div>

                <Row className="justify-content-center">
                    <Col md={8} lg={5}>
                        <Card className="bg-dark text-light border-info shadow-lg mt-5 text-center p-4">
                            <Card.Body>
                                <div aria-hidden="true" className="text-info mb-3" style={{ fontSize: '3rem' }}>
                                    <UiIcon name="mail" />
                                </div>
                                <h1 ref={headingRef} tabIndex={-1} className="h3 fw-bold app-accent-text mb-3">
                                    Ellenőrizd a postafiókodat!
                                </h1>
                                <p className="mb-3">
                                    {'Sikeresen regisztráltál! Küldtünk egy megerősítő linket a(z) '}
                                    <strong className="text-light">{email}</strong> címre.
                                </p>
                                <p className="small text-secondary mb-4">
                                    A fiókod használatához előbb rá kell kattintanod a levélben található linkre. Ha nem
                                    találod a levelet, nézd meg a Spam mappában is!
                                </p>
                                {hasInvitation && (
                                    <p>
                                        Az emailcímed megerősítése után térj vissza erre a lapra, és jelentkezz be a
                                        meghívó folytatásához.
                                    </p>
                                )}
                                <Button
                                    variant="outline-info"
                                    onClick={() => navigate('/login')}
                                    className="w-100 fw-bold"
                                >
                                    Vissza a bejelentkezéshez
                                </Button>
                            </Card.Body>
                        </Card>
                    </Col>
                </Row>
            </Container>
        );
    }

    return (
        <Container className="auth-page mt-5">
            <div className="d-flex justify-content-end px-3">
                <ThemeToggle />
            </div>

            <Row className="justify-content-center">
                <Col md={8} lg={5}>
                    <Card className="bg-transparent border-0 mt-5 text-light">
                        <Card.Body className="p-5">
                            <h1 ref={headingRef} tabIndex={-1} className="h2 text-center mb-4 fw-bold">
                                Új fiók létrehozása
                            </h1>

                            <LearningFeedback error={error} />

                            <Form onSubmit={handleSubmit}>
                                <Form.Group className="mb-3" controlId="formName">
                                    <Form.Label>Teljes név</Form.Label>
                                    <Form.Control
                                        type="text"
                                        autoComplete="name"
                                        placeholder="Pl. Teszt Elek"
                                        value={name}
                                        onChange={e => setName(e.target.value)}
                                        required
                                        disabled={isSubmitting}
                                    />
                                </Form.Group>

                                <Form.Group className="mb-3" controlId="formEmail">
                                    <Form.Label>Email cím</Form.Label>
                                    <Form.Control
                                        type="email"
                                        autoComplete="email"
                                        placeholder="pelda@email.com"
                                        value={email}
                                        onChange={e => setEmail(e.target.value)}
                                        required
                                        disabled={isSubmitting}
                                    />
                                </Form.Group>

                                <p id="password-requirements" className="small">
                                    {PASSWORD_REQUIREMENTS}
                                </p>
                                <Form.Group className="mb-3" controlId="formPassword">
                                    <Form.Label>Jelszó</Form.Label>
                                    <Form.Control
                                        type="password"
                                        placeholder="Legalább 15 karakter"
                                        aria-describedby="password-requirements"
                                        value={password}
                                        onChange={e => setPassword(e.target.value)}
                                        required
                                        minLength={15}
                                        autoComplete="new-password"
                                        disabled={isSubmitting}
                                    />
                                </Form.Group>

                                <Form.Group className="mb-4" controlId="formConfirmPassword">
                                    <Form.Label>Jelszó újra</Form.Label>
                                    <Form.Control
                                        type="password"
                                        placeholder="Jelszó megerősítése"
                                        value={confirmPassword}
                                        onChange={e => setConfirmPassword(e.target.value)}
                                        required
                                        minLength={15}
                                        autoComplete="new-password"
                                        disabled={isSubmitting}
                                    />
                                </Form.Group>

                                <Form.Group as="fieldset" className="mb-4 text-center">
                                    <Form.Label as="legend" className="d-block mb-2 text-light fw-bold">
                                        Fiók típusa
                                    </Form.Label>
                                    <ButtonGroup className="w-100 shadow-sm">
                                        <ToggleButton
                                            id="role-student"
                                            type="radio"
                                            variant="outline-info"
                                            name="role"
                                            value="STUDENT"
                                            checked={role === 'STUDENT'}
                                            onChange={e => setRole(e.currentTarget.value)}
                                            className="fw-bold"
                                            disabled={isSubmitting}
                                        >
                                            <UiIcon name="student" className="me-1" />
                                            Tanuló
                                        </ToggleButton>
                                        <ToggleButton
                                            id="role-teacher"
                                            type="radio"
                                            variant="outline-info"
                                            name="role"
                                            value="TEACHER"
                                            checked={role === 'TEACHER'}
                                            onChange={e => setRole(e.currentTarget.value)}
                                            className="fw-bold"
                                            disabled={isSubmitting}
                                        >
                                            <UiIcon name="teacher" className="me-1" />
                                            Tanár
                                        </ToggleButton>
                                    </ButtonGroup>
                                </Form.Group>

                                <Form.Group
                                    controlId="registration-course"
                                    className="mb-4 p-3 border border-secondary rounded bg-dark bg-opacity-50 shadow-sm"
                                >
                                    <Form.Label className="text-light fw-bold">
                                        <UiIcon name="globe" className="me-1" />
                                        Melyik nyelvet szeretnéd tanulni?
                                    </Form.Label>
                                    <CoursePicker
                                        id="registration-course"
                                        value={courseId}
                                        onChange={setCourseId}
                                        disabled={isSubmitting}
                                    />
                                    {courseId && <CourseIntroPreview courseId={courseId} />}
                                </Form.Group>

                                <Form.Group
                                    controlId="registration-difficulty"
                                    className="mb-4 p-3 border border-secondary rounded bg-dark bg-opacity-50 shadow-sm"
                                >
                                    <Form.Label className="text-light fw-bold">
                                        <UiIcon name="book" className="me-1" />
                                        Tanulási Mód
                                    </Form.Label>
                                    <Form.Select
                                        value={preferredDifficulty}
                                        onChange={e => setPreferredDifficulty(e.target.value)}
                                        className="bg-secondary text-light border-0 shadow-sm"
                                        style={{ cursor: 'pointer' }}
                                        disabled={isSubmitting}
                                    >
                                        <option value="DYNAMIC">Dinamikus (Ajánlott)</option>
                                        <option value="EASY">Fix: Kezdő (Csak EASY feladatok)</option>
                                        <option value="MEDIUM">Fix: Haladó (Csak MEDIUM feladatok)</option>
                                        <option value="HARD">Fix: Profi (Csak HARD feladatok)</option>
                                    </Form.Select>
                                    <Form.Text className="text-body-secondary small mt-2 d-block">
                                        Ezeket a beállításokat később a profilodban bármikor módosíthatod.
                                    </Form.Text>
                                </Form.Group>

                                <Form.Group className="mb-4 text-start" controlId="formBasicCheckbox">
                                    <Form.Check
                                        type="checkbox"
                                        className="text-light"
                                        required
                                        disabled={isSubmitting}
                                        checked={acceptTerms}
                                        onChange={e => setAcceptTerms(e.target.checked)}
                                        label={
                                            <span className="small">
                                                {'Elolvastam és elfogadom az '}
                                                <Link to="/terms" className="text-info fw-bold">
                                                    Általános Szerződési Feltételeket
                                                </Link>{' és az '}
                                                <Link to="/privacy" className="text-info fw-bold">
                                                    Adatkezelési Tájékoztatót
                                                </Link>
                                                .
                                            </span>
                                        }
                                    />
                                </Form.Group>

                                <Button
                                    variant="primary"
                                    type="submit"
                                    className="w-100 mb-3 py-2 fw-bold"
                                    disabled={isSubmitting}
                                >
                                    {isSubmitting ? 'Regisztráció folyamatban...' : 'Regisztráció'}
                                </Button>
                            </Form>

                            <div className="text-center my-4 position-relative">
                                <hr className="border-secondary opacity-25" />
                                <span
                                    className="bg-transparent text-secondary px-3 position-absolute top-50 start-50 translate-middle"
                                    style={{ backgroundColor: 'var(--bs-dark)' }}
                                >
                                    VAGY
                                </span>
                            </div>

                            <div className="d-flex flex-column gap-3 mb-4">
                                <Button
                                    variant={theme === 'dark' ? 'outline-light' : 'outline-dark'}
                                    className="fw-bold py-2 d-flex align-items-center justify-content-center gap-2"
                                    onClick={() => (window.location.href = oauthAuthorizationUrl('google'))}
                                    disabled={isSubmitting}
                                >
                                    <img
                                        src="https://upload.wikimedia.org/wikipedia/commons/c/c1/Google_%22G%22_logo.svg"
                                        alt=""
                                        width="20"
                                    />
                                    Belépés Google fiókkal
                                </Button>

                                <Button
                                    variant={theme === 'dark' ? 'outline-light' : 'outline-dark'}
                                    className="fw-bold py-2 d-flex align-items-center justify-content-center gap-2"
                                    onClick={() => (window.location.href = oauthAuthorizationUrl('discord'))}
                                    disabled={isSubmitting}
                                >
                                    <img
                                        src="https://assets-global.website-files.com/6257adef93867e50d84d30e2/636e0a69f118df70ad7828d4_icon_clyde_blurple_RGB.svg"
                                        alt=""
                                        width="24"
                                    />
                                    Belépés Discord fiókkal
                                </Button>
                            </div>

                            <div className="text-center mt-3">
                                <span className="text-light">Már van fiókod? </span>
                                <Link to="/login" className="app-accent-link fw-bold">
                                    Lépj be itt!
                                </Link>
                            </div>
                        </Card.Body>
                    </Card>
                </Col>
            </Row>
        </Container>
    );
};

export default Register;
