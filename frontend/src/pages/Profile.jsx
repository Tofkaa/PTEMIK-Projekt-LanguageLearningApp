import UiIcon from '../components/UiIcon';
import BiographyEditor from '../components/profile/BiographyEditor';
import { ProfileAvatar } from '../components/profile/ProfileLink';
import { ProfileBackdrop } from '../components/profile/ProfileBackdrop';
import InvitationShare from '../components/InvitationShare';
import api from '../services/api';
import { useEffect, useRef, useState } from 'react';
import { Container, Row, Col, Card, Badge, Button } from 'react-bootstrap';
import { useAuth } from '../context/AuthContext.jsx';
import StreakIndicator from '../components/StreakIndicator';
import { Link, useNavigate, useLocation } from 'react-router-dom';
import AchievementsSection from '../components/profile/AchievementSection.jsx';
import RecentResultsSection from '../components/profile/RecentResultsSection.jsx';
import AccessibleCode from '../components/AccessibleCode';
import { HiddenIdentifierLabel } from '../components/profile/ProfileVisibilitySettings';

const Profile = () => {
    const { user, streak, syncXp } = useAuth();
    const [presentation, setPresentation] = useState(null);
    const cosmetics = presentation?.userId === user?.userId ? presentation?.cosmetics : null;
    useEffect(() => {
        if (!user?.userId) return;
        let active = true;
        api.get('/rewards/profile', { skipGlobalError: true })
            .then(response => {
                if (active) setPresentation({ userId: user.userId, cosmetics: response.data });
            })
            .catch(() => {});
        return () => {
            active = false;
        };
    }, [user?.userId]);
    const navigate = useNavigate();
    const { hash } = useLocation();
    const achievementsHeading = useRef(null);
    useEffect(() => {
        if (hash === '#achievements' && achievementsHeading.current) {
            achievementsHeading.current.focus();
            achievementsHeading.current.scrollIntoView({ block: 'start' });
        }
    }, [hash]);

    useEffect(() => {
        if (!user?.userId || !syncXp) return;
        let active = true;
        api.get('/users/me')
            .then(({ data }) => {
                if (active && data.userId === user.userId) syncXp(user.userId, data.xp);
            })
            .catch(() => {});
        return () => {
            active = false;
        };
    }, [user?.userId, syncXp]);

    const roleLabels = {
        ADMIN: 'Rendszergazda',
        TEACHER: 'Tanár',
        STUDENT: 'Diák',
    };

    if (!user) return null;

    return (
        <ProfileBackdrop appearance={cosmetics?.background} className="profile-page">
            <Container className="pt-4 text-light pb-5">
                <div className="d-flex flex-wrap gap-3 justify-content-between align-items-center mb-4">
                    <h1 className="h2 fw-bold text-info mb-0">Felhasználói Profil</h1>
                    <div className="d-flex flex-wrap gap-2">
                        <Link className="btn btn-info fw-bold rounded-pill px-4" to="/profile/shop">
                            Profilbolt
                        </Link>
                        <Button
                            variant="outline-info"
                            className="fw-bold rounded-pill px-4"
                            onClick={() => navigate('/settings')}
                        >
                            <UiIcon name="settings" className="me-1" />
                            Fiók beállításai
                        </Button>
                    </div>
                </div>

                <Row className="g-4">
                    {/* --- LEFT COLUMN: USER DATA --- */}
                    <Col md={4}>
                        <div className="sticky-top" style={{ top: '20px', zIndex: 10 }}>
                            <Card className="shadow-lg border-0 bg-dark text-center rounded-4">
                                <Card.Body className="p-4 d-flex flex-column align-items-center">
                                    {/* Clickable Avatar (Redirects to the settings page) */}
                                    <Link
                                        to="/settings"
                                        state={{ settingsTab: 'account' }}
                                        aria-label="Profilkép módosítása"
                                        className="position-relative d-inline-block mx-auto mb-3"
                                        style={{ width: '120px', height: '120px', cursor: 'pointer' }}
                                    >
                                        <ProfileAvatar
                                            url={user.profilePictureUrl}
                                            userId={user.userId}
                                            frame={cosmetics?.frame}
                                            size={120}
                                        />
                                        <Badge
                                            aria-hidden="true"
                                            bg="info"
                                            text="dark"
                                            pill
                                            className="position-absolute bottom-0 end-0 p-2 shadow"
                                        >
                                            <UiIcon name="edit" />
                                        </Badge>
                                    </Link>

                                    <h2 className="h4 fw-bold text-light mt-2 mb-1">{user.name}</h2>
                                    {cosmetics?.biographySettings && (
                                        <BiographyEditor biography={cosmetics.biographySettings} />
                                    )}
                                    <p className="text-light mb-3">{user.email}</p>
                                    <div className="text-center mt-3 mb-4">
                                        <p className="h3 text-light fw-bold mb-1">
                                            {user.name} <span className="text-info fs-5">#{user.userTag}</span>
                                        </p>
                                        <HiddenIdentifierLabel hidden={user.hideUserTag} />
                                        <Badge
                                            bg="dark"
                                            border="secondary"
                                            className="border text-light font-monospace px-3 py-2 mt-2 fs-6"
                                        >
                                            {'Barátkód: '}
                                            <span className="text-warning">
                                                <AccessibleCode code={user.friendCode} />
                                            </span>
                                        </Badge>
                                        <HiddenIdentifierLabel hidden={user.hideFriendCode} />
                                    </div>
                                    <InvitationShare targetName={user.name} />
                                    <Badge bg="info" text="dark" className="px-3 py-2 rounded-pill mb-4 fw-bold">
                                        {roleLabels[user.role] || 'Diák'}
                                    </Badge>

                                    <dl className="d-flex flex-column gap-3 w-100 mb-2">
                                        <div className="w-100 p-3 bg-black bg-opacity-25 rounded-3 border border-secondary text-start">
                                            <dt className="text-body-secondary small text-uppercase fw-bold">
                                                Összes XP
                                            </dt>
                                            <dd className="h3 text-warning fw-bold mb-0">
                                                <UiIcon name="star" className="me-1" />
                                                {user.xp}
                                            </dd>
                                        </div>
                                        <div className="w-100 p-3 bg-black bg-opacity-25 rounded-3 border border-secondary d-flex flex-wrap gap-2 justify-content-between align-items-center">
                                            <dt className="text-body-secondary small text-uppercase fw-bold">
                                                Napi sorozat
                                            </dt>
                                            <dd className="mb-0">
                                                <StreakIndicator streak={streak} />
                                            </dd>
                                        </div>
                                    </dl>
                                </Card.Body>
                            </Card>
                        </div>
                    </Col>

                    {/* --- RIGHT COLUMN: RESULTS AND ACHIEVEMENTS --- */}
                    <Col md={8}>
                        <Card className="bg-dark text-light border-0 shadow-lg mb-4 rounded-4 p-2">
                            <Card.Body>
                                <h2 className="h4 fw-bold text-info mb-3 border-bottom border-secondary pb-2">
                                    <UiIcon name="chart" className="me-2" /> Legutóbbi Eredmények
                                </h2>
                                <RecentResultsSection />
                            </Card.Body>
                        </Card>

                        <Card className="bg-dark text-light border-0 shadow-lg rounded-4 p-2">
                            <Card.Body>
                                <h2
                                    id="achievements"
                                    ref={achievementsHeading}
                                    tabIndex={-1}
                                    className="h4 fw-bold text-warning mb-3 border-bottom border-secondary pb-2"
                                >
                                    <UiIcon name="medal" className="me-2" /> Kitüntetéseim
                                </h2>
                                <AchievementsSection />
                            </Card.Body>
                        </Card>
                    </Col>
                </Row>
            </Container>
        </ProfileBackdrop>
    );
};

export default Profile;
