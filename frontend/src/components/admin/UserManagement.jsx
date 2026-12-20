import UiIcon from '../UiIcon';
import useCursorList from '../../hooks/useCursorList';
import ListNavigation from '../ListNavigation';
import ListToolbar from '../ListToolbar';
import { useEffect, useId, useRef, useState } from 'react';
import { Table, Badge, Button, Form, Modal } from 'react-bootstrap';
import LoadingTableRows from '../LoadingTableRows';
import { adminApi } from '../../services/adminApi';
import { formatToLocalDisplay } from '../../utils/dateUtils';
import { useAuth } from '../../context/AuthContext';
import LearningFeedback from '../LearningFeedback';
import TotpRecoveryDialog from './TotpRecoveryDialog';
import { Link } from 'react-router-dom';
import { CHANGE_REASONS } from './accountChangeReasons';

const isDeletedUser = user => user?.role?.replace('ROLE_', '') === 'DELETED';
const ROLE_LABELS = { STUDENT: 'Diák', TEACHER: 'Tanár', ADMIN: 'Admin', DELETED: 'Törölt' };
const ROLE_COLORS = { STUDENT: 'info', TEACHER: 'success', ADMIN: 'warning', DELETED: 'secondary' };

const UserManagement = () => {
    const { user: currentUser } = useAuth();
    const [searchTerm, setSearchTerm] = useState('');
    const [direction, setDirection] = useState('ASC');
    const [roleFilter, setRoleFilter] = useState('ALL');
    const list = useCursorList(adminApi.getAllUsers, { q: searchTerm, direction, role: roleFilter });
    const { items: users, setItems: setUsers, isLoading, pending: isRefreshing } = list;
    const [message, setMessage] = useState({ text: '', type: '' });
    const [busyUserId, setBusyUserId] = useState(null);
    const [recoveryTarget, setRecoveryTarget] = useState(null);
    const [change, setChange] = useState(null);
    const [reason, setReason] = useState('');
    const [impact, setImpact] = useState(null);
    const [successorId, setSuccessorId] = useState('');
    const mutationPending = useRef(false);
    const id = useId();
    const rowActionsDisabled = isRefreshing || busyUserId !== null || change !== null || recoveryTarget !== null;
    const isRoleChange = change?.role !== undefined;
    const previousRole = change?.target.role?.replace('ROLE_', '');
    const leavingTeacher = isRoleChange && previousRole === 'TEACHER' && change.role !== 'TEACHER';
    const leavingStudent = isRoleChange && previousRole === 'STUDENT' && change.role !== 'STUDENT';
    const impactUserId = leavingTeacher || leavingStudent ? change.target.userId : null;
    const changeTitle = isRoleChange
        ? 'Jogosultság módosítása'
        : change?.active
          ? 'Fiók visszaállítása'
          : 'Fiók felfüggesztése';

    useEffect(() => {
        if (!impactUserId) return;
        const controller = new AbortController();
        adminApi.getRoleChangeImpact(impactUserId, controller.signal)
            .then(({ data }) => {
                if (!controller.signal.aborted) setImpact({ data });
            })
            .catch(() => {
                if (!controller.signal.aborted) setImpact({ error: true });
            });
        return () => controller.abort();
    }, [impactUserId]);

    const handleRoleChange = (userId, newRole) => {
        if (mutationPending.current || rowActionsDisabled || userId === currentUser?.userId) return;
        const target = users.find(user => user.userId === userId);
        if (!target || isDeletedUser(target)) return;
        const currentRole = target.role?.replace('ROLE_', '');
        if (!Object.hasOwn(ROLE_LABELS, newRole) || newRole === currentRole) return;
        setReason('');
        setImpact(null);
        setSuccessorId('');
        setChange({ target, role: newRole });
    };

    const handleStatusToggle = userId => {
        if (mutationPending.current || rowActionsDisabled || userId === currentUser?.userId) return;
        const target = users.find(user => user.userId === userId);
        if (!target || isDeletedUser(target)) return;
        setReason('');
        setChange({ target, active: !target.active });
    };

    const submitChange = async event => {
        event.preventDefault();
        if (!change || !Object.hasOwn(CHANGE_REASONS, reason) || mutationPending.current ||
                (impactUserId && !impact?.data)) return;
        const {
            target: { userId },
            role,
            active,
        } = change;
        mutationPending.current = true;
        setChange(null);
        setBusyUserId(userId);
        setMessage({ text: '', type: '' });
        try {
            if (isRoleChange) {
                if (impactUserId) {
                    await adminApi.updateUserRole(userId, role, reason, {
                        expectedRole: previousRole,
                        ...(successorId.trim() && { successorId: successorId.trim() }),
                    });
                } else await adminApi.updateUserRole(userId, role, reason);
                setMessage({ text: 'Jogosultság sikeresen frissítve!', type: 'success' });
            } else {
                await adminApi.toggleUserStatus(userId, active, reason);
                setMessage({
                    text: `Felhasználó sikeresen ${active ? 'visszaállítva' : 'felfüggesztve'}.`,
                    type: 'success',
                });
            }
            const updates = isRoleChange ? { role } : { active };
            setUsers(previous => previous.map(user => (user.userId === userId ? { ...user, ...updates } : user)));
            window.dispatchEvent(new Event('adminActionOccurred'));
        } catch (error) {
            setMessage({
                text: error.response?.data?.message ||
                    (isRoleChange ? 'Hiba a jogosultság módosításakor.' : 'Hiba a státusz módosításakor.'),
                type: 'danger',
                error,
            });
        } finally {
            mutationPending.current = false;
            setBusyUserId(null);
        }
    };

    const visibleUsers = list.previousItems ?? users;

    return (
        <div>
            <LearningFeedback
                onDismiss={() => setMessage({ text: '', type: '' })}
                error={message.type === 'danger' ? message.text : ''}
                feedback={message.type === 'success' ? { type: 'success', msg: message.text } : null}
            />

            <ListToolbar
                list={list}
                label="Felhasználók"
                query={searchTerm}
                setQuery={setSearchTerm}
                searchLabel="Felhasználók keresése név, e-mail vagy teljes UUID alapján"
                placeholder="Név, e-mail vagy teljes UUID…"
                direction={direction}
                setDirection={setDirection}
                disabled={busyUserId !== null || change !== null}
            />
            <Form.Group controlId="users-role-filter" className="mb-3" style={{ maxWidth: '14rem' }}>
                <Form.Label>Rang szerinti szűrés</Form.Label>
                <Form.Select
                    value={roleFilter}
                    onChange={event => setRoleFilter(event.target.value)}
                    disabled={rowActionsDisabled}
                >
                    <option value="ALL">Összes rang</option>
                    {Object.entries(ROLE_LABELS).map(([value, label]) => (
                        <option key={value} value={value}>
                            {label}
                        </option>
                    ))}
                </Form.Select>
            </Form.Group>
            <div
                role="region"
                tabIndex={0}
                aria-label="Felhasználók, görgethető táblázat"
                aria-busy={isRefreshing}
                className="table-responsive"
            >
                <Table hover variant="dark" className="admin-data-table border-secondary align-middle">
                    <caption className="visually-hidden">Felhasználók, fiókstátuszok és jogosultságok kezelése</caption>
                    <thead className="bg-black bg-opacity-25">
                        <tr className="text-secondary">
                            <th scope="col">Név és e-mail</th>
                            <th scope="col">Regisztrált</th>
                            <th scope="col" className="text-center">
                                Státusz
                            </th>
                            <th scope="col" className="text-center" style={{ width: '200px' }}>
                                Jogosultság
                            </th>
                            <th scope="col" className="text-end">
                                Műveletek
                            </th>
                        </tr>
                    </thead>
                    <tbody>
                        {isLoading ? (
                            <LoadingTableRows columns={5} />
                        ) : visibleUsers.length === 0 ? (
                            <tr>
                                <td colSpan="5" className="text-center text-light py-4">
                                    {isRefreshing ? 'Betöltés…' : list.error || 'Nincs találat.'}
                                </td>
                            </tr>
                        ) : (
                            visibleUsers.map(u => {
                                const isSelf = u.userId === currentUser?.userId;
                                const isDeleted = isDeletedUser(u);
                                const deletedDescriptionId = `${id}-deleted-${u.userId}`;

                                return (
                                    <tr
                                        key={u.userId}
                                        className={!u.active || isDeleted ? 'bg-danger bg-opacity-10' : ''}
                                    >
                                        <th scope="row">
                                            <div className="fw-bold text-light">
                                                {u.name} <span className="text-secondary small">#{u.userTag}</span>
                                                {isSelf && (
                                                    <Badge bg="primary" className="ms-2">
                                                        TE VAGY
                                                    </Badge>
                                                )}
                                            </div>
                                            <div className="text-light small">{u.email}</div>
                                            {u.role?.replace('ROLE_', '') === 'TEACHER' && (
                                                <div className="small text-body-secondary text-break">{u.userId}</div>
                                            )}
                                            {u.active && u.verified && !isDeleted && (
                                                <Link
                                                    className="link-info small"
                                                    to={isSelf ? '/profile' : '/profile/' + u.userId}
                                                    state={{ fromProfileLink: true }}
                                                    aria-label={`Profil megtekintése: ${u.name}#${u.userTag}`}
                                                >
                                                    Profil megtekintése
                                                </Link>
                                            )}
                                            {isSelf && (
                                                <span id={`${id}-self`} className="visually-hidden">
                                                    Saját fiókod jogosultságát és státuszát itt nem módosíthatod.
                                                </span>
                                            )}
                                        </th>
                                        <td className="small text-secondary text-nowrap">
                                            {formatToLocalDisplay(u.createdAt, false)}
                                        </td>
                                        <td className="text-center">
                                            {!isDeleted && u.verified === false && (
                                                <div>
                                                    <Badge bg="warning" text="dark" className="mb-1">
                                                        E-mail nincs megerősítve
                                                    </Badge>
                                                </div>
                                            )}
                                            {isDeleted ? (
                                                <Badge bg="secondary">Törölt</Badge>
                                            ) : u.active ? (
                                                <Badge bg="success">Aktív</Badge>
                                            ) : (
                                                <Badge bg="danger">Felfüggesztve</Badge>
                                            )}
                                        </td>
                                        <td className="text-center">
                                            {!isDeleted && (
                                                <Badge
                                                    bg={ROLE_COLORS[u.role.replace('ROLE_', '')] || 'secondary'}
                                                    text={u.role.replace('ROLE_', '') === 'ADMIN' ? 'dark' : undefined}
                                                    className="d-inline-block mb-1"
                                                >
                                                    {ROLE_LABELS[u.role.replace('ROLE_', '')] || u.role}
                                                </Badge>
                                            )}
                                            <Form.Select
                                                aria-label={`Jogosultság: ${u.name} (${u.email})`}
                                                size="sm"
                                                className="fw-bold shadow-sm"
                                                value={u.role.replace('ROLE_', '')}
                                                onChange={e => handleRoleChange(u.userId, e.target.value)}
                                                style={{
                                                    width: '110px',
                                                    cursor: isSelf ? 'not-allowed' : 'pointer',
                                                    margin: '0 auto',
                                                }}
                                                disabled={isSelf || isDeleted}
                                                aria-describedby={
                                                    isDeleted ? deletedDescriptionId : isSelf ? `${id}-self` : undefined
                                                }
                                                aria-disabled={isSelf || isDeleted || rowActionsDisabled}
                                                aria-busy={busyUserId === u.userId}
                                                title={isSelf ? 'Saját magad jogosultságát nem módosíthatod!' : ''}
                                            >
                                                <option value="STUDENT">Diák</option>
                                                {isDeleted && <option value="DELETED">Törölt</option>}
                                                <option value="TEACHER">Tanár</option>
                                                <option value="ADMIN">Admin</option>
                                            </Form.Select>
                                        </td>
                                        <td className="text-end">
                                            {isDeleted ? (
                                                <span id={deletedDescriptionId} className="small text-secondary">
                                                    Véglegesen törölt fiók. Nem állítható vissza.
                                                </span>
                                            ) : u.active ? (
                                                <Button
                                                    variant="outline-danger"
                                                    size="sm"
                                                    className="rounded-pill px-3 fw-bold d-flex align-items-center gap-2 ms-auto"
                                                    onClick={() => handleStatusToggle(u.userId)}
                                                    aria-label={`Felfüggesztés: ${u.name} (${u.email})`}
                                                    disabled={isSelf || isDeleted}
                                                    aria-describedby={isSelf ? `${id}-self` : undefined}
                                                    aria-disabled={isSelf || isDeleted || rowActionsDisabled}
                                                    aria-busy={busyUserId === u.userId}
                                                    title={isSelf ? 'Saját magadat nem függesztheted fel!' : ''}
                                                >
                                                    <UiIcon name="ban" /> Felfüggesztés
                                                </Button>
                                            ) : (
                                                <Button
                                                    variant="outline-success"
                                                    size="sm"
                                                    className="rounded-pill px-3 fw-bold d-flex align-items-center gap-2 ms-auto"
                                                    onClick={() => handleStatusToggle(u.userId)}
                                                    aria-label={`Visszaállítás: ${u.name} (${u.email})`}
                                                    disabled={isSelf || isDeleted}
                                                    aria-describedby={isSelf ? `${id}-self` : undefined}
                                                    aria-disabled={isSelf || isDeleted || rowActionsDisabled}
                                                    aria-busy={busyUserId === u.userId}
                                                >
                                                    <UiIcon name="refresh" /> Visszaállítás
                                                </Button>
                                            )}
                                            {!isSelf && !isDeleted && u.active && u.totpEnabled && (
                                                <Button
                                                    type="button"
                                                    variant="outline-warning"
                                                    size="sm"
                                                    className="mt-2"
                                                    disabled={rowActionsDisabled}
                                                    aria-label={`Kétfaktoros helyreállítás: ${u.name} (${u.email})`}
                                                    onClick={() => setRecoveryTarget(u)}
                                                >
                                                    Kétfaktoros helyreállítás
                                                </Button>
                                            )}
                                        </td>
                                    </tr>
                                );
                            })
                        )}
                    </tbody>
                </Table>
            </div>
            <ListNavigation list={list} label="Felhasználók" disabled={busyUserId !== null || change !== null} />
            {change && (
                <Modal
                    show
                    centered
                    onHide={() => setChange(null)}
                    aria-labelledby={`${id}-change-title`}
                    contentClassName="bg-dark text-light"
                >
                    <Form onSubmit={submitChange}>
                        <Modal.Header closeButton closeLabel="Módosítás bezárása" closeVariant="white">
                            <Modal.Title id={`${id}-change-title`} as="h2" className="h5">
                                {changeTitle}
                            </Modal.Title>
                        </Modal.Header>
                        <Modal.Body>
                            <p>
                                {change.target.name} ({change.target.email})
                            </p>
                            {isRoleChange && (
                                <p>
                                    Új jogosultság: <strong>{ROLE_LABELS[change.role]}</strong>
                                </p>
                            )}
                            {impactUserId && !impact && <p role="status">Osztálytermi hatások betöltése…</p>}
                            {impact?.error && impactUserId && (
                                <p role="alert">A hatások nem tölthetők be. Nyisd meg újra a módosítást.</p>
                            )}
                            {impactUserId && impact?.data && leavingStudent && (
                                <p>
                                    A diáktagságok szünetelnek. A saját lezárt beadások elérhetők maradnak.
                                    Folyamatban lévő próbálkozások száma {impact.data.pendingStudentAttempts}.
                                </p>
                            )}
                            {impactUserId && impact?.data && leavingTeacher && (
                                <>
                                    <p>
                                        A tanári hozzáférés megszűnik. A kiosztott feladatok az eredeti határidőkkel futnak tovább.
                                    </p>
                                    <p>Érintett aktív osztálytermek száma {impact.data.classrooms.length}.</p>
                                    {impact.data.classrooms.length > 0 && (
                                        <>
                                            <ul>
                                                {impact.data.classrooms.map(room => (
                                                    <li key={room.classroomId}>
                                                        {room.name} · {room.pendingGrades} függő értékelés
                                                    </li>
                                                ))}
                                            </ul>
                                            <Form.Group controlId={`${id}-successor`} className="mb-3">
                                                <Form.Label>Átvevő tanár UUID-ja (opcionális)</Form.Label>
                                                <Form.Control
                                                    value={successorId}
                                                    onChange={event => setSuccessorId(event.target.value)}
                                                    pattern="[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}"
                                                />
                                                <Form.Text>
                                                    Az összes felsorolt osztály átadható egy aktív, megerősített tanárnak.
                                                </Form.Text>
                                            </Form.Group>
                                        </>
                                    )}
                                </>
                            )}
                            <Form.Group controlId={`${id}-change-reason`}>
                                <Form.Label>Indoklás</Form.Label>
                                <Form.Select value={reason} onChange={event => setReason(event.target.value)} required>
                                    <option value="">Válassz indoklást</option>
                                    {Object.entries(CHANGE_REASONS).map(([code, label]) => (
                                        <option key={code} value={code}>
                                            {label}
                                        </option>
                                    ))}
                                </Form.Select>
                            </Form.Group>
                        </Modal.Body>
                        <Modal.Footer>
                            <Button type="button" variant="secondary" onClick={() => setChange(null)}>
                                Mégse
                            </Button>
                            <Button
                                type="submit"
                                variant={change.active === false ? 'danger' : 'primary'}
                                disabled={!Object.hasOwn(CHANGE_REASONS, reason) || Boolean(impactUserId && !impact?.data)}
                            >
                                Módosítás megerősítése
                            </Button>
                        </Modal.Footer>
                    </Form>
                </Modal>
            )}
            {recoveryTarget && (
                <TotpRecoveryDialog
                    target={recoveryTarget}
                    onCancel={() => setRecoveryTarget(null)}
                    onSuccess={() => {
                        setUsers(previous =>
                            previous.map(user =>
                                user.userId === recoveryTarget.userId ? { ...user, totpEnabled: false } : user
                            )
                        );
                        setRecoveryTarget(null);
                        setMessage({ type: 'success', text: 'A kétfaktoros hozzáférés helyreállítva.' });
                        window.dispatchEvent(new Event('adminActionOccurred'));
                    }}
                />
            )}
        </div>
    );
};

export default UserManagement;
