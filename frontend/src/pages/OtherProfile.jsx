import AchievementIcon from '../components/AchievementIcon';
import { ProfileBackdrop } from '../components/profile/ProfileBackdrop';
import { useEffect, useState } from 'react';
import { Alert, Button, Card, Col, Container, Row, Spinner, Table } from 'react-bootstrap';
import { Link, Navigate, useLocation, useNavigate, useParams } from 'react-router-dom';
import AccessibleCode from '../components/AccessibleCode';
import ProfileLink, { ProfileAvatar } from '../components/profile/ProfileLink';
import AchievementComparison from '../components/profile/AchievementComparison';
import { useAuth } from '../context/AuthContext';
import { useNotifications } from '../context/NotificationContext';
import api from '../services/api';

const metrics = [
    ['completedLessons', 'Elvégzett leckék'],
    ['vocabularyCards', 'Mentett szókártyák'],
    ['masteredLessons', 'Lecke-Mastery'],
    ['masteredTopics', 'Témakör-Mastery'],
];

function OverallComparison({ viewer, xp, streak, otherName }) {
    return (
        <Table variant="dark" responsive size="sm" className="mb-4">
            <caption className="caption-top fw-semibold text-info">Összesített haladás</caption>
            <thead>
                <tr>
                    <th scope="col">Mutató</th>
                    <th scope="col">Te</th>
                    <th scope="col">{otherName}</th>
                    <th scope="col">Különbség (te − {otherName})</th>
                </tr>
            </thead>
            <tbody>
                {[
                    ['Összes XP', viewer.xp, xp, 'XP'],
                    ['Aktuális streak', viewer.streak, streak, 'nap'],
                ].map(([label, own, other, unit]) => {
                    const difference = own - other;
                    return (
                        <tr key={label}>
                            <th scope="row">{label}</th>
                            <td>
                                {own} {unit}
                            </td>
                            <td>
                                {other} {unit}
                            </td>
                            <td>
                                {difference > 0 ? '+' : ''}
                                {difference} {unit}
                            </td>
                        </tr>
                    );
                })}
            </tbody>
        </Table>
    );
}

function ComparisonTable({ course, otherName }) {
    return (
        <Table variant="dark" responsive size="sm" className="mb-4">
            <caption className="caption-top fw-semibold text-info">{course.courseName}</caption>
            <thead>
                <tr>
                    <th scope="col">Mutató</th>
                    <th scope="col">Te</th>
                    <th scope="col">{otherName}</th>
                </tr>
            </thead>
            <tbody>
                {metrics.map(([key, label], index) => (
                    <tr key={key}>
                        <th scope="row">{label}</th>
                        {[
                            ['viewer', course.viewer],
                            ['other', course.other],
                        ].map(([side, progress]) =>
                            progress ? (
                                <td key={side}>{progress[key]}</td>
                            ) : (
                                index === 0 && (
                                    <td key={side} rowSpan={metrics.length}>
                                        Még nem kezdte el
                                    </td>
                                )
                            )
                        )}
                    </tr>
                ))}
            </tbody>
        </Table>
    );
}

function ProfileComparison({ endpoint, otherName }) {
    const [result, setResult] = useState(null);
    const [attempt, setAttempt] = useState(0);
    useEffect(() => {
        const controller = new AbortController();
        api.get(endpoint, { signal: controller.signal, skipGlobalError: true })
            .then(({ data }) => {
                if (!controller.signal.aborted) setResult({ courses: data });
            })
            .catch(error => {
                if (!controller.signal.aborted)
                    setResult({
                        error:
                            error.response?.status === 403
                                ? 'A haladást csak elfogadott barátok hasonlíthatják össze.'
                                : 'Az összehasonlítást nem sikerült betölteni.',
                    });
            });
        return () => controller.abort();
    }, [endpoint, attempt]);

    if (!result) return <p role="status">Az összehasonlítás betöltése…</p>;
    if (result.error)
        return (
            <Alert variant="danger">
                {result.error}{' '}
                <Button
                    variant="outline-danger"
                    size="sm"
                    onClick={() => {
                        setResult(null);
                        setAttempt(value => value + 1);
                    }}
                >
                    Újra
                </Button>
            </Alert>
        );
    return result.courses.length ? (
        result.courses.map(course => <ComparisonTable key={course.courseId} course={course} otherName={otherName} />)
    ) : (
        <p className="text-body-secondary">Még egyikőtök sem kezdett el kurzust.</p>
    );
}

function LoadedProfile({ userId, back }) {
    const endpoint = '/users/' + userId + '/profile';
    const { refreshNotifications, notifications } = useNotifications();
    const [profile, setProfile] = useState(null);
    const [error, setError] = useState('');
    const [busy, setBusy] = useState(false);
    const [attempt, setAttempt] = useState(0);
    const [settledAttempt, setSettledAttempt] = useState(0);
    const [showComparison, setShowComparison] = useState(false);
    const [message, setMessage] = useState('');

    useEffect(() => {
        const controller = new AbortController();
        api.get(endpoint, { signal: controller.signal, skipGlobalError: true })
            .then(({ data }) => {
                if (controller.signal.aborted) return;
                setProfile(data);
                setError('');
            })
            .catch(err => {
                if (!controller.signal.aborted)
                    setError(
                        err.response?.status === 404
                            ? 'Ez a profil jelenleg nem elérhető.'
                            : 'A profilt nem sikerült betölteni.'
                    );
            })
            .finally(() => {
                if (!controller.signal.aborted) setSettledAttempt(attempt);
            });
        return () => controller.abort();
    }, [endpoint, attempt, notifications?.pendingFriendRequests, notifications?.totalFriends]);

    async function changeRelationship(path) {
        if (busy || attempt !== settledAttempt) return;
        setBusy(true);
        setMessage('');
        try {
            await api.post(path, undefined, { skipGlobalError: true });
            refreshNotifications?.();
        } catch (err) {
            setMessage(err.response?.data?.message || 'A barátkérelem művelete nem sikerült.');
        } finally {
            setAttempt(value => value + 1);
            setBusy(false);
        }
    }

    if (error)
        return (
            <Container className="py-4">
                {back}
                <Alert variant="danger">
                    {error}{' '}
                    <Button
                        size="sm"
                        variant="outline-danger"
                        onClick={() => {
                            setError('');
                            setAttempt(value => value + 1);
                        }}
                    >
                        Újra
                    </Button>
                </Alert>
            </Container>
        );
    if (!profile)
        return (
            <Container className="py-4">
                {back}
                <div role="status">
                    <Spinner size="sm" aria-hidden="true" /> Profil betöltése…
                </div>
            </Container>
        );

    const { person, relationship, commonClassrooms, mutualFriends, achievements } = profile;
    const requestPath = '/friendships/requests/' + relationship.incomingRequestId;
    const actionPending = busy || attempt !== settledAttempt;

    return (
        <ProfileBackdrop appearance={profile.cosmetics?.background} className="profile-page">
            <Container className="pt-4 text-light pb-5">
                {back}
                <Row className="g-4">
                    <Col lg={4}>
                        <Card className="bg-dark border-secondary">
                            <Card.Body className="text-center">
                                <ProfileAvatar
                                    url={person.profilePictureUrl}
                                    userId={person.userId}
                                    frame={profile.cosmetics?.frame}
                                    size={104}
                                />
                                <h1 className="h3 mt-3">
                                    {person.name}
                                    {person.userTag && <span className="text-info ms-2 fs-5">#{person.userTag}</span>}
                                </h1>
                                {profile.cosmetics?.biography && (
                                    <p className="profile-biography">{profile.cosmetics.biography}</p>
                                )}
                                {profile.registeredEmail && <p>E-mail: {profile.registeredEmail}</p>}
                                {profile.friendCode && (
                                    <p>
                                        Barátkód: <AccessibleCode code={profile.friendCode} />
                                    </p>
                                )}
                                <dl className="row text-start mt-4">
                                    <dt className="col-7">Összes XP</dt>
                                    <dd className="col-5 text-warning">{profile.xp}</dd>
                                    <dt className="col-7">Napi sorozat</dt>
                                    <dd className="col-5">{profile.streak} nap</dd>
                                </dl>
                                <div
                                    className="d-flex gap-2 flex-wrap justify-content-center"
                                    aria-busy={actionPending}
                                >
                                    {relationship.state === 'NONE' && (
                                        <Button
                                            disabled={actionPending}
                                            variant="info"
                                            onClick={() => changeRelationship('/friendships/request/' + userId)}
                                        >
                                            Barátkérelem küldése
                                        </Button>
                                    )}
                                    {relationship.state === 'OUTGOING' && (
                                        <p role="status" className="mb-0">
                                            Kérelem elküldve
                                        </p>
                                    )}
                                    {relationship.state === 'INCOMING' && (
                                        <>
                                            <Button
                                                disabled={actionPending}
                                                variant="info"
                                                onClick={() => changeRelationship(requestPath + '/accept')}
                                            >
                                                Elfogadás
                                            </Button>
                                            <Button
                                                disabled={actionPending}
                                                variant="outline-light"
                                                onClick={() => changeRelationship(requestPath + '/reject')}
                                            >
                                                Elutasítás
                                            </Button>
                                        </>
                                    )}
                                    {relationship.state === 'FRIENDS' && (
                                        <p role="status" className="mb-0 text-success">
                                            Barátok vagytok
                                        </p>
                                    )}
                                </div>
                                {message && (
                                    <p role="alert" className="text-danger mt-3 mb-0">
                                        {message}
                                    </p>
                                )}
                            </Card.Body>
                        </Card>
                    </Col>
                    <Col lg={8} className="d-flex flex-column gap-4">
                        <Card className="bg-dark border-secondary">
                            <Card.Body>
                                <h2 className="h5 text-warning">
                                    {relationship.state === 'FRIENDS'
                                        ? 'Kitüntetések összehasonlítása'
                                        : 'Kitüntetések'}
                                </h2>
                                {relationship.state === 'FRIENDS' ? (
                                    <AchievementComparison achievements={achievements} otherName={person.name} />
                                ) : achievements.length ? (
                                    <ul className="list-unstyled mb-0">
                                        {achievements.map(award => (
                                            <li key={award.achievementId} className="py-2">
                                                <strong>
                                                    <AchievementIcon value={award.iconUrl} className="me-1" />
                                                    {award.name}
                                                </strong>
                                                <div className="text-body-secondary small">{award.description}</div>
                                            </li>
                                        ))}
                                    </ul>
                                ) : (
                                    <p className="text-body-secondary mb-0">Még nincs megszerzett kitüntetése.</p>
                                )}
                            </Card.Body>
                        </Card>
                        <Card className="bg-dark border-secondary">
                            <Card.Body>
                                <h2 className="h5 text-info">Közös osztálytermek</h2>
                                {commonClassrooms.length ? (
                                    <ul className="mb-0">
                                        {commonClassrooms.map(room => (
                                            <li key={room.classroomId}>
                                                <Link className="link-info" to={'/classrooms/' + room.classroomId}>
                                                    {room.name}
                                                </Link>
                                            </li>
                                        ))}
                                    </ul>
                                ) : (
                                    <p className="text-body-secondary mb-0">Nincs közös osztálytermetek.</p>
                                )}
                            </Card.Body>
                        </Card>
                        {relationship.state === 'FRIENDS' && (
                            <>
                                <Card className="bg-dark border-secondary">
                                    <Card.Body>
                                        <h2 className="h5 text-info">Közös barátok</h2>
                                        {mutualFriends?.length ? (
                                            <ul className="list-unstyled d-flex flex-wrap gap-3 mb-0">
                                                {mutualFriends.map(friend => (
                                                    <li key={friend.userId}>
                                                        <ProfileLink
                                                            userId={friend.userId}
                                                            name={friend.name}
                                                            tag={friend.userTag}
                                                            picture={friend.profilePictureUrl}
                                                        />
                                                    </li>
                                                ))}
                                            </ul>
                                        ) : (
                                            <p className="text-body-secondary mb-0">Nincs közös barátotok.</p>
                                        )}
                                    </Card.Body>
                                </Card>
                                <Card className="bg-dark border-secondary">
                                    <Card.Body>
                                        <h2 className="h5 text-info">Haladás összehasonlítása</h2>
                                        <Button
                                            variant="outline-info"
                                            aria-expanded={showComparison}
                                            onClick={() => setShowComparison(value => !value)}
                                        >
                                            {showComparison ? 'Összehasonlítás bezárása' : 'Összehasonlítás megnyitása'}
                                        </Button>
                                        {showComparison && (
                                            <div className="mt-3">
                                                {profile.viewerStats && (
                                                    <OverallComparison
                                                        viewer={profile.viewerStats}
                                                        xp={profile.xp}
                                                        streak={profile.streak}
                                                        otherName={person.name}
                                                    />
                                                )}
                                                <ProfileComparison
                                                    endpoint={endpoint + '/comparison'}
                                                    otherName={person.name}
                                                />
                                            </div>
                                        )}
                                    </Card.Body>
                                </Card>
                            </>
                        )}
                    </Col>
                </Row>
            </Container>
        </ProfileBackdrop>
    );
}

export default function OtherProfile() {
    const { userId } = useParams();
    const { user } = useAuth();
    const { state } = useLocation();
    const navigate = useNavigate();
    if (user?.userId === userId) return <Navigate to="/profile" replace />;
    const back = (
        <Button
            variant="outline-info"
            className="mobile-touch-target mb-3"
            onClick={() => {
                if (state?.fromProfileLink) navigate(-1);
                else navigate('/friends', { replace: true });
            }}
        >
            <span aria-hidden="true">← </span>Vissza
        </Button>
    );
    return <LoadedProfile key={user?.userId + ':' + userId} userId={userId} back={back} />;
}
