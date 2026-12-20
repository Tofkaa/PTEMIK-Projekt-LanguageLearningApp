import { ProfileAvatar } from './profile/ProfileLink';
import { vocabularyViewedScope } from '../utils/viewedStore';
import { safeError } from '../utils/safeError';
import { Navbar, Container, Nav, Badge, NavDropdown } from 'react-bootstrap';
import { useAuth } from '../context/AuthContext.jsx';
import { Link, NavLink, useNavigate } from 'react-router-dom';
import { useNotifications } from '../context/NotificationContext.jsx';
import { useEffect, useState } from 'react';
import useCursorList from '../hooks/useCursorList';
import { courseApi } from '../services/courseApi';
import { courseDisplayName } from '../utils/courseDisplay';
import ThemeToggle from './ThemeToggle.jsx';
import StreakIndicator from './StreakIndicator';
import UiIcon from './UiIcon';
import { getUnseenIds, getScopedCounter, setScopedCounter } from '../utils/viewedStore.js';
import CourseLanguageFilter from './CourseLanguageFilter';
import { CourseIntroDialog } from './CourseIntro';

function CourseDropdown({ user, onChange }) {
    const [language, setLanguage] = useState('');
    const list = useCursorList(courseApi.list, { includeEnrolled: true, language: language || undefined }, user.userId);
    const [changing, setChanging] = useState(false);
    const [open, setOpen] = useState(false);
    const [intro, setIntro] = useState(null);
    const code = user.activeCourseCode || '';
    const activeCourseName = courseDisplayName({ courseName: user.activeCourseName, courseCode: code });
    async function selectCourse(id, joining = false) {
        if (changing || id === user.activeCourseId) return false;
        setChanging(true);
        try {
            if (!(await onChange(id))) return false;
            setOpen(false);
            if (joining) {
                setIntro(null);
                list.reload();
            } else {
                document.getElementById('language-nav-dropdown')?.focus();
            }
            return true;
        } finally {
            setChanging(false);
        }
    }

    function openIntro(courseId, title, joining) {
        document.getElementById('language-nav-dropdown')?.focus();
        setOpen(false);
        setIntro({ courseId, title, joining });
    }
    useEffect(() => {
        window.addEventListener('course-catalog-updated', list.reload);
        return () => window.removeEventListener('course-catalog-updated', list.reload);
    }, [list.reload]);
    return (
        <>
            <NavDropdown
                className="tour-language-selector mx-2"
                id="language-nav-dropdown"
                align="end"
                menuVariant="dark"
                autoClose="outside"
                show={open}
                onToggle={setOpen}
                title={
                    <>
                        <span className="course-switcher-label">
                            <UiIcon name="globe" />
                            <span className="text-truncate">
                                {user.activeCourseId ? `Kurzus: ${activeCourseName}` : 'Kurzus kiválasztása'}
                            </span>
                        </span>
                    </>
                }
            >
                {open && (
                    <div className="px-3 pt-2 pb-1">
                        <CourseLanguageFilter value={language} onChange={setLanguage} includeEnrolled
                            disabled={changing} scope={user.userId} />
                    </div>
                )}
                {list.visibleItems
                    .filter(course => course.courseId)
                    .map(course => (
                        <NavDropdown.Item
                            key={course.courseId}
                            active={course.courseId === user.activeCourseId}
                            disabled={changing || list.pending}
                            aria-current={course.courseId === user.activeCourseId ? 'true' : undefined}
                            onClick={() => {
                                if (course.courseId !== user.activeCourseId && !course.enrolled) {
                                    openIntro(course.courseId, course.title, true);
                                } else {
                                    void selectCourse(course.courseId);
                                }
                            }}
                        >
                            {course.title} ({course.languageCode})
                        </NavDropdown.Item>
                    ))}
                {list.pending && (
                    <div role="status" className="px-3 py-2">
                        Kurzusok betöltése…
                    </div>
                )}
                {!list.pending && !list.error && !list.items.length && (
                        <div className="px-3 py-2">{language ? 'Ezen a nyelven nincs elérhető kurzus.' : 'Nincs elérhető kurzus.'}</div>
                )}
                {list.error && (
                    <NavDropdown.Item as="button" onClick={list.reload}>
                        Kurzusok újratöltése
                    </NavDropdown.Item>
                )}
                {list.hasPrevious && (
                    <NavDropdown.Item as="button" disabled={list.pending || changing} onClick={() => list.previous()}>
                        Előző kurzusoldal
                    </NavDropdown.Item>
                )}
                {list.hasNext && (
                    <NavDropdown.Item as="button" disabled={list.pending || changing} onClick={() => list.next()}>
                        Következő kurzusoldal
                    </NavDropdown.Item>
                )}
                {user.activeCourseId && (
                    <>
                        <NavDropdown.Divider />
                        <NavDropdown.Item as="button" disabled={changing}
                            onClick={() => openIntro(user.activeCourseId, activeCourseName, false)}>
                            Aktív kurzus bemutatója
                        </NavDropdown.Item>
                    </>
                )}
            </NavDropdown>
            {intro && (
                <CourseIntroDialog {...intro} onJoin={id => selectCourse(id, true)} onClose={() => setIntro(null)} />
            )}
        </>
    );
}

const NavigationBar = () => {
    const { user, streak, logout, changeLanguage } = useAuth();
    const navigate = useNavigate();
    const { notifications } = useNotifications();

    const [, setLocalUpdate] = useState(0);

    useEffect(() => {
        const handleStorage = () => setLocalUpdate(prev => prev + 1);
        window.addEventListener('storage', handleStorage);
        window.addEventListener('local-storage-update', handleStorage);
        return () => {
            window.removeEventListener('storage', handleStorage);
            window.removeEventListener('local-storage-update', handleStorage);
        };
    }, []);

    const handleLogout = () => {
        logout();
        navigate('/login');
    };

    if (!user) return null;

    const rewardBalance = notifications?.rewardBalance ?? user.rewardBalance;

    const unseenAssignments = getUnseenIds(
        'viewedAssignments',
        user.userId,
        notifications?.studentActiveAssignmentIds
    ).length;
    const unseenResults = getUnseenIds('viewedResults', user.userId, notifications?.studentGradedSessionIds).length;
    const unseenTeacherPending = getUnseenIds(
        'viewedTeacherPending',
        user.userId,
        notifications?.teacherPendingJoinRequestIds
    ).length;
    const unseenTeacherUngraded = getUnseenIds(
        'viewedTeacherUngraded',
        user.userId,
        notifications?.teacherUngradedSubmissionIds
    ).length;

    const classroomPings = unseenAssignments + unseenResults + unseenTeacherPending + unseenTeacherUngraded;
    const communityPings = (notifications?.pendingFriends || 0) + (notifications?.pendingChallenges || 0);

    const rawDueVocabCount = notifications?.dueVocabularyCount || 0;
    const seenDueVocabCount = getScopedCounter('seenDueVocabCount', vocabularyViewedScope(user));
    if (notifications.vocabularyCourseId === user.activeCourseId && rawDueVocabCount < seenDueVocabCount) {
        setScopedCounter('seenDueVocabCount', vocabularyViewedScope(user), rawDueVocabCount);
    }

    const dueVocabCount = rawDueVocabCount > seenDueVocabCount ? rawDueVocabCount : 0;
    const handleLanguageChange = async courseId => {
        try {
            return (await changeLanguage(courseId)) !== false;
        } catch (error) {
            console.error('Sikertelen nyelvváltás', safeError(error));
            return false;
        }
    };

    return (
        <Navbar
            aria-label="Fő navigáció"
            bg="dark"
            variant="dark"
            expand="xl"
            className="shadow-sm mb-4 border-bottom border-secondary position-relative"
            style={{ zIndex: 1050 }}
        >
            <Container fluid className="app-navbar-container">
                {/* Brand Logo */}
                <Navbar.Brand
                    as={Link}
                    to="/dashboard"
                    className="app-navbar-brand fw-bold d-flex align-items-center gap-2 me-0 me-lg-3"
                    style={{ color: 'var(--app-accent-text)' }}
                >
                    <img src="/languageapp.svg" width="32" height="32" alt="" /> LanguageApp
                </Navbar.Brand>

                <div className="d-flex d-xl-none align-items-center gap-2">
                    <StreakIndicator streak={streak} compact className="streak-navbar" />
                    <Navbar.Toggle
                        className="app-navbar-toggle"
                        aria-controls="basic-navbar-nav"
                        label="Navigációs menü"
                    />
                </div>
                <Navbar.Collapse id="basic-navbar-nav">
                    {/* Main Navigation Links  */}
                    <Nav className="me-auto align-items-xl-center gap-2 mt-3 mt-xl-0">
                        <Nav.Link as={NavLink} to="/dashboard" className="fw-bold d-flex align-items-center gap-2">
                            <UiIcon name="chart" /> Dashboard
                        </Nav.Link>

                        <Nav.Link
                            as={NavLink}
                            to="/classrooms"
                            className="tour-navbar-classrooms fw-bold position-relative d-flex align-items-center gap-2"
                        >
                            <UiIcon name="school" /> Osztálytermek
                            {classroomPings > 0 && (
                                <Badge
                                    bg="danger"
                                    pill
                                    className="nav-notification-badge shadow-sm"
                                    style={{ fontSize: '0.65rem' }}
                                >
                                    {classroomPings}
                                </Badge>
                            )}
                        </Nav.Link>

                        <Nav.Link
                            as={NavLink}
                            to="/friends"
                            className="tour-navbar-community fw-bold position-relative d-flex align-items-center gap-2"
                        >
                            <UiIcon name="people" /> Közösség
                            {communityPings > 0 && (
                                <Badge
                                    bg="danger"
                                    pill
                                    className="nav-notification-badge shadow-sm"
                                    style={{ fontSize: '0.65rem' }}
                                >
                                    {communityPings}
                                </Badge>
                            )}
                        </Nav.Link>

                        {/* Vocabulary Hub */}
                        <Nav.Link
                            as={NavLink}
                            to="/hub"
                            className="tour-dictionary-hub fw-bold position-relative d-flex align-items-center gap-2"
                        >
                            <UiIcon name="book" /> Szótár HUB
                            {dueVocabCount > 0 && (
                                <Badge
                                    bg="danger"
                                    pill
                                    className="nav-notification-badge shadow-sm"
                                    style={{ fontSize: '0.65rem' }}
                                >
                                    {dueVocabCount}
                                </Badge>
                            )}
                        </Nav.Link>

                        {/* Admin Link */}
                        {(user.role === 'ADMIN' || user.role === 'ROLE_ADMIN') && (
                            <Nav.Link
                                as={NavLink}
                                to="/admin"
                                className="text-danger fw-bold d-flex align-items-center gap-2 ms-lg-3 border-start border-secondary ps-lg-4"
                            >
                                <UiIcon name="shield" /> Admin Panel
                            </Nav.Link>
                        )}
                    </Nav>

                    {/* Right side section (Theme Toggle, XP and Profile) */}
                    <Nav className="align-items-xl-center gap-2 mt-3 mt-xl-0">
                        <ThemeToggle />
                        <Link
                            to="/profile/shop"
                            className="btn btn-sm btn-outline-info rounded-pill d-inline-flex align-self-start align-self-xl-center align-items-center gap-1 fw-bold text-nowrap"
                            aria-label={
                                Number.isFinite(rewardBalance)
                                    ? `Profilbolt, egyenleg ${rewardBalance} jutalompont`
                                    : 'Profilbolt'
                            }
                        >
                            <span aria-hidden="true">◆</span>
                            {Number.isFinite(rewardBalance) ? `${rewardBalance} RP` : 'Profilbolt'}
                        </Link>
                        <Badge
                            bg="warning"
                            text="dark"
                            className="rounded-pill px-3 py-2 shadow-sm fs-6 d-inline-flex align-self-start align-self-xl-center align-items-center gap-1 app-navbar-xp"
                        >
                            <svg aria-hidden="true" width="16" height="16" viewBox="0 0 24 24" fill="currentColor">
                                <path d="m13 2-9 12h7l-1 8 10-12h-7z" />
                            </svg>{' '}
                            {user.xp || 0} XP
                        </Badge>
                        <div className="d-none d-xl-block">
                            <StreakIndicator streak={streak} compact className="streak-navbar" />
                        </div>

                        <CourseDropdown key={user.userId} user={user} onChange={handleLanguageChange} />

                        <NavDropdown
                            className="tour-profile-menu"
                            title={
                                <span className="text-light fw-bold d-inline-flex align-items-center gap-2">
                                    <ProfileAvatar url={user.profilePictureUrl} userId={user.userId} size={30} />
                                    <span className="text-truncate app-navbar-profile-name">{user.name}</span>
                                </span>
                            }
                            id="basic-nav-dropdown"
                            align="end"
                            menuVariant="dark"
                        >
                            <NavDropdown.Item as={Link} to="/profile" className="text-light">
                                Profilom
                            </NavDropdown.Item>
                            {user.role !== 'ADMIN' && user.role !== 'ROLE_ADMIN' && (
                                <NavDropdown.Item as={Link} to="/reports" className="text-light">
                                    Visszajelzés küldése
                                </NavDropdown.Item>
                            )}
                            <NavDropdown.Divider />
                            <NavDropdown.Item as="button" onClick={handleLogout} className="text-danger fw-bold">
                                Kijelentkezés
                            </NavDropdown.Item>
                        </NavDropdown>
                    </Nav>
                </Navbar.Collapse>
            </Container>
        </Navbar>
    );
};

export default NavigationBar;
