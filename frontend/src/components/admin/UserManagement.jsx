import useCursorList from '../../hooks/useCursorList';
import ListNavigation from '../ListNavigation';
import ListToolbar from '../ListToolbar';
import { useId, useRef, useState } from 'react';
import { Table, Badge, Button, Form, Spinner } from 'react-bootstrap';
import { adminApi } from '../../services/adminApi'; 
import { formatToLocalDisplay } from '../../utils/dateUtils';
import { useAuth } from '../../context/AuthContext'; 
import LearningFeedback from '../LearningFeedback';
import TotpRecoveryDialog from './TotpRecoveryDialog';

const isDeletedUser = user => user?.role?.replace('ROLE_', '') === 'DELETED';

const UserManagement = () => {
    const { user: currentUser } = useAuth(); 
    const [searchTerm, setSearchTerm] = useState('');
    const [direction, setDirection] = useState('ASC');
    const list = useCursorList(adminApi.getAllUsers, { q: searchTerm, direction });
    const { items: users, setItems: setUsers, isLoading, pending: isRefreshing } = list;
    const [message, setMessage] = useState({ text: '', type: '' });
    const [busyUserId, setBusyUserId] = useState(null);
    const [recoveryTarget, setRecoveryTarget] = useState(null);
    const mutationPending = useRef(false);
    const fetchPending = { current: isRefreshing };
    const id = useId();

    const handleRoleChange = async (userId, newRole) => {
        if (mutationPending.current || fetchPending.current || userId === currentUser?.userId) return;
        const target = users.find(user => user.userId === userId);
        if (!target || isDeletedUser(target)) return;
        const currentRole = target.role?.replace('ROLE_', '');
        if (!['STUDENT', 'TEACHER', 'ADMIN'].includes(newRole) || newRole === currentRole) return;
        mutationPending.current = true;
        setBusyUserId(userId);
        setMessage({ text: '', type: '' });
        try {
            await adminApi.updateUserRole(userId, newRole);
            setUsers(previous => previous.map(user => user.userId === userId ? { ...user, role: newRole } : user));
            setMessage({ text: 'Jogosultság sikeresen frissítve!', type: 'success' });
            window.dispatchEvent(new Event('adminActionOccurred'));
        } catch (error) {
            setMessage({ text: 'Hiba a jogosultság módosításakor.', type: 'danger', error });
        } finally {
            mutationPending.current = false;
            setBusyUserId(null);
        }
    };

    const handleStatusToggle = async (userId, currentStatus) => {
        if (mutationPending.current || fetchPending.current || userId === currentUser?.userId) return;
        const target = users.find(user => user.userId === userId);
        if (!target || isDeletedUser(target)) return;
        const isActivating = !currentStatus;
        const confirmMsg = isActivating 
            ? "Biztosan VISSZAÁLLÍTOD ezt a fiókot?" 
            : "Biztosan FELFÜGGESZTED (letiltod) ezt a fiókot?";

        if (window.confirm(confirmMsg)) {
            mutationPending.current = true;
            setBusyUserId(userId);
            setMessage({ text: '', type: '' });
            try {
                await adminApi.toggleUserStatus(userId, isActivating);
                setUsers(previous => previous.map(user => user.userId === userId ? { ...user, active: isActivating } : user));
                setMessage({ text: `Felhasználó sikeresen ${isActivating ? 'visszaállítva' : 'felfüggesztve'}.`, type: 'success' });
                window.dispatchEvent(new Event('adminActionOccurred'));
            } catch (error) {
                setMessage({ text: 'Hiba a státusz módosításakor.', type: 'danger' , error});
            } finally {
                mutationPending.current = false;
                setBusyUserId(null);
            }
        }
    };

    const filteredUsers = users;

    if (isLoading) {
        return <div role="status" className="text-center py-5"><Spinner animation="border" variant="light" aria-hidden="true" /> Felhasználók betöltése…</div>;
    }

    return (
        <div>
            <LearningFeedback error={message.type === 'danger' ? message.text : ''}
                feedback={message.type === 'success' ? { type: 'success', msg: message.text } : null} />

            <ListToolbar list={list} label="Felhasználók" query={searchTerm} setQuery={setSearchTerm}
                searchLabel="Felhasználók keresése név vagy e-mail alapján" placeholder="Keresés név vagy email alapján…"
                direction={direction} setDirection={setDirection} disabled={busyUserId !== null} />
            <div role="region" tabIndex={0} aria-label="Felhasználók, görgethető táblázat" className="table-responsive">
                <Table hover variant="dark" className="admin-data-table border-secondary align-middle">
                    <caption className="visually-hidden">Felhasználók, fiókstátuszok és jogosultságok kezelése</caption>
                    <thead className="bg-black bg-opacity-25">
                        <tr className="text-secondary">
                            <th scope="col">Név és e-mail</th>
                            <th scope="col">Regisztrált</th>
                            <th scope="col" className="text-center">Státusz</th>
                            <th scope="col" className="text-center" style={{ width: '200px' }}>Jogosultság</th>
                            <th scope="col" className="text-end">Műveletek</th>
                        </tr>
                    </thead>
                    <tbody>
                        {filteredUsers.length === 0 ? (
                            <tr><td colSpan="5" className="text-center text-light py-4">Nincs találat.</td></tr>
                        ) : (
                            filteredUsers.map(u => {
                                const isSelf = u.userId === currentUser?.userId;
                                const isDeleted = isDeletedUser(u);
                                const deletedDescriptionId = `${id}-deleted-${u.userId}`;

                                return (
                                <tr key={u.userId} className={!u.active || isDeleted ? 'bg-danger bg-opacity-10' : ''}>
                                    <th scope="row">
                                        <div className="fw-bold text-light">
                                            {u.name} <span className="text-secondary small">#{u.userTag}</span>
                                            {isSelf && <Badge bg="primary" className="ms-2">TE VAGY</Badge>}
                                        </div>
                                        <div className="text-light small">{u.email}</div>
                                        {isSelf && <span id={`${id}-self`} className="visually-hidden">Saját fiókod jogosultságát és státuszát itt nem módosíthatod.</span>}
                                    </th>
                                    <td className="small text-secondary">
                                        {formatToLocalDisplay(u.createdAt, false)}
                                    </td>
                                    <td className="text-center">
                                        {isDeleted ? <Badge bg="secondary">Törölt</Badge> : u.active ? (
                                            <Badge bg="success">Aktív</Badge>
                                        ) : (
                                            <Badge bg="danger">Felfüggesztve</Badge>
                                        )}
                                    </td>
                                    <td className="text-center">
                                        <Form.Select 
                                            aria-label={`Jogosultság: ${u.name} (${u.email})`}
                                            size="sm" 
                                            className="fw-bold shadow-sm"
                                            value={u.role.replace('ROLE_', '')}
                                            onChange={(e) => handleRoleChange(u.userId, e.target.value)}
                                            style={{ width: '110px', cursor: isSelf ? 'not-allowed' : 'pointer', margin: '0 auto' }}
                                            disabled={isSelf || isDeleted}
                                            aria-describedby={isDeleted ? deletedDescriptionId : isSelf ? `${id}-self` : undefined}
                                            aria-disabled={isSelf || isDeleted || busyUserId !== null || isRefreshing}
                                            aria-busy={busyUserId === u.userId}
                                            title={isSelf ? "Saját magad jogosultságát nem módosíthatod!" : ""}
                                        >
                                            <option value="STUDENT">Diák</option>
                                            {isDeleted && <option value="DELETED">Törölt</option>}
                                            <option value="TEACHER">Tanár</option>
                                            <option value="ADMIN">Admin</option>
                                        </Form.Select>
                                    </td>
                                    <td className="text-end">
                                        {isDeleted ? (
                                            <span id={deletedDescriptionId} className="small text-secondary">Véglegesen törölt fiók. Nem állítható vissza.</span>
                                        ) : u.active ? (
                                            <Button 
                                                variant="outline-danger" 
                                                size="sm" 
                                                className="rounded-pill px-3 fw-bold d-flex align-items-center gap-2 ms-auto" 
                                                onClick={() => handleStatusToggle(u.userId, u.active)}
                                                aria-label={`Felfüggesztés: ${u.name} (${u.email})`}
                                                disabled={isSelf || isDeleted}
                                                aria-describedby={isSelf ? `${id}-self` : undefined}
                                                aria-disabled={isSelf || isDeleted || busyUserId !== null || isRefreshing}
                                                aria-busy={busyUserId === u.userId}
                                                title={isSelf ? "Saját magadat nem függesztheted fel!" : ""}
                                            >
                                                <span aria-hidden="true">🛑</span> Felfüggesztés
                                            </Button>
                                        ) : (
                                            <Button 
                                                variant="outline-success" 
                                                size="sm" 
                                                className="rounded-pill px-3 fw-bold d-flex align-items-center gap-2 ms-auto" 
                                                onClick={() => handleStatusToggle(u.userId, u.active)}
                                                aria-label={`Visszaállítás: ${u.name} (${u.email})`}
                                                disabled={isSelf || isDeleted}
                                                aria-describedby={isSelf ? `${id}-self` : undefined}
                                                aria-disabled={isSelf || isDeleted || busyUserId !== null || isRefreshing}
                                                aria-busy={busyUserId === u.userId}
                                            >
                                                <span aria-hidden="true">♻️</span> Visszaállítás
                                            </Button>
                                        )}
                                        {!isSelf && !isDeleted && u.active && u.totpEnabled && <Button type="button"
                                            variant="outline-warning" size="sm" className="mt-2"
                                            disabled={busyUserId !== null || isRefreshing}
                                            aria-label={`Kétfaktoros helyreállítás: ${u.name} (${u.email})`}
                                            onClick={() => setRecoveryTarget(u)}>Kétfaktoros helyreállítás</Button>}
                                    </td>
                                </tr>
                            )
                        })
                        )}
                    </tbody>
                </Table>
            </div>
            <ListNavigation list={list} label="Felhasználók" disabled={busyUserId !== null} />
            {recoveryTarget && <TotpRecoveryDialog target={recoveryTarget} onCancel={() => setRecoveryTarget(null)}
                onSuccess={() => {
                    setUsers(previous => previous.map(user => user.userId === recoveryTarget.userId
                        ? { ...user, totpEnabled: false } : user));
                    setRecoveryTarget(null);
                    setMessage({ type: 'success', text: 'A kétfaktoros hozzáférés helyreállítva.' });
                    window.dispatchEvent(new Event('adminActionOccurred'));
                }} />}
        </div>
    );
};

export default UserManagement;
