import UiIcon from './UiIcon';
import useCursorList from '../hooks/useCursorList';
import ListNavigation from './ListNavigation';
import ListToolbar from './ListToolbar';
import ProfileLink from './profile/ProfileLink';
/**
 * @file ActiveChallenges.jsx
 * @description Displays the list of ongoing duels for the authenticated user.
 * Manages the UI state to distinguish between waiting periods and actionable turns,
 * and accurately handles timestamp display via centralized utilities.
 */

import { useState, useEffect, useRef } from 'react';
import { Card, Button, Spinner, Row, Col } from 'react-bootstrap';
import { useNavigate } from 'react-router-dom';
import api from '../services/api';
import { useAuth } from '../context/AuthContext';
import { useNotifications } from '../context/NotificationContext';
import { formatToLocalDisplay } from '../utils/dateUtils';

/**
 * @component
 * @returns {React.ReactElement} Grid of active challenges.
 */
const ActiveChallenges = () => {
    const navigate = useNavigate();
    const { user } = useAuth();
    const [query, setQuery] = useState('');
    const [direction, setDirection] = useState('DESC');
    const list = useCursorList(
        (params, signal) => api.get('/challenges/active', { params, signal }),
        { q: query, direction },
        user?.userId
    );
    const { items: challenges, isLoading: loading } = list;
    const { notifications } = useNotifications();
    const reload = list.reload;
    const previousCount = useRef(notifications.pendingChallenges);
    useEffect(() => {
        if (previousCount.current === notifications.pendingChallenges) return;
        previousCount.current = notifications.pendingChallenges;
        reload();
    }, [notifications.pendingChallenges, reload]);

    /**
     * Navigates the user to the lesson player to execute their turn in a duel.
     *
     * @param {Object} challenge - The target challenge data object.
     */
    const handlePlayChallenge = challenge => {
        navigate(`/lesson/${challenge.lessonId}?challengeId=${challenge.challengeId}`);
    };

    if (loading)
        return (
            <div role="status" className="text-center p-4">
                <Spinner animation="border" variant="warning" aria-hidden="true" /> Aktív kihívások betöltése…
            </div>
        );

    return (
        <div className="p-3">
            <ListToolbar
                list={list}
                label="Aktív kihívások"
                query={query}
                setQuery={setQuery}
                direction={direction}
                setDirection={setDirection}
            />
            {!list.pending && challenges.length === 0 && <p>Nincs megjeleníthető kihívás.</p>}
            <h2 className="h5 text-light mb-4">Aktív Kihívások ({challenges.length})</h2>
            <Row>
                {challenges.map(challenge => {
                    const iAmChallenger = challenge.challengerId === user?.userId;
                    const opponent = iAmChallenger ? 'opponent' : 'challenger';
                    return (
                        <Col md={12} key={challenge.challengeId} className="mb-3">
                            <Card
                                className={`bg-dark border-${challenge.isMyTurn ? 'warning' : 'secondary'} shadow-sm`}
                            >
                                <Card.Body className="d-flex flex-wrap gap-3 justify-content-between align-items-center">
                                    <div>
                                        <h3 className="h5 text-light mb-1 fw-bold">
                                            <UiIcon name={iAmChallenger ? 'target' : 'flame'} className="me-1" />
                                            {iAmChallenger && 'Kihívtad: '}
                                            <ProfileLink
                                                userId={challenge[opponent + 'Id']}
                                                name={challenge[opponent + 'Name']}
                                                picture={challenge[opponent + 'PictureUrl']}
                                                available={challenge[opponent + 'Available']}
                                            />
                                            {!iAmChallenger && ' kihívott téged!'}
                                        </h3>
                                        <p className="mb-1">Lecke: {challenge.lessonTitle || 'Kihívásfeladat'}</p>
                                        <div className="text-secondary small mt-1">
                                            Küldve: {formatToLocalDisplay(challenge.startTime)}
                                        </div>
                                    </div>
                                    <div className="d-flex flex-column align-items-end gap-2">
                                        <small className="text-danger">
                                            Lejár: {formatToLocalDisplay(challenge.expiresAt, false)}
                                        </small>
                                        {challenge.isMyTurn && (
                                            <Button
                                                aria-label={`Játék! ${iAmChallenger ? challenge.opponentName : challenge.challengerName} ellen, ${challenge.lessonTitle || 'Kihívásfeladat'}`}
                                                variant="warning"
                                                className="fw-bold px-4"
                                                onClick={() => handlePlayChallenge(challenge)}
                                            >
                                                Játék! <UiIcon name="play" />
                                            </Button>
                                        )}
                                    </div>
                                </Card.Body>
                            </Card>
                        </Col>
                    );
                })}
            </Row>
            <ListNavigation list={list} label="Aktív kihívások" />
        </div>
    );
};

export default ActiveChallenges;
