import UiIcon from '../UiIcon';
import useCursorList from '../../hooks/useCursorList';
import ProfileLink from '../profile/ProfileLink';
import ListNavigation from '../ListNavigation';
import ListToolbar from '../ListToolbar';
import React, { useState } from 'react';
import { Table, Badge, Button, Spinner } from 'react-bootstrap';
import { adminApi } from '../../services/adminApi';
import LearningFeedback from '../LearningFeedback';

const ClassroomManager = () => {
    const [query, setQuery] = useState('');
    const [direction, setDirection] = useState('ASC');
    const list = useCursorList(adminApi.getAllClassrooms, { q: query, direction });
    const { visibleItems: classrooms, setItems: setClassrooms, isLoading } = list;
    const [message, setMessage] = useState({ text: '', type: '' });
    const [statusBusy, setStatusBusy] = useState(false);

    const handleStatusToggle = async (id, currentStatus) => {
        if (statusBusy || list.pending) return;
        const nextStatus = !currentStatus;
        if (window.confirm(`Biztosan ${nextStatus ? 'visszaállítod' : 'felfüggeszted'} ezt az osztálytermet?`)) {
            setStatusBusy(true);
            try {
                await adminApi.toggleClassroomStatus(id, nextStatus);
                setMessage({ text: 'Státusz sikeresen frissítve.', type: 'success' });
                window.dispatchEvent(new Event('adminActionOccurred'));
                setClassrooms(previous =>
                    previous.map(classroom =>
                        classroom.classroomId === id ? { ...classroom, active: nextStatus } : classroom
                    )
                );
            } catch (error) {
                setMessage({ text: 'Hiba történt a művelet során.', type: 'danger' }, error);
            } finally {
                setStatusBusy(false);
            }
        }
    };

    if (isLoading)
        return (
            <div role="status" className="text-center py-5">
                <Spinner animation="border" variant="primary" aria-hidden="true" /> Osztálytermek betöltése…
            </div>
        );

    return (
        <div>
            <LearningFeedback
                onDismiss={() => setMessage({ text: '', type: '' })}
                error={message.type === 'danger' ? message.text : ''}
                feedback={message.type === 'success' ? { type: 'success', msg: message.text } : null}
            />
            <ListToolbar
                list={list}
                label="Osztálytermek"
                query={query}
                setQuery={setQuery}
                direction={direction}
                setDirection={setDirection}
                disabled={statusBusy}
                searchLabel="Osztálytermek keresése név, kód vagy teljes UUID alapján"
                placeholder="Név, kód vagy teljes UUID…"
            />
            <div
                role="region"
                tabIndex={0}
                aria-label="Osztálytermek, görgethető táblázat"
                aria-busy={list.pending}
                className="table-responsive"
            >
                <Table hover variant="dark" className="admin-data-table border-secondary align-middle">
                    <caption className="visually-hidden">Osztálytermek moderációja</caption>
                    <thead className="bg-black bg-opacity-25">
                        <tr className="text-secondary">
                            <th scope="col">Név & Tanár</th>
                            <th scope="col">Kód</th>
                            <th scope="col" className="text-center">
                                Státusz
                            </th>
                            <th scope="col" className="text-end">
                                Műveletek
                            </th>
                        </tr>
                    </thead>
                    <tbody>
                        {classrooms.map(c => (
                            <tr key={c.classroomId} className={!c.active ? 'bg-danger bg-opacity-10' : ''}>
                                <td>
                                    <div className="fw-bold text-light">{c.name}</div>
                                    <div className="text-secondary small">
                                        {'Tanár: '}
                                        <ProfileLink
                                            userId={c.teacherId}
                                            name={c.teacherName}
                                            picture={c.teacherPictureUrl}
                                            available={c.teacherAvailable}
                                        />{' ('}{c.teacherEmail})
                                    </div>
                                </td>
                                <td>
                                    <code className="text-info">{c.inviteCode}</code>
                                </td>
                                <td className="text-center">
                                    <Badge bg={c.active ? 'success' : 'danger'}>{c.active ? 'Aktív' : 'Tiltott'}</Badge>
                                </td>
                                <td className="text-end">
                                    <Button
                                        variant={c.active ? 'outline-danger' : 'outline-success'}
                                        size="sm"
                                        className="rounded-pill px-3 fw-bold d-flex align-items-center gap-2 ms-auto"
                                        aria-label={`${c.active ? 'Letiltás' : 'Visszaállítás'}: ${c.name}, ${c.teacherName}`}
                                        aria-disabled={statusBusy || list.pending}
                                        onClick={() => handleStatusToggle(c.classroomId, c.active)}
                                    >
                                        <UiIcon name={c.active ? 'ban' : 'refresh'} />{' '}
                                        {c.active ? 'Letiltás' : 'Visszaállítás'}
                                    </Button>
                                </td>
                            </tr>
                        ))}
                    </tbody>
                </Table>
            </div>
            <ListNavigation list={list} label="Osztálytermek" disabled={statusBusy} />
        </div>
    );
};

export default ClassroomManager;
