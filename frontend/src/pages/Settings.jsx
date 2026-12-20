import UiIcon from '../components/UiIcon';
import React, { useState } from 'react';
import { Container, Card, Form, Button, Spinner, Tabs, Tab } from 'react-bootstrap';
import { useAuth } from '../context/AuthContext.jsx';
import { useLocation, useNavigate } from 'react-router-dom';
import api from '../services/api.jsx';
import LearningFeedback from '../components/LearningFeedback';
import AccessibleCode from '../components/AccessibleCode';
import OAuthConnections from '../components/OAuthConnections';
import ProfilePictureSettings from '../components/ProfilePictureSettings';
import EmailChangeSettings from '../components/EmailChangeSettings';
import PasswordChangeSettings from '../components/PasswordChangeSettings';
import TotpSettings from '../components/TotpSettings';
import PrivacySettings from '../components/PrivacySettings';
import ProfileVisibilitySettings from '../components/profile/ProfileVisibilitySettings';

const Settings = () => {
    const { user, setUser } = useAuth();
    const navigate = useNavigate();
    const location = useLocation();

    // --- STATES ---
    const [difficulty, setDifficulty] = useState(user?.preferredDifficulty || 'MEDIUM');
    const [isUpdatingDiff, setIsUpdatingDiff] = useState(false);
    const [diffMessage, setDiffMessage] = useState({ type: '', text: '' });

    const [name, setName] = useState(user?.name || '');
    const [isUpdatingName, setIsUpdatingName] = useState(false);
    const [nameMessage, setNameMessage] = useState({ type: '', text: '' });
    const [totpEnabled, setTotpEnabled] = useState(false);

    // --- TABS LOGIC ---
    const [activeTab, setActiveTab] = useState(
        new URLSearchParams(location.search).has('oauth_link_error')
            ? 'security'
            : ['account', 'security'].includes(location.state?.settingsTab)
              ? location.state.settingsTab
              : sessionStorage.getItem('settingsActiveTab') || 'account'
    );

    const handleTabChange = tabKey => {
        setActiveTab(tabKey);
        sessionStorage.setItem('settingsActiveTab', tabKey);
    };

    // --- DIFFICULTY SAVE LOGIC ---
    const handleSavePreferences = async e => {
        e.preventDefault();
        if (isUpdatingDiff || difficulty === user.preferredDifficulty) return;
        setIsUpdatingDiff(true);
        setDiffMessage({ type: '', text: '' });

        try {
            await api.put('/users/me/preferences', { preferredDifficulty: difficulty });

            setUser(prevUser => ({
                ...prevUser,
                preferredDifficulty: difficulty,
            }));

            setDiffMessage({ type: 'success', text: 'Tanulási beállítások elmentve!' });
        } catch (err) {
            setDiffMessage({ type: 'danger', text: 'Hiba történt a beállítások mentésekor.' }, err);
        } finally {
            setIsUpdatingDiff(false);
        }
    };

    // --- USERNAME SAVE LOGIC ---
    const handleSaveName = async e => {
        e.preventDefault();
        if (isUpdatingName) return;
        const trimmed = name.trim();
        if (trimmed === user.name) return;
        if (trimmed.length < 3) {
            setNameMessage({ type: 'danger', text: 'A névnek legalább 3 karakternek kell lennie!' });
            return;
        }

        setIsUpdatingName(true);
        setNameMessage({ type: '', text: '' });

        try {
            const response = await api.put('/users/me/name', { name: trimmed });

            // Frissítjük a globális user objektumot az új névvel és az új generált userTag-gel
            setUser(prevUser => ({
                ...prevUser,
                name: response.data.name,
                userTag: response.data.userTag,
            }));

            setNameMessage({
                type: 'success',
                text: `Név sikeresen frissítve! Az új azonosítód: ${response.data.name} #${response.data.userTag}`,
            });
        } catch (err) {
            const errorMsg = err.response?.data?.message || 'Hiba történt a név módosításakor.';
            setNameMessage({ type: 'danger', text: errorMsg });
        } finally {
            setIsUpdatingName(false);
        }
    };

    if (!user) return null;

    return (
        <Container className="mt-5 pt-4 text-light pb-5" style={{ maxWidth: '900px' }}>
            <Button
                variant="link"
                className="text-info text-decoration-none p-0 mb-3 fw-bold"
                onClick={() => navigate('/profile')}
            >
                <UiIcon name="back" /> Vissza a profilomra
            </Button>

            <h1 className="h2 fw-bold mb-4">Beállítások</h1>

            <Card className="bg-dark border-0 shadow-lg rounded-4">
                <Card.Body className="p-0">
                    <Tabs
                        id="settings-tabs"
                        aria-label="Beállítások kategóriái"
                        activeKey={activeTab}
                        onSelect={handleTabChange}
                        className="custom-tabs border-secondary p-3 pb-0"
                        variant="underline"
                    >
                        {/* 1. TAB: Account information */}
                        <Tab eventKey="account" title="Fiókadatok" className="p-4">
                            <h2 className="h5 fw-bold text-info mb-4">Profilkép és Felhasználónév</h2>
                            <ProfilePictureSettings user={user} setUser={setUser} />

                            <LearningFeedback
                                label="Felhasználónév"
                                error={nameMessage.type === 'danger' ? nameMessage.text : ''}
                                feedback={
                                    nameMessage.type === 'success' ? { type: 'success', msg: nameMessage.text } : null
                                }
                            />

                            <Form onSubmit={handleSaveName}>
                                <Form.Group className="mb-4" controlId="settings-name">
                                    <Form.Label className="text-light opacity-75">
                                        Felhasználónév <span className="text-info ms-1">#{user.userTag}</span>
                                    </Form.Label>
                                    <div className="d-flex flex-wrap flex-sm-nowrap gap-2">
                                        <Form.Control
                                            type="text"
                                            className="bg-secondary bg-opacity-25 text-light border-secondary"
                                            value={name}
                                            autoComplete="nickname"
                                            aria-describedby="settings-name-help"
                                            onChange={e => setName(e.target.value)}
                                            minLength={3}
                                            maxLength={30}
                                            required
                                            readOnly={isUpdatingName}
                                        />
                                        <Button
                                            variant="info"
                                            type="submit"
                                            className="fw-bold text-dark px-4 flex-shrink-0 text-nowrap"
                                            aria-disabled={
                                                isUpdatingName || name.trim() === user.name || name.trim().length < 3
                                            }
                                            aria-busy={isUpdatingName}
                                        >
                                            {isUpdatingName && (
                                                <Spinner size="sm" aria-hidden="true" className="me-2" />
                                            )}
                                            Mentés
                                        </Button>
                                    </div>
                                    <Form.Text id="settings-name-help" className="text-secondary">
                                        A felhasználónév módosítása új, négyjegyű azonosítót (#tag) generál a neved
                                        mellé, a barátkódod (<AccessibleCode code={user.friendCode} />) viszont
                                        változatlan marad.
                                    </Form.Text>
                                </Form.Group>
                            </Form>
                            <ProfileVisibilitySettings
                                key={'visibility:' + user.userId}
                                user={user}
                                setUser={setUser}
                            />
                        </Tab>

                        {/* 2. TAB: Learning Preferences */}
                        <Tab eventKey="learning" title="Tanulás" className="p-4">
                            <h2 className="h5 fw-bold text-info mb-3">Adaptív Algoritmus</h2>
                            <p className="text-light opacity-75 mb-4">
                                Itt felülírhatod az adaptív algoritmust, és beállíthatod, hogy milyen nehézségű leckéket
                                szeretnél kapni.
                            </p>

                            <div style={{ minHeight: '50px' }}>
                                <LearningFeedback
                                    label="Tanulási beállítások"
                                    error={diffMessage.type === 'danger' ? diffMessage.text : ''}
                                    feedback={
                                        diffMessage.type === 'success'
                                            ? { type: 'success', msg: diffMessage.text }
                                            : null
                                    }
                                />
                            </div>

                            <Form onSubmit={handleSavePreferences}>
                                <Form.Group className="mb-4" controlId="preferred-difficulty">
                                    <Form.Label className="fw-bold text-light opacity-75">Célzott Nehézség</Form.Label>
                                    <Form.Select
                                        className="border-secondary p-2"
                                        value={difficulty}
                                        onChange={e => setDifficulty(e.target.value)}
                                    >
                                        <option value="DYNAMIC">
                                            Dinamikus (DYNAMIC) - Nehézség a teljesítményed alapján
                                        </option>
                                        <option value="EASY">Kezdő (EASY) – Kezdő szintű feladatok</option>
                                        <option value="MEDIUM">Haladó (MEDIUM) – Haladó szintű feladatok</option>
                                        <option value="HARD">Profi (HARD) – Profi szintű feladatok</option>
                                    </Form.Select>
                                </Form.Group>
                                <Button
                                    variant="info"
                                    type="submit"
                                    className="fw-bold text-dark"
                                    aria-disabled={isUpdatingDiff || difficulty === user.preferredDifficulty}
                                    aria-busy={isUpdatingDiff}
                                >
                                    {isUpdatingDiff && <Spinner size="sm" aria-hidden="true" className="me-2" />}
                                    Beállítások Mentése
                                </Button>
                            </Form>
                        </Tab>

                        {/* 3. TAB: Security */}
                        <Tab eventKey="security" title="Biztonság" className="p-4">
                            {activeTab === 'security' && user.verified === true && (
                                <React.Fragment key={user.userId || user.email}>
                                    <TotpSettings onEnabledChange={setTotpEnabled} />
                                    <OAuthConnections
                                        initialError={
                                            new URLSearchParams(location.search).has('oauth_link_error')
                                                ? 'A szolgáltatói hitelesítés nem fejeződött be. Indíts új összekapcsolást.'
                                                : ''
                                        }
                                        success={location.state?.oauthLinkMessage || ''}
                                    />
                                </React.Fragment>
                            )}

                            {user.verified !== true && (
                                <p className="mb-4">
                                    Belépési mód hozzáadásához előbb erősítsd meg az e-mail-címedet. A lap tetején
                                    kérhetsz új megerősítő levelet, és ellenőrizheted az állapotot.
                                </p>
                            )}
                            <EmailChangeSettings secondFactorRequired={totpEnabled} />

                            <PasswordChangeSettings secondFactorRequired={totpEnabled} />
                        </Tab>

                        {/* 4. TAB: GDPR */}
                        <Tab eventKey="privacy" title="Adatvédelem" className="p-4">
                            <PrivacySettings />
                        </Tab>
                    </Tabs>
                </Card.Body>
            </Card>
        </Container>
    );
};

export default Settings;
