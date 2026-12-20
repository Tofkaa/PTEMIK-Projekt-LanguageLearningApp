import UiIcon from './UiIcon';
import ProfileLink from './profile/ProfileLink';
import { safeError } from '../utils/safeError';
import InvitationShare from './InvitationShare';
import React, { useState, useEffect, useCallback, useRef } from 'react';
import { useParams, useNavigate, useLocation } from 'react-router-dom';
import { Container, Tab, Tabs, Card, Button, Badge, Row, Col, ListGroup } from 'react-bootstrap';
import { classroomApi } from '../services/classroomApi';
import { assignmentApi } from '../services/assignmentApi';
import { useNotifications } from '../context/NotificationContext';
import { parseServerDate, formatToLocalDisplay } from '../utils/dateUtils';
import { useCurrentTime } from '../hooks/useCurrentTime';
import { useAuth } from '../context/AuthContext';
import { getUnseenIds, markAsViewed } from '../utils/viewedStore';
import AssignmentTimingModal from './AssignmentTimingModal';
import LearningFeedback from './LearningFeedback';
import TimedSuccessFeedback from './TimedSuccessFeedback';
import ConfirmActionDialog from './ConfirmActionDialog';
import ClassroomStatistics from './ClassroomStatistics';
import AssignmentBuilder from './AssignmentBuilder';

/**
 * Dashboard component for teachers to manage a specific classroom.
 * Provides functionalities to monitor student progress, grade submissions,
 * manage members, and create dynamic/fixed assignments.
 *
 * @component
 */
const TeacherClassroomDetail = ({ classroom }) => {
    const { id: classroomId } = useParams();
    const navigate = useNavigate();
    const location = useLocation();

    const classroomName = classroom?.name || location.state?.className || 'Osztályterem Kezelése';
    const classroomCourseId = classroom?.courseId || location.state?.courseId;

    // State definitions
    const [pendingMembers, setPendingMembers] = useState([]);
    const [acceptedMembers, setAcceptedMembers] = useState([]);
    const [memberBusy, setMemberBusy] = useState(false);
    const [memberError, setMemberError] = useState('');
    const [memberFeedback, setMemberFeedback] = useState(null);
    const memberHeadingRef = useRef(null);
    const memberFeedbackSequence = useRef(0);
    const restoreMemberFocus = useRef(false);
    useEffect(() => {
        if (restoreMemberFocus.current) {
            if (document.activeElement === document.body) memberHeadingRef.current?.focus();
            restoreMemberFocus.current = false;
        }
    }, [pendingMembers, acceptedMembers]);
    const [assignments, setAssignments] = useState([]);
    const [timingAssignment, setTimingAssignment] = useState(null);
    const [confirmation, setConfirmation] = useState(null);
    const [stats, setStats] = useState(null);
    const [advancedStats, setAdvancedStats] = useState(null);

    const { user } = useAuth();
    const [activeMainTab, setActiveMainTab] = useState('assignments');

    const { notifications, summaryRevision = 0 } = useNotifications();

    const currentTime = useCurrentTime();

    const [isLoading, setIsLoading] = useState(true);

    /**
     * Fetches core classroom data including members, assignments, and statistics.
     */
    const fetchDashboardData = useCallback(
        async (silent = false) => {
            if (!silent) setIsLoading(true);
            try {
                const [pendingRes, acceptedRes, assignmentsRes] = await Promise.all([
                    classroomApi.getMembers(classroomId, 'PENDING'),
                    classroomApi.getMembers(classroomId, 'ACCEPTED'),
                    assignmentApi.getClassroomAssignments(classroomId),
                ]);
                setPendingMembers(pendingRes.data);
                setAcceptedMembers(acceptedRes.data);
                setAssignments(assignmentsRes.data);

                const statsRes = await assignmentApi.getClassroomStatistics(classroomId);
                setStats(statsRes.data);

                const advStatsRes = await assignmentApi.getAdvancedClassroomStatistics(classroomId);
                setAdvancedStats(advStatsRes.data);
            } catch (error) {
                console.error('Hiba az adatok lekérésekor:', safeError(error));
            } finally {
                if (!silent) setIsLoading(false);
            }
        },
        [classroomId]
    );

    const classroomPendingIds = (notifications?.teacherPendingJoinRequestIds || []).filter(id =>
        id.startsWith(`${classroomId}:`)
    );
    const classroomUngradedIds = (notifications?.teacherUngradedSubmissionIds || []).filter(id =>
        id.startsWith(`${classroomId}:`)
    );

    const unseenPendingList = getUnseenIds('viewedTeacherPending', user?.userId, classroomPendingIds);
    const unseenUngradedList = getUnseenIds('viewedTeacherUngraded', user?.userId, classroomUngradedIds);

    // JAVÍTVA: Valódi DTO mezőnevek figyelése
    const pingTrigger = JSON.stringify([classroomPendingIds, classroomUngradedIds, summaryRevision]);

    useEffect(() => {
        fetchDashboardData(false);
    }, [fetchDashboardData]);

    useEffect(() => {
        if (!isLoading) {
            fetchDashboardData(true);
        }
        // eslint-disable-next-line react-hooks/exhaustive-deps
    }, [pingTrigger]);

    // Ha a tanár a "Tagság kezelése" fülön áll, minden érkező kérelmet azonnal olvasottnak jelölünk
    useEffect(() => {
        if (!isLoading && activeMainTab === 'members' && unseenPendingList.length > 0) {
            markAsViewed('viewedTeacherPending', user?.userId, unseenPendingList);
        }
    }, [isLoading, activeMainTab, unseenPendingList, user?.userId]);

    const handleViewSubmissions = assignment => {
        const prefix = `${classroomId}:${assignment.assignmentId}:`.toLowerCase();
        const matchingIds = unseenUngradedList.filter(id => id.toLowerCase().startsWith(prefix));
        markAsViewed('viewedTeacherUngraded', user?.userId, matchingIds);
        navigate(`/assignment/${assignment.assignmentId}/submissions`, {
            state: {
                assignmentTitle: assignment.title,
                classroomName: classroomName,
                timeLimitMinutes: assignment.timeLimitMinutes,
            },
        });
    };

    // --- MEMBER MANAGEMENT ---

    /**
     * Accepts or rejects a pending join request.
     */
    const handleMemberAction = async (studentId, action, origin) => {
        if (memberBusy) return;
        setMemberBusy(true);
        setMemberError('');
        setMemberFeedback(null);
        try {
            if (action === 'remove') await classroomApi.kickMember(classroomId, studentId);
            else await classroomApi.moderateMember(classroomId, studentId, action === 'approve');
            restoreMemberFocus.current = document.activeElement === origin;
            await fetchDashboardData(true);
            setMemberFeedback({ id: ++memberFeedbackSequence.current, text: 'Az osztálytagság módosítása sikerült.' });
        } catch (error) {
            setMemberError(
                error.response?.data?.message || 'Nem sikerült módosítani az osztálytagságot. Próbáld újra!'
            );
            if (action === 'remove') throw error;
        } finally {
            setMemberBusy(false);
        }
    };

    /**
     * Removes an accepted student from the classroom.
     */
    const handleKick = (studentId, origin) =>
        setConfirmation({
            title: 'Tanuló eltávolítása',
            description: 'Eltávolítod a tanulót az osztályteremből?',
            confirmLabel: 'Eltávolítás',
            errorMessage: 'Nem sikerült eltávolítani a tanulót. Próbáld újra!',
            run: () => handleMemberAction(studentId, 'remove', origin),
        });

    const handleDeleteAssignment = assignment =>
        setConfirmation({
            title: 'Feladat törlése',
            description: `Törlöd a(z) „${assignment.title}” feladatot? A feladat és a hozzá tartozó eredmények eltűnnek az osztályteremből.`,
            confirmLabel: 'Feladat törlése',
            errorMessage: 'Nem sikerült törölni a feladatot. Próbáld újra!',
            run: async () => {
                await assignmentApi.deleteAssignment(assignment.assignmentId);
                await fetchDashboardData(true);
            },
        });

    if (isLoading) {
        return (
            <Container className="d-flex justify-content-center align-items-center" style={{ height: '50vh' }}>
                <div className="spinner-border text-primary"></div>
            </Container>
        );
    }

    const activeAssignments = assignments.filter(a => {
        const from = parseServerDate(a.availableFrom);
        const until = parseServerDate(a.availableUntil);
        return (!from || from.getTime() <= currentTime) && (!until || until.getTime() > currentTime);
    });

    const scheduledAssignments = assignments.filter(a => {
        const from = parseServerDate(a.availableFrom);
        return from && from.getTime() > currentTime;
    });

    const expiredAssignments = assignments.filter(a => {
        const until = parseServerDate(a.availableUntil);
        return until && until.getTime() <= currentTime;
    });

    const hasUngradedSubmission = assignmentId => {
        const prefix = `${classroomId}:${assignmentId}:`.toLowerCase();
        return unseenUngradedList.some(id => id.toLowerCase().startsWith(prefix));
    };

    const activeUngradedCount = activeAssignments.filter(a => hasUngradedSubmission(a.assignmentId)).length;
    const scheduledUngradedCount = scheduledAssignments.filter(a => hasUngradedSubmission(a.assignmentId)).length;
    const expiredUngradedCount = expiredAssignments.filter(a => hasUngradedSubmission(a.assignmentId)).length;

    /**
     * Renders an individual assignment card with dynamic badges based on status and metadata.
     *
     * @param {Object} a - The assignment object.
     * @param {string} status - Enum-like string ('active', 'scheduled', 'expired').
     */
    const renderAssignmentCard = (a, status) => (
        <Col md={6} lg={4} key={a.assignmentId}>
            <Card className="classroom-link-card h-100 bg-dark text-light shadow-sm">
                <Card.Body className="d-flex flex-column">
                    <div className="d-flex flex-wrap gap-2 justify-content-between align-items-start mb-2">
                        <Card.Title as="h2" className="h5 fw-bold text-primary m-0">
                            {a.title}
                        </Card.Title>
                        <div>
                            {hasUngradedSubmission(a.assignmentId) && (
                                <Badge bg="danger" className="animate-pulse shadow-sm me-2 border border-light">
                                    ÚJ BEKÜLDÉS
                                </Badge>
                            )}
                            {status === 'scheduled' && (
                                <Badge bg="warning" text="dark" className="me-2">
                                    Ütemezett
                                </Badge>
                            )}
                            {a.test ? <Badge bg="danger">Teszt</Badge> : <Badge bg="success">Gyakorló</Badge>}
                        </div>
                    </div>

                    <Card.Text className="text-secondary mb-3 small flex-grow-1">{a.description}</Card.Text>

                    <div
                        className="mb-3 p-2 bg-black bg-opacity-25 rounded border border-secondary"
                        style={{ fontSize: '0.8rem' }}
                    >
                        <div className="d-flex justify-content-between mb-1">
                            <span className="text-secondary">
                                <UiIcon name="calendar" /> Elérhető:
                            </span>
                            <span className="text-info fw-bold">{formatToLocalDisplay(a.availableFrom)}</span>
                        </div>
                        <div className="d-flex justify-content-between">
                            <span className="text-secondary">
                                <UiIcon name="clock" /> Határidő:
                            </span>
                            <span className={`fw-bold ${status === 'expired' ? 'text-danger' : 'text-warning'}`}>
                                {formatToLocalDisplay(a.availableUntil)}
                            </span>
                        </div>
                    </div>

                    <div className="mt-auto pt-2 border-top border-secondary d-flex flex-wrap gap-2">
                        <Button
                            variant="outline-secondary"
                            size="sm"
                            aria-label={`Egyéni időbeállítások: ${a.title}`}
                            onClick={() => setTimingAssignment(a)}
                        >
                            Egyéni időbeállítások
                        </Button>
                        <Button
                            aria-label={`Eredmények: ${a.title}`}
                            variant="outline-info"
                            size="sm"
                            className="flex-grow-1 fw-bold"
                            onClick={() => handleViewSubmissions(a)}
                        >
                            <UiIcon name="chart" className="me-1" />
                            Eredmények
                        </Button>
                        <Button
                            aria-label={`törlés: ${a.title}`}
                            variant="outline-danger"
                            size="sm"
                            onClick={() => handleDeleteAssignment(a)}
                        >
                            törlés
                            <UiIcon name="trash" />
                        </Button>
                    </div>
                </Card.Body>
            </Card>
        </Col>
    );

    return (
        <Container className="py-4 text-light">
            {confirmation && (
                <ConfirmActionDialog
                    title={confirmation.title}
                    confirmLabel={confirmation.confirmLabel}
                    onConfirm={confirmation.run}
                    onClose={() => setConfirmation(null)}
                    errorMessage={confirmation.errorMessage}
                >
                    {confirmation.description}
                </ConfirmActionDialog>
            )}
            {timingAssignment && (
                <AssignmentTimingModal assignment={timingAssignment} onHide={() => setTimingAssignment(null)} />
            )}
            <div className="d-flex justify-content-between align-items-center mb-4">
                <div>
                    <Button
                        variant="outline-secondary"
                        size="sm"
                        onClick={() => navigate('/classrooms')}
                        className="mb-2"
                    >
                        ← Vissza
                    </Button>
                    <h1 className="h2 fw-bold m-0">{classroomName}</h1>
                </div>
            </div>

            <InvitationShare kind="classroom" classroomId={classroomId} targetName={classroomName} />
            <Tabs
                id="teacher-classroom-tabs"
                aria-label="Osztályterem kezelése"
                activeKey={activeMainTab}
                onSelect={key => setActiveMainTab(key)}
                className="mb-4 custom-dark-tabs"
            >
                <Tab
                    eventKey="assignments"
                    title={
                        <span className="fw-bold">
                            <UiIcon name="list" /> Feladatok & Tesztek
                            {unseenUngradedList.length > 0 && (
                                <Badge bg="danger" pill className="ms-2 animate-pulse">
                                    {unseenUngradedList.length}
                                </Badge>
                            )}
                        </span>
                    }
                >
                    <div className="mb-4 mt-3">
                        <AssignmentBuilder
                            classroomId={classroomId}
                            classroomCourseId={classroomCourseId}
                            acceptedMembers={acceptedMembers}
                            onCreated={fetchDashboardData}
                        />
                    </div>

                    <Tabs
                        id="teacher-assignment-tabs"
                        aria-label="Kiosztott feladatok állapota"
                        defaultActiveKey="active"
                        className="mb-3 border-secondary custom-dark-tabs"
                    >
                        <Tab
                            eventKey="active"
                            title={
                                <span className="fw-bold text-info">
                                    <UiIcon name="flame" /> Aktív ({activeAssignments.length})
                                    {activeUngradedCount > 0 && (
                                        <Badge bg="danger" pill className="ms-2 animate-pulse shadow-sm">
                                            {activeUngradedCount}
                                        </Badge>
                                    )}
                                </span>
                            }
                        >
                            <Row className="g-4 mt-1">
                                {activeAssignments.map(a => renderAssignmentCard(a, 'active'))}
                            </Row>
                        </Tab>

                        <Tab
                            eventKey="scheduled"
                            title={
                                <span className="fw-bold text-warning">
                                    <UiIcon name="calendar" /> Ütemezett ({scheduledAssignments.length})
                                    {scheduledUngradedCount > 0 && (
                                        <Badge bg="danger" pill className="ms-2 animate-pulse shadow-sm">
                                            {scheduledUngradedCount}
                                        </Badge>
                                    )}
                                </span>
                            }
                        >
                            <Row className="g-4 mt-1">
                                {scheduledAssignments.map(a => renderAssignmentCard(a, 'scheduled'))}
                            </Row>
                        </Tab>

                        <Tab
                            eventKey="expired"
                            title={
                                <span className="fw-bold text-secondary">
                                    <UiIcon name="clockTimer" /> Lejárt ({expiredAssignments.length})
                                    {expiredUngradedCount > 0 && (
                                        <Badge bg="danger" pill className="ms-2 animate-pulse shadow-sm">
                                            {expiredUngradedCount}
                                        </Badge>
                                    )}
                                </span>
                            }
                        >
                            <Row className="g-4 mt-1">
                                {expiredAssignments.map(a => renderAssignmentCard(a, 'expired'))}
                            </Row>
                        </Tab>
                    </Tabs>
                </Tab>

                <Tab
                    eventKey="members"
                    title={
                        <span className="fw-bold">
                            <UiIcon name="people" className="me-1" />
                            Tagság kezelése
                            {unseenPendingList.length > 0 && (
                                <Badge bg="danger" pill className="ms-2 animate-pulse">
                                    {unseenPendingList.length}
                                </Badge>
                            )}
                        </span>
                    }
                >
                    <h2 ref={memberHeadingRef} tabIndex={-1} className="h4 mt-3">
                        Tagság kezelése
                    </h2>
                    <LearningFeedback error={memberError} onDismiss={() => setMemberError('')} />
                    <TimedSuccessFeedback
                        message={memberFeedback}
                        focusTarget={memberHeadingRef}
                        onDismiss={() =>
                            setMemberFeedback(current => (current?.id === memberFeedback?.id ? null : current))
                        }
                    />
                    <Row className="g-4 mt-1">
                        <Col md={6}>
                            <Card className="bg-dark border-secondary h-100">
                                <Card.Header className="bg-dark border-secondary d-flex justify-content-between">
                                    <h3 className="h5 m-0 text-warning">Várakozó</h3>
                                    <Badge
                                        bg={pendingMembers.length > 0 ? 'danger' : 'warning'}
                                        text={pendingMembers.length > 0 ? 'light' : 'dark'}
                                        className={pendingMembers.length > 0 ? 'shadow animate-pulse' : ''}
                                    >
                                        {pendingMembers.length}
                                    </Badge>
                                </Card.Header>
                                <ListGroup variant="flush">
                                    {pendingMembers.map(member => (
                                        <ListGroup.Item
                                            key={member.memberId}
                                            className="bg-dark text-light border-secondary d-flex flex-wrap gap-3 justify-content-between"
                                        >
                                            {/* JAVÍTÁS: userTag hozzáadása a várakozókhoz is */}
                                            <div>
                                                <div className="fw-bold">
                                                    <ProfileLink
                                                        userId={member.userId}
                                                        name={member.studentName || member.name}
                                                        tag={member.userTag}
                                                        picture={member.profilePictureUrl}
                                                    />
                                                </div>
                                                <div className="text-secondary small">{member.email}</div>
                                            </div>
                                            <div className="d-flex gap-2">
                                                <Button
                                                    aria-label={`Csatlakozás elfogadása: ${member.studentName || member.name}#${member.userTag}`}
                                                    aria-disabled={memberBusy}
                                                    variant="success"
                                                    size="sm"
                                                    onClick={event =>
                                                        handleMemberAction(
                                                            member.userId,
                                                            'approve',
                                                            event.currentTarget
                                                        )
                                                    }
                                                >
                                                    <span aria-hidden="true">✓</span>
                                                </Button>
                                                <Button
                                                    aria-label={`Csatlakozás elutasítása: ${member.studentName || member.name}#${member.userTag}`}
                                                    aria-disabled={memberBusy}
                                                    variant="outline-danger"
                                                    size="sm"
                                                    onClick={event =>
                                                        handleMemberAction(member.userId, 'reject', event.currentTarget)
                                                    }
                                                >
                                                    <span aria-hidden="true">✕</span>
                                                </Button>
                                            </div>
                                        </ListGroup.Item>
                                    ))}
                                </ListGroup>
                            </Card>
                        </Col>
                        <Col md={6}>
                            <Card className="bg-dark border-secondary h-100">
                                <Card.Header className="bg-dark border-secondary d-flex justify-content-between">
                                    <h3 className="h5 m-0 text-info">Aktív</h3>
                                    <Badge bg="info" text="dark">
                                        {acceptedMembers.length}
                                    </Badge>
                                </Card.Header>
                                <ListGroup variant="flush">
                                    {acceptedMembers.map(member => (
                                        <ListGroup.Item
                                            key={member.memberId}
                                            className="bg-dark text-light border-secondary d-flex flex-wrap gap-3 justify-content-between"
                                        >
                                            <div>
                                                <ProfileLink
                                                    userId={member.userId}
                                                    name={member.studentName || member.name}
                                                    tag={member.userTag}
                                                    picture={member.profilePictureUrl}
                                                />
                                                <div className="text-secondary small">
                                                    Belépett: {formatToLocalDisplay(member.joinedAt, false)}
                                                </div>
                                            </div>
                                            <Button
                                                aria-label={`Kirúgás: ${member.studentName || member.name}#${member.userTag}`}
                                                aria-disabled={memberBusy}
                                                variant="outline-danger"
                                                size="sm"
                                                onClick={event => handleKick(member.userId, event.currentTarget)}
                                            >
                                                Kirúgás
                                            </Button>
                                        </ListGroup.Item>
                                    ))}
                                </ListGroup>
                            </Card>
                        </Col>
                    </Row>
                </Tab>

                <Tab
                    eventKey="statistics"
                    title={
                        <span className="fw-bold">
                            <UiIcon name="chart" className="me-1" />
                            Statisztika & Haladás
                        </span>
                    }
                >
                    <ClassroomStatistics stats={stats} advancedStats={advancedStats} classroomName={classroomName} />
                </Tab>
            </Tabs>
        </Container>
    );
};

export default TeacherClassroomDetail;
