import UiIcon from '../UiIcon';
import useCursorList from '../../hooks/useCursorList';
import ProfileLink from '../profile/ProfileLink';
import ListNavigation from '../ListNavigation';
import ListToolbar from '../ListToolbar';
import React, { useState } from 'react';
import { Table, Badge, Button, Spinner, Form, Modal } from 'react-bootstrap';
import { adminApi } from '../../services/adminApi';
import LearningFeedback from '../LearningFeedback';
import { CHANGE_REASONS } from './accountChangeReasons';

const ClassroomManager = () => {
    const [query, setQuery] = useState('');
    const [direction, setDirection] = useState('ASC');
    const list = useCursorList(adminApi.getAllClassrooms, { q: query, direction });
    const { visibleItems: classrooms, setItems: setClassrooms, isLoading } = list;
    const [message, setMessage] = useState({ text: '', type: '' });
    const [statusBusy, setStatusBusy] = useState(false);
    const [transfer, setTransfer] = useState(null);
    const [successorId, setSuccessorId] = useState('');
    const [reason, setReason] = useState('');
    const [transferError, setTransferError] = useState('');

    const submitTransfer = async event => {
        event.preventDefault();
        if (!transfer || !Object.hasOwn(CHANGE_REASONS, reason) || statusBusy) return;
        setStatusBusy(true);
        setTransferError('');
        try {
            await adminApi.reassignClassroom(transfer.classroomId, {
                expectedTeacherId: transfer.teacherId,
                successorId: successorId.trim(),
                reason,
            });
            setTransfer(null);
            setMessage({ text: 'Az osztályterem átadása sikerült.', type: 'success' });
            list.reload();
            window.dispatchEvent(new Event('adminActionOccurred'));
        } catch (error) {
            setTransferError(error.response?.data?.message || 'Az osztályterem átadása sikertelen.');
        } finally {
            setStatusBusy(false);
        }
    };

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
                                    {c.active && (
                                        <Button
                                            size="sm"
                                            variant="outline-info"
                                            className="me-2"
                                            disabled={statusBusy || list.pending}
                                            onClick={() => {
                                                setSuccessorId('');
                                                setReason('');
                                                setTransferError('');
                                                setTransfer(c);
                                            }}
                                        >
                                            Átadás
                                        </Button>
                                    )}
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
            {transfer && (
                <Modal show centered onHide={statusBusy ? undefined : () => setTransfer(null)}
                    aria-labelledby="classroom-transfer-title" contentClassName="bg-dark text-light">
                    <Form onSubmit={submitTransfer}>
                        <Modal.Header closeButton={!statusBusy} closeVariant="white" closeLabel="Bezárás">
                            <Modal.Title id="classroom-transfer-title">Osztályterem átadása</Modal.Title>
                        </Modal.Header>
                        <Modal.Body>
                            <p>{transfer.name}</p>
                            {transferError && <p role="alert">{transferError}</p>}
                            <Form.Group controlId="classroom-transfer-teacher" className="mb-3">
                                <Form.Label>Átvevő tanár UUID-ja</Form.Label>
                                <Form.Control required value={successorId} disabled={statusBusy}
                                    pattern="[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}"
                                    onChange={event => setSuccessorId(event.target.value)} />
                                <Form.Text>Aktív, megerősített tanári fiók azonosítója.</Form.Text>
                            </Form.Group>
                            <Form.Group controlId="classroom-transfer-reason">
                                <Form.Label>Indoklás</Form.Label>
                                <Form.Select required value={reason} disabled={statusBusy}
                                    onChange={event => setReason(event.target.value)}>
                                    <option value="">Válassz indoklást</option>
                                    {Object.entries(CHANGE_REASONS).map(([code, label]) => (
                                        <option key={code} value={code}>{label}</option>
                                    ))}
                                </Form.Select>
                            </Form.Group>
                        </Modal.Body>
                        <Modal.Footer>
                            <Button type="submit" disabled={statusBusy || !successorId || !reason}>Osztály átadása</Button>
                        </Modal.Footer>
                    </Form>
                </Modal>
            )}
        </div>
    );
};

export default ClassroomManager;
