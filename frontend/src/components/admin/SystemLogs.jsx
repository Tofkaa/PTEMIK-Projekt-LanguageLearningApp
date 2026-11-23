import UiIcon from '../UiIcon';
import useCursorList from '../../hooks/useCursorList';
import ListNavigation from '../ListNavigation';
import ListToolbar from '../ListToolbar';
import React, { useState, useEffect } from 'react';
import { Table, Badge, Spinner, Card } from 'react-bootstrap';
import { adminApi } from '../../services/adminApi';
import { formatToLocalTimestamp } from '../../utils/dateUtils';
import { editorAuditLabels } from '../../utils/editorAuditLabels';

const SystemLogs = () => {
    const [query, setQuery] = useState('');
    const [direction, setDirection] = useState('DESC');
    const list = useCursorList(adminApi.getSystemLogs, { q: query, direction });
    const { visibleItems: logs, isLoading } = list;

    useEffect(() => {
        window.addEventListener('adminActionOccurred', list.reload);
        return () => window.removeEventListener('adminActionOccurred', list.reload);
    }, [list.reload]);

    // Kibővített színkódolás a különböző akciótípusokhoz
    const getActionBadge = actionType => {
        if (editorAuditLabels[actionType])
            return (
                <Badge bg="info" text="dark" className="text-wrap">
                    {editorAuditLabels[actionType]}
                </Badge>
            );
        switch (actionType) {
            // Felhasználók
            case 'USER_BANNED':
                return (
                    <Badge bg="danger" className="shadow-sm">
                        FELFÜGGESZTÉS <UiIcon name="ban" />
                    </Badge>
                );
            case 'USER_UNBANNED':
                return (
                    <Badge bg="success" className="shadow-sm">
                        VISSZAÁLLÍTÁS <UiIcon name="refresh" />
                    </Badge>
                );
            case 'ROLE_CHANGED':
                return (
                    <Badge bg="warning" text="dark" className="shadow-sm">
                        JOGOSULTSÁG <UiIcon name="shield" />
                    </Badge>
                );
            case 'TOTP_RECOVERY':
                return (
                    <Badge bg="warning" text="dark">
                        Kétfaktoros helyreállítás
                    </Badge>
                );
            case 'TOTP_OPERATOR_RECOVERY':
                return (
                    <Badge bg="warning" text="dark">
                        Üzemeltetői kétfaktoros helyreállítás
                    </Badge>
                );

            // Tananyag CMS - Új elemek (Import)
            case 'CURRICULUM_IMPORTED':
            case 'LESSON_IMPORTED':
            case 'EXERCISE_IMPORTED':
                return (
                    <Badge bg="info" text="dark" className="shadow-sm">
                        TARTALOM IMPORT <UiIcon name="download" />
                    </Badge>
                );

            // Tananyag CMS - Soft Delete
            case 'TOPIC_SUSPENDED':
            case 'LESSON_SUSPENDED':
            case 'EXERCISE_SUSPENDED':
                return (
                    <Badge bg="danger" className="shadow-sm">
                        TARTALOM LETILTVA <UiIcon name="ban" />
                    </Badge>
                );
            case 'TOPIC_RESTORED':
            case 'LESSON_RESTORED':
            case 'EXERCISE_RESTORED':
                return (
                    <Badge bg="success" className="shadow-sm">
                        TARTALOM VISSZAÁLLÍTVA <UiIcon name="refresh" />
                    </Badge>
                );

            // Kitüntetések
            case 'ACHIEVEMENT_IMPORTED':
                return (
                    <Badge bg="info" text="dark" className="shadow-sm">
                        KITÜNTETÉS IMPORT <UiIcon name="download" />
                    </Badge>
                );
            case 'ACHIEVEMENT_SUSPENDED':
                return (
                    <Badge bg="danger" className="shadow-sm">
                        KITÜNTETÉS LETILTVA <UiIcon name="ban" />
                    </Badge>
                );
            case 'ACHIEVEMENT_RESTORED':
                return (
                    <Badge bg="success" className="shadow-sm">
                        KITÜNTETÉS VISSZAÁLLÍTVA <UiIcon name="refresh" />
                    </Badge>
                );

            case 'REWARD_ITEM_CREATED':
                return (
                    <Badge bg="info" text="dark">
                        Bolti elem létrehozva
                    </Badge>
                );
            case 'REWARD_ITEM_UPDATED':
                return (
                    <Badge bg="info" text="dark">
                        Bolti elem módosítva
                    </Badge>
                );
            case 'REWARD_ITEM_SUSPENDED':
                return <Badge bg="danger">Bolti elem felfüggesztve</Badge>;
            case 'REWARD_ITEM_RESTORED':
                return <Badge bg="success">Bolti elem visszaállítva</Badge>;

            // Osztálytermek
            case 'CLASSROOM_BANNED':
                return (
                    <Badge bg="danger" className="shadow-sm">
                        OSZTÁLY FELFÜGGESZTVE <UiIcon name="ban" />
                    </Badge>
                );
            case 'CLASSROOM_RESTORED':
                return (
                    <Badge bg="success" className="shadow-sm">
                        OSZTÁLY VISSZAÁLLÍTVA <UiIcon name="refresh" />
                    </Badge>
                );

            default:
                return (
                    <Badge bg="secondary" className="shadow-sm system-action-badge">
                        {String(actionType || '')
                            .split('_')
                            .map((part, index) => (
                                <span key={index}>
                                    {index > 0 && (
                                        <>
                                            _<wbr />
                                        </>
                                    )}
                                    {part}
                                </span>
                            ))}
                    </Badge>
                );
        }
    };

    if (isLoading) {
        return (
            <div role="status" className="text-center py-5">
                <Spinner animation="border" variant="light" aria-hidden="true" /> Rendszernapló betöltése…
            </div>
        );
    }

    return (
        <Card className="bg-dark border-secondary shadow-lg">
            <Card.Body className="p-3">
                <ListToolbar
                    list={list}
                    label="Rendszernapló"
                    query={query}
                    setQuery={setQuery}
                    direction={direction}
                    setDirection={setDirection}
                    searchLabel="Rendszernapló keresése szöveg vagy teljes UUID alapján"
                    placeholder="Szöveg vagy teljes UUID…"
                />

                <div
                    role="region"
                    aria-label="Rendszernapló, görgethető táblázat"
                    tabIndex={0}
                    className="table-responsive custom-scrollbar"
                    style={{ maxHeight: '600px' }}
                >
                    <Table
                        hover
                        variant="dark"
                        className="admin-data-table m-0 align-middle border-secondary"
                        style={{ borderCollapse: 'separate', borderSpacing: 0 }}
                    >
                        <caption className="visually-hidden">
                            Adminisztrációs események időpontja, végrehajtója és részletei
                        </caption>
                        <thead className="position-sticky top-0 bg-dark" style={{ zIndex: 1 }}>
                            <tr>
                                <th scope="col" className="text-secondary border-secondary py-3 px-4">
                                    Időpont
                                </th>
                                <th scope="col" className="text-secondary border-secondary py-3">
                                    Adminisztrátor
                                </th>
                                <th scope="col" className="text-secondary border-secondary py-3">
                                    Művelet
                                </th>
                                <th scope="col" className="text-secondary border-secondary py-3 px-4">
                                    Részletek
                                </th>
                            </tr>
                        </thead>
                        <tbody>
                            {logs.length === 0 ? (
                                <tr>
                                    <td colSpan="4" className="text-center text-secondary py-5">
                                        {list.pending ? 'Betöltés…' : 'Még nincsenek rögzített események a naplóban.'}
                                    </td>
                                </tr>
                            ) : (
                                logs.map(log => (
                                    <tr key={log.logId}>
                                        <td className="text-light px-4 small" style={{ whiteSpace: 'nowrap' }}>
                                            {formatToLocalTimestamp(log.loggedAt)}
                                        </td>
                                        <td>
                                            {log.actionType === 'TOTP_OPERATOR_RECOVERY' ? (
                                                <div className="fw-bold text-light">Helyi üzemeltető</div>
                                            ) : (
                                                <>
                                                    <div className="fw-bold text-light">
                                                        {log.admin?.name || 'Ismeretlen'}
                                                    </div>
                                                    <div className="text-secondary small">{log.admin?.email}</div>
                                                </>
                                            )}
                                        </td>
                                        <td>{getActionBadge(log.actionType)}</td>
                                        <td className="text-light px-4 small">{log.details}</td>
                                    </tr>
                                ))
                            )}
                        </tbody>
                    </Table>
                </div>
                <ListNavigation list={list} label="Rendszernapló" />
            </Card.Body>
        </Card>
    );
};

export default SystemLogs;
