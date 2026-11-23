import UiIcon from '../components/UiIcon';
import useCursorList from '../hooks/useCursorList';
import ProfileLink from '../components/profile/ProfileLink';
import ListNavigation from '../components/ListNavigation';
import ListToolbar from '../components/ListToolbar';
/**
 * @file AssignmentSubmissions.jsx
 * @description Teacher dashboard view for evaluating and grading student submissions.
 * Displays aggregate performance stats, individual sessions, and an interactive grading modal.
 */

import React, { useState, useEffect, useRef } from 'react';
import { useParams, useNavigate, useLocation } from 'react-router-dom';
import {
    Container,
    Card,
    Button,
    Badge,
    Table,
    Modal,
    Form,
    Spinner,
    Row,
    Col,
    Alert,
    Dropdown,
} from 'react-bootstrap';
import { assignmentApi } from '../services/assignmentApi';
import { formatToLocalDisplay, parseServerDate } from '../utils/dateUtils';
import ExercisePreviewCard from '../components/ExercisePreviewCard';
import LanguageText from '../components/LanguageText';
import LearningFeedback from '../components/LearningFeedback';

const publicationModes = [
    {
        mode: 'ALL',
        label: 'Összes eredmény',
        description: 'A mentett tanári értékelések és az átnézésre váró beadások gépi eredményei kerülnek ki.',
    },
    {
        mode: 'SAVED',
        label: 'Csak a mentett értékelések',
        description: 'A mentett tanári értékelések kerülnek ki. Az átnézésre váró beadások később is közzétehetők.',
    },
    {
        mode: 'AUTOMATIC',
        label: 'Csak a gépi eredmények',
        description:
            'Az átnézésre váró beadások gépi eredményei kerülnek ki. A mentett értékeléseket külön közzéteheted.',
    },
];

/**
 * @component
 * @returns {React.ReactElement} The submission overview and grading interface.
 */
const AssignmentSubmissions = () => {
    const { id: assignmentId } = useParams();
    const navigate = useNavigate();
    const location = useLocation();

    const assignmentTitle = location.state?.assignmentTitle || 'Feladat';
    const classroomName = location.state?.classroomName || 'Osztályterem';
    const timeLimitMinutes = location.state?.timeLimitMinutes || null;

    const [query, setQuery] = useState('');
    const [direction, setDirection] = useState('DESC');
    const list = useCursorList(
        (params, signal) => assignmentApi.getAssignmentSessions(assignmentId, params, signal),
        { q: query, direction },
        assignmentId
    );
    const { visibleItems: sessions, setItems: setSessions, isLoading } = list;
    const [summary, setSummary] = useState(null);
    const [summaryError, setSummaryError] = useState('');

    // Grading modal states
    const [selectedSession, setSelectedSession] = useState(null);
    const [isGradingModalOpen, setIsGradingModalOpen] = useState(false);
    const [gradeForm, setGradeForm] = useState({ teacherScore: '', teacherComment: '', scoreChangeReason: '' });
    const [isSubmitting, setIsSubmitting] = useState(false);
    const [expandedPreviewIndex, setExpandedPreviewIndex] = useState(null);
    const [gradeError, setGradeError] = useState('');
    const [gradeConflict, setGradeConflict] = useState(false);
    const [isReloadingGrade, setIsReloadingGrade] = useState(false);
    const [latestGrade, setLatestGrade] = useState(null);
    const gradingView = useRef(0);
    const [feedback, setFeedback] = useState(null);
    const [publication, setPublication] = useState(null);
    const [isPublishing, setIsPublishing] = useState(false);
    const [publicationError, setPublicationError] = useState('');
    const publicationCounts = {
        ALL: (summary?.saved ?? 0) + (summary?.automatic ?? 0),
        SAVED: summary?.saved ?? 0,
        AUTOMATIC: summary?.automatic ?? 0,
    };

    /**
     * Calculates if the student's submission is late, and if it is, by how much
     */
    const getLateInfo = session => {
        if (!session?.startedAt || !session?.finishedAt) return null;

        const startDate = parseServerDate(session.startedAt);
        const endDate = parseServerDate(session.finishedAt);
        if (!startDate || !endDate) return '-';
        const start = startDate.getTime();
        const end = endDate.getTime();

        const deadline = Object.hasOwn(session, 'submissionDeadline')
            ? parseServerDate(session.submissionDeadline)?.getTime()
            : timeLimitMinutes
              ? start + timeLimitMinutes * 60000
              : null;
        if (deadline == null) return null;
        const overMs = end - deadline;

        // 5 másodperc kegyelmi idő hálózati késés miatt
        if (overMs > 5000) {
            const overS = Math.floor(overMs / 1000);
            const overM = Math.floor(overS / 60);
            const remS = overS % 60;
            return `${overM}p ${remS}mp`;
        }
        return null;
    };

    /**
     * Toggles the inline preview box for a specific question's details.
     */
    const togglePreview = index => {
        setExpandedPreviewIndex(prev => (prev === index ? null : index));
    };

    /**
     * Fetches all completed sessions for the selected assignment.
     */
    useEffect(() => {
        let active = true;
        assignmentApi
            .getSubmissionSummary(assignmentId)
            .then(response => {
                if (active) {
                    setSummary(response.data);
                    setSummaryError('');
                }
            })
            .catch(() => {
                if (active) setSummaryError('Az összesítés nem tölthető be.');
            });
        return () => {
            active = false;
        };
    }, [assignmentId, list.items]);

    /**
     * Prepares and opens the grading modal with the selected session's data.
     */
    const openGradingModal = async summary => {
        const view = ++gradingView.current;
        let session;
        try {
            const response = await assignmentApi.getPublishedSession(summary.sessionId);
            if (view !== gradingView.current) return;
            session = response.data;
        } catch {
            if (view === gradingView.current)
                setFeedback({ type: 'danger', msg: 'A beadás nem tölthető be. Próbáld újra!' });
            return;
        }
        gradingView.current += 1;
        setSelectedSession(session);
        setGradeForm({
            teacherScore: session.teacherScore ?? session.finalScore,
            teacherComment: session.teacherComment || '',
            scoreChangeReason: '',
        });
        setGradeError('');
        setGradeConflict(false);
        setLatestGrade(null);
        setIsReloadingGrade(false);
        setExpandedPreviewIndex(null);
        setIsGradingModalOpen(true);
    };

    const closeGradingModal = () => {
        if (isSubmitting) return;
        gradingView.current += 1;
        setIsGradingModalOpen(false);
    };
    const reloadLatestGrade = async () => {
        if (isReloadingGrade || isSubmitting) return;
        const view = gradingView.current;
        setIsReloadingGrade(true);
        try {
            const response = await assignmentApi.getPublishedSession(selectedSession.sessionId);
            if (view !== gradingView.current) return;
            const current = response.data;
            if (!current) {
                setGradeError('A beadás már nem található. Frissítsd a listát.');
                return;
            }
            setSessions(previous =>
                previous.map(session => (session.sessionId === current.sessionId ? current : session))
            );
            setSelectedSession(current);
            setLatestGrade(current);
            setGradeConflict(false);
            setGradeError('');
        } catch {
            if (view === gradingView.current)
                setGradeError('A legfrissebb értékelés betöltése nem sikerült. A saját módosításaid megmaradtak.');
        } finally {
            if (view === gradingView.current) setIsReloadingGrade(false);
        }
    };

    /**
     * Submits the teacher's manual evaluation.
     */
    const scoreChanged =
        selectedSession &&
        gradeForm.teacherScore !== '' &&
        Number(gradeForm.teacherScore) !== (selectedSession.teacherScore ?? selectedSession.finalScore);

    const handleGradeSubmit = async e => {
        e.preventDefault();
        if (isSubmitting || isReloadingGrade || gradeConflict) return;
        const score = Number(gradeForm.teacherScore);
        if (gradeForm.teacherScore === '' || !Number.isInteger(score) || score < 0 || score > 100) {
            setGradeError('A végső pontszám 0 és 100 közötti egész szám legyen!');
            return;
        }
        if (gradeForm.teacherComment.length > 4000) {
            setGradeError('A megjegyzés legfeljebb 4000 karakter lehet.');
            return;
        }
        if (scoreChanged && !gradeForm.scoreChangeReason) {
            setGradeError('A pontszám módosításához válassz indoklást.');
            return;
        }
        setIsSubmitting(true);
        setGradeError('');

        try {
            const response = await assignmentApi.gradeSession(selectedSession.sessionId, {
                teacherScore: score,
                teacherComment: gradeForm.teacherComment,
                ...(scoreChanged ? { scoreChangeReason: gradeForm.scoreChangeReason } : {}),
                revision: selectedSession.gradingRevision ?? 0,
            });
            setSessions(previous =>
                previous.map(session =>
                    session.sessionId === selectedSession.sessionId
                        ? {
                              ...session,
                              teacherScore: score,
                              teacherComment: gradeForm.teacherComment,
                              gradeSaved: true,
                              gradingRevision:
                                  response.data?.gradingRevision ?? (selectedSession.gradingRevision ?? 0) + 1,
                          }
                        : session
                )
            );
            setFeedback({ type: 'success', msg: `Az értékelés mentve: ${selectedSession.studentName}.` });
            setIsGradingModalOpen(false);
        } catch (error) {
            if (error.response?.status === 409) setGradeConflict(true);
            setGradeError(
                error.response?.data?.message ||
                    'Nem sikerült elmenteni az értékelést. A pontszám és a megjegyzés megmaradt; próbáld újra!'
            );
        } finally {
            setIsSubmitting(false);
        }
    };

    const handlePublish = async () => {
        if (!publication || isPublishing) return;
        setIsPublishing(true);
        setPublicationError('');
        try {
            const { data } = await assignmentApi.publishGrades(assignmentId, publication.mode);
            setPublication(null);
            setFeedback({
                type: data.published ? 'success' : 'info',
                msg: data.published
                    ? `${data.published} eredmény közzétéve.`
                    : 'Jelenleg nincs közzétehető eredmény ebben a csoportban.',
            });
            setSummary(null);
            list.reload();
        } catch (error) {
            setPublicationError(
                error.response?.data?.message || 'A közzétételt nem sikerült visszaigazolni. Próbáld újra!'
            );
        } finally {
            setIsPublishing(false);
        }
    };

    const hardest = summary?.hardest || (summary?.total ? 'Mindenki hibátlan!' : 'Nincs elég adat');

    if (isLoading) {
        return (
            <Container
                role="status"
                className="d-flex justify-content-center align-items-center"
                style={{ height: '50vh' }}
            >
                <Spinner animation="border" variant="info" aria-hidden="true" /> Beadott munkák betöltése…
            </Container>
        );
    }

    return (
        <Container className="py-4 text-light animate-fade-in">
            <div className="mb-4">
                <Button variant="outline-secondary" size="sm" onClick={() => navigate(-1)} className="mb-2">
                    ← Vissza az osztályterembe
                </Button>
                <p className="h4 text-secondary">{classroomName}</p>
                <h1 className="h2 fw-bold m-0 app-accent-text">Beadott munkák: {assignmentTitle}</h1>
            </div>
            <LearningFeedback feedback={feedback} onDismiss={() => setFeedback(null)} />

            <ListToolbar
                list={list}
                label="Beadások"
                query={query}
                setQuery={setQuery}
                direction={direction}
                setDirection={setDirection}
                disabled={isGradingModalOpen}
            />
            {summaryError && <Alert variant="warning">{summaryError}</Alert>}
            <Row className="mb-4 g-3">
                <Col md={4}>
                    <div className="p-3 bg-dark border border-secondary rounded text-center shadow-sm h-100 d-flex flex-column justify-content-center">
                        <div className="small text-secondary mb-1">Beadási arány</div>
                        <div className="fs-4 fw-bold text-light">{summary?.total ?? '–'} db</div>
                    </div>
                </Col>
                <Col md={4}>
                    <div className="p-3 bg-dark border border-info rounded text-center shadow-sm h-100 d-flex flex-column justify-content-center">
                        <div className="small text-secondary mb-1">Teszt Átlagpontszám</div>
                        <div className="fs-4 fw-bold app-accent-text">{summary?.average ?? '–'}%</div>
                    </div>
                </Col>
                <Col md={4}>
                    <div className="p-3 bg-dark border border-warning rounded text-center shadow-sm h-100 d-flex flex-column justify-content-center">
                        <div className="small text-secondary mb-1">Legnehezebb kérdés</div>
                        {typeof hardest === 'string' ? (
                            <div className="fw-bold text-success">{hardest}</div>
                        ) : (
                            <>
                                <div className="small fw-bold text-warning px-2">{hardest.question}</div>
                                <div className="text-muted small mt-1">({hardest.count} rontott válasz)</div>
                            </>
                        )}
                    </div>
                </Col>
            </Row>

            <Dropdown className="mb-3">
                <Dropdown.Toggle
                    variant="success"
                    disabled={!publicationCounts.ALL || list.pending || Boolean(summaryError)}
                >
                    Eredmények közzététele
                </Dropdown.Toggle>
                <Dropdown.Menu>
                    {publicationModes.map(option => (
                        <Dropdown.Item
                            as="button"
                            key={option.mode}
                            disabled={!publicationCounts[option.mode]}
                            onClick={() => {
                                setPublicationError('');
                                setPublication(option);
                            }}
                        >
                            {option.label} ({publicationCounts[option.mode]})
                        </Dropdown.Item>
                    ))}
                </Dropdown.Menu>
            </Dropdown>

            <Card className="bg-dark text-light border-secondary shadow-lg">
                <Card.Body className="p-0">
                    <div
                        className="table-responsive"
                        role="region"
                        tabIndex={0}
                        aria-label="Beadások, görgethető táblázat"
                    >
                        <Table hover variant="dark" className="submission-table m-0">
                            <caption className="visually-hidden">Beadások, pontszámok és értékelési műveletek</caption>
                            <thead className="border-secondary">
                                <tr>
                                    <th scope="col">Diák Neve</th>
                                    <th scope="col">Beküldve</th>
                                    <th scope="col" className="text-center">
                                        Automata Pont
                                    </th>
                                    <th scope="col" className="text-center">
                                        Tanári Pont
                                    </th>
                                    <th scope="col" className="text-center">
                                        Státusz
                                    </th>
                                    <th scope="col" className="text-end">
                                        Művelet
                                    </th>
                                </tr>
                            </thead>
                            <tbody>
                                {sessions.length === 0 ? (
                                    <tr>
                                        <td colSpan="6" className="text-center py-4 text-light">
                                            {list.pending ? 'Betöltés…' : 'Nincs megjeleníthető beadás.'}
                                        </td>
                                    </tr>
                                ) : (
                                    sessions.map(session => {
                                        const lateString = getLateInfo(session);
                                        const canModifyGrade = session.graded || session.gradeSaved;
                                        const gradeAction = canModifyGrade ? 'Módosítás' : 'Értékelés';

                                        return (
                                            <tr key={session.sessionId} className="align-middle">
                                                <th scope="row" className="fw-normal">
                                                    <ProfileLink
                                                        userId={session.studentId}
                                                        name={session.studentName}
                                                        picture={session.studentPictureUrl}
                                                    />
                                                    <div className="small text-secondary">{session.studentEmail}</div>
                                                </th>
                                                <td>
                                                    <div>{formatToLocalDisplay(session.finishedAt)}</div>
                                                    {lateString && (
                                                        <Badge
                                                            bg="danger"
                                                            className="mt-1 shadow-sm d-block"
                                                            title={`Az eredeti korlát ${timeLimitMinutes} perc volt.`}
                                                        >
                                                            <UiIcon name="clockTimer" /> +{lateString} késés
                                                        </Badge>
                                                    )}
                                                </td>
                                                <td className="text-center">
                                                    <Badge bg="secondary" className="fs-6">
                                                        {session.finalScore}%
                                                    </Badge>
                                                </td>
                                                <td className="text-center">
                                                    {session.teacherScore !== null ? (
                                                        <Badge
                                                            bg={session.teacherScore >= 50 ? 'success' : 'danger'}
                                                            className="fs-6"
                                                        >
                                                            {session.teacherScore}%
                                                        </Badge>
                                                    ) : (
                                                        <span className="text-light">-</span>
                                                    )}
                                                </td>
                                                <td className="text-center">
                                                    {session.gradeSaved ? (
                                                        <Badge bg="success">
                                                            {session.graded ? 'Módosítás mentve' : 'Értékelés mentve'}
                                                        </Badge>
                                                    ) : session.graded ? (
                                                        <Badge bg="info">Publikálva</Badge>
                                                    ) : (
                                                        <Badge bg="warning" text="dark">
                                                            Átnézésre vár
                                                        </Badge>
                                                    )}
                                                </td>
                                                <td className="text-end">
                                                    <Button
                                                        aria-label={`${gradeAction}: ${session.studentName}, ${formatToLocalDisplay(session.finishedAt)}`}
                                                        variant={canModifyGrade ? 'outline-info' : 'primary'}
                                                        size="sm"
                                                        disabled={list.pending}
                                                        onClick={() => openGradingModal(session)}
                                                    >
                                                        {gradeAction}
                                                    </Button>
                                                </td>
                                            </tr>
                                        );
                                    })
                                )}
                            </tbody>
                        </Table>
                    </div>
                </Card.Body>
            </Card>

            <ListNavigation list={list} label="Beadások" disabled={isGradingModalOpen} />
            <Modal
                show={Boolean(publication)}
                onHide={() => {
                    if (!isPublishing) setPublication(null);
                }}
                aria-labelledby="grade-publication-title"
                centered
                contentClassName="bg-dark text-light border-secondary"
            >
                <Modal.Header closeButton={!isPublishing} closeLabel="Közzététel bezárása">
                    <Modal.Title as="h2" id="grade-publication-title">
                        {publication?.label}
                    </Modal.Title>
                </Modal.Header>
                <Modal.Body>
                    <LearningFeedback error={publicationError} />
                    <p>{publication?.description}</p>
                    <p className="mb-0">
                        Közzétehető eredmények a legutóbbi összesítés szerint: {publicationCounts[publication?.mode]}.
                    </p>
                </Modal.Body>
                <Modal.Footer>
                    <Button variant="outline-secondary" disabled={isPublishing} onClick={() => setPublication(null)}>
                        Mégse
                    </Button>
                    <Button variant="success" disabled={isPublishing} onClick={handlePublish}>
                        {isPublishing && <Spinner size="sm" aria-hidden="true" className="me-2" />}Közzététel
                    </Button>
                </Modal.Footer>
            </Modal>
            {/* GRADING MODAL */}
            <Modal
                show={isGradingModalOpen}
                onHide={closeGradingModal}
                aria-labelledby="grading-modal-title"
                size="lg"
                centered
                contentClassName="bg-dark text-light border-secondary"
            >
                <Modal.Header closeButton closeLabel="Értékelés bezárása" className="border-secondary">
                    <Modal.Title as="h2" id="grading-modal-title" className="fw-bold app-accent-text">
                        Dolgozat Értékelése: {selectedSession?.studentName}
                    </Modal.Title>
                </Modal.Header>
                <Form onSubmit={handleGradeSubmit}>
                    <Modal.Body style={{ maxHeight: '60vh', overflowY: 'auto' }} className="custom-scrollbar">
                        <LearningFeedback error={gradeError} />
                        {(gradeConflict || latestGrade || isReloadingGrade) && (
                            <div className="mb-3">
                                <Button
                                    variant="outline-info"
                                    onClick={reloadLatestGrade}
                                    aria-busy={isReloadingGrade}
                                    aria-disabled={isReloadingGrade || isSubmitting}
                                >
                                    Legfrissebb értékelés betöltése
                                </Button>
                                {latestGrade && (
                                    <section className="border rounded p-3 mt-2" aria-label="Legfrissebb értékelés">
                                        <p role="status">
                                            A legfrissebb értékelést betöltöttük. A saját mezőid megmaradtak, így
                                            összevetés után mentheted a módosításaidat.
                                        </p>
                                        <p>Legutóbbi pontszám: {latestGrade.teacherScore ?? latestGrade.finalScore}%</p>
                                        <p style={{ whiteSpace: 'pre-wrap' }}>
                                            {latestGrade.teacherComment || 'Nincs tanári megjegyzés.'}
                                        </p>
                                    </section>
                                )}
                            </div>
                        )}

                        {/* HATALMAS PIROS FIGYELMEZTETÉS A KÉSÉSRŐL A MODALBAN */}
                        {selectedSession && getLateInfo(selectedSession) && (
                            <Alert
                                role="note"
                                variant="danger"
                                className="d-flex align-items-center mb-4 shadow-sm border-danger"
                            >
                                <UiIcon name="warning" className="fs-2 me-3" />
                                <div>
                                    <h5 className="fw-bold alert-heading mb-1">Időtúllépés történt!</h5>
                                    <div>
                                        A diák <strong>+{getLateInfo(selectedSession)}</strong> késéssel adta be a
                                        munkát a rá érvényes beadási időponthoz képest. Ezt vedd figyelembe a
                                        pontozásnál!
                                    </div>
                                </div>
                            </Alert>
                        )}

                        <div className="mb-4">
                            <h3 className="h6 fw-bold text-secondary mb-3 border-bottom border-secondary pb-2">
                                A diák válaszai:
                            </h3>
                            {!selectedSession?.answers || selectedSession.answers.length === 0 ? (
                                <div className="text-light small">Nincsenek elérhető válaszadatok.</div>
                            ) : (
                                <ul className="list-unstyled">
                                    {selectedSession.answers.map((ans, index) => (
                                        <li
                                            key={index}
                                            className="mb-3 p-3 bg-black bg-opacity-25 rounded border border-secondary shadow-sm"
                                        >
                                            <div className="app-accent-text fw-bold mb-2 pb-2 border-bottom border-secondary d-flex flex-wrap gap-2 justify-content-between align-items-center">
                                                <div>
                                                    {index + 1}{'. Kérdés: '}
                                                    <span className="text-light fw-normal">
                                                        <LanguageText
                                                            text={ans.question}
                                                            lang={ans.exercise?.content?.questionLang || 'hu'}
                                                            parts={ans.exercise?.content?.questionParts}
                                                        />
                                                    </span>
                                                </div>

                                                {ans.exercise && (
                                                    <Button
                                                        aria-label={`előnézet: ${index + 1}. kérdés`}
                                                        aria-expanded={expandedPreviewIndex === index}
                                                        aria-controls={`grading-preview-${index}`}
                                                        variant="link"
                                                        size="sm"
                                                        className="app-accent-text p-0 text-decoration-none"
                                                        onClick={() => togglePreview(index)}
                                                    >
                                                        előnézet
                                                        <UiIcon name="eye" />
                                                    </Button>
                                                )}
                                            </div>

                                            {ans.exercise && (
                                                <div
                                                    id={`grading-preview-${index}`}
                                                    hidden={expandedPreviewIndex !== index}
                                                    className="mt-2 mb-3"
                                                >
                                                    {expandedPreviewIndex === index && (
                                                        <ExercisePreviewCard
                                                            exercise={ans.exercise}
                                                            serverCorrectAnswer={ans.serverCorrectAnswer}
                                                        />
                                                    )}
                                                </div>
                                            )}

                                            <div className="d-flex justify-content-between align-items-center mt-2 flex-wrap gap-2">
                                                <div>
                                                    <span className="text-secondary fw-bold">Diák válasza: </span>
                                                    <span
                                                        lang={ans.exercise?.content?.answerLang}
                                                        className="ms-1 text-light"
                                                    >
                                                        {ans.exercise?.type === 'IMAGE_SELECT' && ans.studentAnswer
                                                            ? `${ans.studentAnswer}. kép`
                                                            : typeof ans.studentAnswer === 'object'
                                                              ? JSON.stringify(ans.studentAnswer)
                                                              : ans.studentAnswer}
                                                    </span>
                                                </div>
                                                <div className="d-flex flex-wrap gap-2">
                                                    {ans.correct ? (
                                                        <Badge bg="success" className="px-2 py-1">
                                                            Helyes
                                                        </Badge>
                                                    ) : (
                                                        <Badge bg="danger" className="px-2 py-1">
                                                            Hibás
                                                        </Badge>
                                                    )}
                                                    {ans.retried && (
                                                        <Badge bg="warning" text="dark" className="px-2 py-1">
                                                            Második eséllyel javítva
                                                        </Badge>
                                                    )}
                                                </div>
                                            </div>
                                        </li>
                                    ))}
                                </ul>
                            )}
                        </div>

                        {/* GRADING FORM */}
                        <div className="bg-darker p-3 rounded border border-secondary">
                            <Form.Group className="mb-3" controlId="teacher-final-score">
                                <Form.Label className="app-accent-text fw-bold">Végső Pontszám (%)</Form.Label>
                                <div className="d-flex flex-wrap align-items-center gap-3">
                                    <Form.Control
                                        type="number"
                                        min="0"
                                        max="100"
                                        className="bg-dark text-light border-info grading-score-input"
                                        value={gradeForm.teacherScore}
                                        readOnly={isSubmitting}
                                        onChange={e => setGradeForm({ ...gradeForm, teacherScore: e.target.value })}
                                        required
                                    />
                                    <span className="text-secondary small">
                                        (Eredeti automata pont: {selectedSession?.finalScore}%)
                                    </span>
                                </div>
                            </Form.Group>
                            {scoreChanged && (
                                <Form.Group className="mb-3" controlId="teacher-score-change-reason">
                                    <Form.Label>A pontszám módosításának indoka</Form.Label>
                                    <Form.Select
                                        required
                                        disabled={isSubmitting}
                                        value={gradeForm.scoreChangeReason}
                                        onChange={event =>
                                            setGradeForm({ ...gradeForm, scoreChangeReason: event.target.value })
                                        }
                                    >
                                        <option value="">Válassz indokot</option>
                                        <option value="MANUAL_REVIEW">Kézi értékelés</option>
                                        <option value="ACCEPTED_ALTERNATIVE">Alternatív válasz elfogadása</option>
                                        <option value="SCORING_ERROR">Pontozási hiba javítása</option>
                                        <option value="ADMINISTRATIVE_CORRECTION">Adminisztratív javítás</option>
                                    </Form.Select>
                                </Form.Group>
                            )}
                            <Form.Group controlId="teacher-comment">
                                <Form.Label className="app-accent-text fw-bold">
                                    Tanári Megjegyzés (Opcionális)
                                </Form.Label>
                                <Form.Control
                                    as="textarea"
                                    rows={3}
                                    maxLength={4000}
                                    aria-describedby="teacher-comment-help"
                                    className="bg-dark text-light border-secondary"
                                    placeholder="Ide írhatsz szöveges visszajelzést a diáknak..."
                                    value={gradeForm.teacherComment}
                                    readOnly={isSubmitting}
                                    onChange={e => setGradeForm({ ...gradeForm, teacherComment: e.target.value })}
                                />
                                <Form.Text id="teacher-comment-help">Legfeljebb 4000 karakter.</Form.Text>
                            </Form.Group>
                        </div>
                    </Modal.Body>
                    <Modal.Footer className="border-secondary">
                        <Button variant="outline-secondary" onClick={closeGradingModal} disabled={isSubmitting}>
                            Mégse
                        </Button>
                        <Button
                            variant="success"
                            type="submit"
                            className="fw-bold px-4"
                            aria-disabled={isSubmitting || isReloadingGrade || gradeConflict}
                            aria-busy={isSubmitting}
                        >
                            {isSubmitting && <Spinner size="sm" aria-hidden="true" className="me-2" />}Értékelés mentése
                        </Button>
                    </Modal.Footer>
                </Form>
            </Modal>
        </Container>
    );
};

export default AssignmentSubmissions;
