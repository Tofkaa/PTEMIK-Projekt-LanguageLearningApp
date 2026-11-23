import { vocabularyViewedScope } from '../utils/viewedStore';
import GoogleTranslationAttribution from '../components/GoogleTranslationAttribution';
import UiIcon from '../components/UiIcon';
import { useState, useEffect } from 'react';
import { Container, Card, Table, Button, Form, Badge, Row, Col, Alert } from 'react-bootstrap';
import LoadingTableRows from '../components/LoadingTableRows';
import { useNavigate } from 'react-router-dom';
import useCursorList from '../hooks/useCursorList';
import ListNavigation from '../components/ListNavigation';
import api from '../services/api';
import PersonalVocabularyEditor from '../components/PersonalVocabularyEditor';
import { useAuth } from '../context/AuthContext.jsx';
import { useNotifications } from '../context/NotificationContext.jsx';
import { setScopedCounter } from '../utils/viewedStore.js';
import { formatToLocalTimestamp } from '../utils/dateUtils';

const VocabularyHub = () => {
    const navigate = useNavigate();
    const [searchTerm, setSearchTerm] = useState('');
    const [filterLevel, setFilterLevel] = useState('ALL');
    const [dateOrder, setDateOrder] = useState('ASC');
    const [srsLevel, setSrsLevel] = useState('ALL');
    const [orderBy, setOrderBy] = useState('NEXT_PRACTICE');
    const [origin, setOrigin] = useState('ALL');
    const [editor, setEditor] = useState(null);
    const [notice, setNotice] = useState('');
    const [limits, setLimits] = useState(null);
    const [limitsRevision, setLimitsRevision] = useState(0);
    const { user, refreshVocabulary } = useAuth();
    const scope = JSON.stringify([
        user?.userId,
        user?.activeCourseCode,
        user?.activeCourseId,
        user?.activeCourseRevision,
    ]);
    const list = useCursorList(
        (params, signal) => api.get('/vocabulary/hub', { params, signal }),
        {
            courseId: user?.activeCourseId,
            q: searchTerm,
            state: filterLevel,
            direction: dateOrder,
            origin,
            srsLevel,
            orderBy,
        },
        scope
    );
    const { items: vocabulary, isLoading, error } = list;
    const { notifications, refreshNotifications } = useNotifications();
    useEffect(() => {
        let active = true;
        let request = 0;
        const refreshLimits = () => {
            if (!user?.userId) return;
            const currentRequest = ++request;
            api.get('/vocabulary/limits')
                .then(response => {
                    if (active && currentRequest === request) setLimits({ scope, data: response.data });
                })
                .catch(() => {
                    if (active && currentRequest === request) setLimits(null);
                });
        };
        const onVisible = () => {
            if (document.visibilityState === 'visible') refreshLimits();
        };
        refreshLimits();
        window.addEventListener('focus', refreshLimits);
        document.addEventListener('visibilitychange', onVisible);
        return () => {
            active = false;
            window.removeEventListener('focus', refreshLimits);
            document.removeEventListener('visibilitychange', onVisible);
        };
    }, [scope, user?.userId, limitsRevision]);
    const currentLimits = limits?.scope === scope ? limits.data : null;

    useEffect(() => {
        if (user?.userId && notifications?.dueVocabularyCount != null) {
            if (isLoading || error || notifications.vocabularyCourseId !== user.activeCourseId) return;
            setScopedCounter('seenDueVocabCount', vocabularyViewedScope(user), notifications.dueVocabularyCount);
        }
    }, [user, notifications?.dueVocabularyCount, notifications.vocabularyCourseId, isLoading, error]);

    const getSrsBadgeVariant = level => {
        if (level === 0) return 'danger';
        if (level <= 2) return 'warning';
        if (level <= 5) return 'info';
        return 'success'; // 6 = mesteri
    };

    const visibleVocabulary = list.previousItems ?? vocabulary;

    return (
        <Container className="vocabulary-hub-page py-5 text-light">
            {error && (
                <Alert variant="danger">Nem sikerült betölteni a szótárat. Próbáld újra az oldal betöltését.</Alert>
            )}
            {notice && (
                <Alert variant="info" role="status" dismissible onClose={() => setNotice('')}>
                    {notice}
                </Alert>
            )}
            {editor?.scope === scope && (
                <PersonalVocabularyEditor
                    key={scope + (editor.card?.vocabularyId || 'new')}
                    courseId={user?.activeCourseId}
                    card={editor.card}
                    notice={editor.notice}
                    onClose={() => {
                        setEditor(null);
                        list.reload();
                    }}
                    onSaved={(message, existing) => {
                        setEditor(existing ? { scope, card: existing, notice: message } : null);
                        setNotice(message);
                        void refreshVocabulary?.();
                        void refreshNotifications?.();
                        list.reload();
                        setLimitsRevision(value => value + 1);
                    }}
                />
            )}
            {/* Header & Practice Triggers */}
            <div className="d-flex justify-content-between align-items-center mb-4 flex-wrap gap-3">
                <div>
                    <h1 className="h2 fw-bold mb-1">
                        <UiIcon name="book" /> Szótár Hub & Tudástár
                    </h1>
                    <p className="text-light opacity-75 mb-0">
                        Tekintsd át az összes eddig elsajátított szavad és SRS fejlődésed.
                    </p>
                </div>
                <div className="vocabulary-hub-actions d-flex flex-wrap gap-3">
                    <Button
                        variant="outline-light"
                        disabled={!user?.activeCourseId}
                        onClick={() => {
                            setNotice('');
                            setEditor({ scope, card: null });
                        }}
                    >
                        Új szó felvétele
                    </Button>
                    <Button
                        variant="outline-info"
                        size="lg"
                        className="fw-bold rounded-pill px-4 shadow-sm"
                        onClick={() => navigate('/vocabulary/flashcards')}
                    >
                        <UiIcon name="cards" /> Szabad Gyakorlás
                    </Button>
                    <Button
                        variant="info"
                        size="lg"
                        className="fw-bold text-dark rounded-pill px-4 shadow-sm"
                        onClick={() => navigate('/vocabulary/practice')}
                    >
                        <UiIcon name="bolt" /> Dinamikus Teszt
                    </Button>
                </div>
            </div>

            {currentLimits && (
                <Alert variant="secondary">
                    Kézzel felvett kártyák: {currentLimits.cards} / {currentLimits.cardLimit}{'. Mai felvételek: '}
                    {currentLimits.createdToday} / {currentLimits.dailyCardLimit}{'.'}
                        {' '}
                        {'Saját jelentésekből szerzett mai XP: '}
                    {currentLimits.personalXpToday} / {currentLimits.dailyXpLimit}{'.'}
                        {' '}
                        {'Napi keretek visszaállása: '}
                    {formatToLocalTimestamp(currentLimits.resetsAt)} (UTC éjfél).
                    <div className="mt-1 small">
                        A kézzel felvett, változatlan közös jelentés teljes XP-t ér, ezt a saját XP-keretet nem
                        fogyasztja.
                    </div>
                </Alert>
            )}
            {/* Filters and Search Bar */}
            <Card className="bg-dark border-secondary shadow-lg mb-4 rounded-4 p-3">
                <Form.Label htmlFor="vocabulary-origin">Szavak eredete és jelentése</Form.Label>
                <Form.Select
                    id="vocabulary-origin"
                    className="mb-3 bg-black text-light border-secondary"
                    value={origin}
                    onChange={e => setOrigin(e.target.value)}
                >
                    <option value="ALL">Minden eredet</option>
                    <option value="MANUAL">Kézzel felvett</option>
                    <option value="PERSONAL">Saját jelentésű</option>
                    <option value="AUTOMATIC">Automatikus jutalmazású</option>
                </Form.Select>
                <Row className="g-3 align-items-end">
                    <Col md={4}>
                        <Form.Label htmlFor="vocabulary-search">Keresés szó vagy jelentés alapján</Form.Label>
                        <Form.Control
                            id="vocabulary-search"
                            type="text"
                            placeholder="Keresés szó vagy jelentés alapján..."
                            value={searchTerm}
                            onChange={e => setSearchTerm(e.target.value)}
                            className="bg-black text-light border-secondary shadow-none"
                        />
                    </Col>
                    <Col md={2}>
                        <Form.Label htmlFor="vocabulary-filter">Tanulási állapot</Form.Label>
                        <Form.Select
                            id="vocabulary-filter"
                            value={filterLevel}
                            onChange={e => setFilterLevel(e.target.value)}
                            className="bg-black text-light border-secondary shadow-none"
                        >
                            <option value="ALL">Összes szó</option>
                            <option value="LEARNING">Tanulás alatt</option>
                            <option value="MASTERED">Mesteri szintű</option>
                        </Form.Select>
                    </Col>
                    <Col md={2}>
                        <Form.Label htmlFor="vocabulary-srs-level">SRS-szint</Form.Label>
                        <Form.Select
                            id="vocabulary-srs-level"
                            value={srsLevel}
                            onChange={event => setSrsLevel(event.target.value)}
                            className="bg-black text-light border-secondary shadow-none"
                        >
                            <option value="ALL">Összes szint</option>
                            {Array.from({ length: 7 }, (_, level) => (
                                <option key={level} value={String(level)}>
                                    Szint {level}
                                </option>
                            ))}
                        </Form.Select>
                    </Col>
                    <Col md={2}>
                        <Form.Label htmlFor="vocabulary-order-by">Rendezés alapja</Form.Label>
                        <Form.Select
                            id="vocabulary-order-by"
                            value={orderBy}
                            onChange={event => setOrderBy(event.target.value)}
                            className="bg-black text-light border-secondary shadow-none"
                        >
                            <option value="NEXT_PRACTICE">Következő ismétlés</option>
                            <option value="SRS_LEVEL">SRS-szint</option>
                        </Form.Select>
                    </Col>
                    <Col md={2}>
                        <Form.Label htmlFor="vocabulary-date-order">Sorrend</Form.Label>
                        <Form.Select
                            id="vocabulary-date-order"
                            value={dateOrder}
                            onChange={event => setDateOrder(event.target.value)}
                            className="bg-black text-light border-secondary shadow-none"
                        >
                            <option value="ASC">Növekvő</option>
                            <option value="DESC">Csökkenő</option>
                        </Form.Select>
                    </Col>
                </Row>
            </Card>

            {/* Vocabulary Table */}
            <ListNavigation list={list} label="Szószedet" position="top" />
            <Card className="bg-dark border-secondary shadow-lg rounded-4 overflow-hidden">
                <div
                    className="table-responsive"
                    role="region"
                    tabIndex={0}
                    aria-label="Szószedet, görgethető táblázat"
                    aria-busy={list.pending}
                >
                    <Table hover variant="dark" role="table" className="vocabulary-table align-middle mb-0 text-center">
                        <caption className="visually-hidden">Szószedet, jelentések és ismétlési időpontok</caption>
                        <thead role="rowgroup">
                            <tr
                                role="row"
                                className="text-secondary text-uppercase fs-7"
                                style={{ letterSpacing: '1px' }}
                            >
                                <th role="columnheader" scope="col" className="py-3 text-start ps-4">
                                    Célszó (Idegen nyelv)
                                </th>
                                <th role="columnheader" scope="col" className="py-3 text-start">
                                    Jelentés (Magyar)
                                </th>
                                <th
                                    role="columnheader"
                                    scope="col"
                                    aria-sort={
                                        orderBy === 'SRS_LEVEL'
                                            ? dateOrder === 'ASC'
                                                ? 'ascending'
                                                : 'descending'
                                            : undefined
                                    }
                                    className="py-3"
                                >
                                    SRS Szint
                                </th>
                                <th role="columnheader" scope="col">
                                    Kártya
                                </th>
                                <th
                                    role="columnheader"
                                    scope="col"
                                    aria-sort={
                                        orderBy === 'NEXT_PRACTICE'
                                            ? dateOrder === 'ASC'
                                                ? 'ascending'
                                                : 'descending'
                                            : undefined
                                    }
                                    className="py-3 pe-4"
                                >
                                    Következő Ismétlés
                                </th>
                            </tr>
                        </thead>
                        <tbody role="rowgroup">
                            {isLoading ? (
                                <LoadingTableRows columns={5} rowClassName="vocabulary-entry" />
                            ) : visibleVocabulary.length > 0 ? (
                                visibleVocabulary.map(item => (
                                    <tr
                                        role="row"
                                        key={item.vocabularyId || item.word}
                                        className="vocabulary-entry border-secondary"
                                    >
                                        <th
                                            role="rowheader"
                                            scope="row"
                                            lang={user?.activeCourseCode || undefined}
                                            className="text-start ps-4 fw-bold app-accent-text"
                                        >
                                            {item.word}
                                        </th>
                                        <td role="cell" lang="hu" className="text-start text-light opacity-90">
                                            {item.acceptedMeanings?.length > 0 && (
                                                <span className="small">Fő jelentés: </span>
                                            )}
                                            {item.translation}
                                            {item.provider === 'GOOGLE_TRANSLATE' && (
                                                <div>
                                                    <GoogleTranslationAttribution provider={item.provider} />
                                                </div>
                                            )}
                                            {item.acceptedMeanings?.length > 0 && (
                                                <div className="small text-secondary">
                                                    További elfogadott jelentések: {item.acceptedMeanings.join(', ')}
                                                </div>
                                            )}
                                            {item.manuallyAdded && (
                                                <Badge className="ms-2" bg="secondary">
                                                    Kézzel felvett
                                                </Badge>
                                            )}
                                            {item.personalMeaning && (
                                                <Badge className="ms-2" bg="info">
                                                    Saját jelentés
                                                </Badge>
                                            )}
                                            {item.manuallyAdded && !item.personalMeaning && (
                                                <Badge className="ms-2" bg="success">
                                                    Automatikus jutalmazás
                                                </Badge>
                                            )}
                                            {item.suspended && (
                                                <Badge className="ms-2" bg="warning" text="dark">
                                                    Felülvizsgálat alatt – nem gyakorolható
                                                </Badge>
                                            )}
                                        </td>
                                        <td role="cell">
                                            <Badge
                                                bg={getSrsBadgeVariant(item.srsLevel)}
                                                className="vocabulary-level px-3 py-2 rounded-pill"
                                            >
                                                Szint {item.srsLevel}
                                            </Badge>
                                        </td>
                                        <td role="cell">
                                            <Button
                                                size="sm"
                                                variant="outline-info"
                                                className="vocabulary-edit-action"
                                                disabled={list.pending}
                                                onClick={() => setEditor({ scope, card: item })}
                                                aria-label={`${item.word} jelentésének szerkesztése`}
                                            >
                                                Szerkesztés
                                            </Button>
                                        </td>
                                        <td role="cell" className="pe-4 text-secondary small">
                                            <span className="d-sm-none" aria-hidden="true">
                                                {'Következő ismétlés: '}
                                            </span>
                                            {item.nextPracticeAt
                                                ? formatToLocalTimestamp(item.nextPracticeAt)
                                                : 'Azonnal esedékes'}
                                        </td>
                                    </tr>
                                ))
                            ) : (
                                <tr role="row">
                                    <td role="cell" colSpan="5" className="py-5 text-center text-muted">
                                        {list.pending
                                            ? 'Betöltés…'
                                            : 'Nem található szó a megadott szűrési feltételekkel.'}
                                    </td>
                                </tr>
                            )}
                        </tbody>
                    </Table>
                </div>
            </Card>
            <ListNavigation list={list} label="Szószedet" />
        </Container>
    );
};

export default VocabularyHub;
