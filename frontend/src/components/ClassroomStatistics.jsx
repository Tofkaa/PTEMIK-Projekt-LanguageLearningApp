import UiIcon from './UiIcon';
import { useState } from 'react';
import { Tab, Tabs, Card, Button, Badge, Row, Col, ListGroup, Table, ProgressBar } from 'react-bootstrap';
import { formatToLocalTimestamp } from '../utils/dateUtils';
import ExercisePreviewCard from './ExercisePreviewCard';
import LanguageText from './LanguageText';
import ProfileLink from './profile/ProfileLink';
import LearningFeedback from './LearningFeedback';

/** Presentation and export of already authorized classroom read models. */
export default function ClassroomStatistics({ stats, advancedStats, classroomName }) {
    const [expandedMistakeIndex, setExpandedMistakeIndex] = useState(null);
    const [exportError, setExportError] = useState('');
    const toggleMistakePreview = index => {
        setExpandedMistakeIndex(prev => (prev === index ? null : index));
    };
    const getHeatmapColor = score => {
        if (score === null || score === undefined) return 'bg-secondary bg-opacity-25 text-muted';
        if (score >= 80) return 'bg-success text-light fw-bold';
        if (score >= 50) return 'bg-warning text-dark fw-bold';
        return 'bg-danger text-light fw-bold';
    };

    const exportToCSV = () => {
        if (!advancedStats || !advancedStats.heatmapData || advancedStats.heatmapData.length === 0) {
            setExportError('Nincs exportálható adat.');
            return;
        }
        setExportError('');

        // CSV Fejléc összeállítása (Európai szabvány szerint pontosvesszővel elválasztva az Excelhez)
        const headers = ['Diák Neve', ...advancedStats.assignmentHeaders.map(h => h.title)];
        let csvContent = headers.join(';') + '\n';

        // Sorok (Diákok és pontszámaik)
        advancedStats.heatmapData.forEach(row => {
            const rowData = [row.studentName]; // Első oszlop a név

            advancedStats.assignmentHeaders.forEach(header => {
                const score = row.scores[header.assignmentId];
                rowData.push(score !== null ? `${score}%` : 'Nincs beadva');
            });

            csvContent += rowData.join(';') + '\n';
        });

        // UTF-8 BOM hozzáadása, hogy az Excel helyesen kezelje a magyar ékezeteket
        const bom = new Uint8Array([0xef, 0xbb, 0xbf]);
        const blob = new Blob([bom, csvContent], { type: 'text/csv;charset=utf-8;' });

        // Letöltés triggerelése egy láthatatlan linkkel
        const link = document.createElement('a');
        const url = URL.createObjectURL(blob);
        link.setAttribute('href', url);
        link.setAttribute('download', `${classroomName.replace(/\s+/g, '_')}_Statisztika.csv`);
        link.style.visibility = 'hidden';

        document.body.appendChild(link);
        link.click();
        document.body.removeChild(link);
    };

    return (
        <>
            <LearningFeedback error={exportError} onDismiss={() => setExportError('')} />
            {stats && advancedStats && (
                <div className="mt-4">
                    <h2 className="h4">Osztálystatisztikák</h2>
                    <Tabs
                        id="teacher-statistics-tabs"
                        aria-label="Osztálystatisztikák nézetei"
                        defaultActiveKey="overview"
                        className="mb-3 border-secondary custom-dark-tabs small"
                    >
                        {/* DEFAULT OVERVIEW */}
                        <Tab eventKey="overview" title="Áttekintés">
                            <Row className="mb-4 text-center mt-3">
                                <Col md={6}>
                                    <Card className="bg-dark border-info p-3">
                                        <h3 className="h6 text-secondary">Osztályterem Átlag</h3>
                                        <p className="h2 text-info fw-bold">{stats.classAverage}%</p>
                                    </Card>
                                </Col>
                                <Col md={6}>
                                    <Card className="bg-dark border-success p-3">
                                        <h3 className="h6 text-secondary">Kiadott feladatok</h3>
                                        <p className="h2 text-success fw-bold">{stats.totalAssignments} db</p>
                                    </Card>
                                </Col>
                            </Row>

                            <Card className="bg-dark text-light border-secondary shadow-lg">
                                <Card.Header className="bg-dark border-secondary fw-bold text-primary">
                                    <h3 className="h6 m-0">Diákok Aggregált Teljesítménye</h3>
                                </Card.Header>
                                <div
                                    className="table-responsive"
                                    role="region"
                                    tabIndex={0}
                                    aria-label="Diákok aggregált teljesítménye, görgethető táblázat"
                                >
                                    <Table hover variant="dark" className="classroom-statistics-table m-0">
                                        <caption className="visually-hidden">Diákok aggregált teljesítménye</caption>
                                        <thead>
                                            <tr className="text-secondary">
                                                <th scope="col">Diák Neve</th>
                                                <th scope="col" className="text-center">
                                                    Befejezett
                                                </th>
                                                <th scope="col" className="text-center">
                                                    Haladás
                                                </th>
                                                <th scope="col" className="text-center">
                                                    Átlagpont
                                                </th>
                                                <th scope="col">Utolsó Aktivitás</th>
                                            </tr>
                                        </thead>
                                        <tbody>
                                            {stats.studentProgress.map((s, idx) => (
                                                <tr key={idx} className="align-middle">
                                                    <th scope="row" className="fw-normal">
                                                        <ProfileLink
                                                            userId={s.studentId}
                                                            name={s.studentName}
                                                            picture={s.studentPictureUrl}
                                                        />
                                                        <div className="small text-secondary">{s.studentEmail}</div>
                                                    </th>
                                                    <td className="text-center">
                                                        <span aria-hidden="true">
                                                            {s.completedCount} / {stats.totalAssignments}
                                                        </span>
                                                        <span className="visually-hidden">
                                                            Összesen {stats.totalAssignments}{' feladatból '}
                                                            {s.completedCount} befejezett
                                                        </span>
                                                    </td>
                                                    <td className="text-center" style={{ width: '150px' }}>
                                                        <ProgressBar style={{ height: '8px' }}>
                                                            <ProgressBar
                                                                now={
                                                                    stats.totalAssignments > 0
                                                                        ? (s.completedCount / stats.totalAssignments) *
                                                                          100
                                                                        : 0
                                                                }
                                                                aria-label={`${s.studentName} haladása`}
                                                                aria-valuetext={`Összesen ${stats.totalAssignments} feladatból ${s.completedCount} befejezett`}
                                                                variant="info"
                                                            />
                                                        </ProgressBar>
                                                    </td>
                                                    <td className="text-center">
                                                        <Badge
                                                            bg={
                                                                s.averageScore >= 80
                                                                    ? 'success'
                                                                    : s.averageScore >= 50
                                                                      ? 'warning'
                                                                      : 'danger'
                                                            }
                                                            className="fs-6"
                                                        >
                                                            {s.averageScore}%
                                                        </Badge>
                                                    </td>
                                                    <td className="text-secondary small">
                                                        {s.lastActivity !== 'Nincs adat'
                                                            ? formatToLocalTimestamp(s.lastActivity)
                                                            : 'Még nem kezdte el'}
                                                    </td>
                                                </tr>
                                            ))}
                                        </tbody>
                                    </Table>
                                </div>
                            </Card>
                        </Tab>

                        {/* HEATMAP */}
                        <Tab eventKey="heatmap" title="Nehézségi Hőtérkép">
                            <Card className="bg-dark text-light border-secondary shadow-lg mt-3">
                                <Card.Header className="bg-dark border-secondary d-flex justify-content-between align-items-center">
                                    <h3 className="h6 m-0 fw-bold text-warning">Teljesítmény Mátrix</h3>
                                    <Button
                                        variant="outline-success"
                                        size="sm"
                                        onClick={exportToCSV}
                                        className="fw-bold d-flex align-items-center gap-2"
                                    >
                                        <span>
                                            <UiIcon name="download" />
                                        </span>{' CSV Export'}
                                    </Button>
                                </Card.Header>
                                <div
                                    className="table-responsive"
                                    role="region"
                                    tabIndex={0}
                                    aria-label="Teljesítménymátrix, görgethető táblázat"
                                >
                                    <Table
                                        bordered
                                        variant="dark"
                                        className="classroom-heatmap m-0 text-center align-middle"
                                        style={{ minWidth: '800px' }}
                                    >
                                        <caption className="visually-hidden">Tanulók feladatonkénti eredményei</caption>
                                        {/* X-plane: Assignment names */}
                                        <thead className="border-bottom border-2 border-info bg-black bg-opacity-50">
                                            <tr>
                                                <th
                                                    scope="col"
                                                    className="text-start text-info text-uppercase p-3 border-end border-2 border-info"
                                                    style={{ minWidth: '220px' }}
                                                >
                                                    Diák \ Feladat
                                                </th>
                                                {advancedStats.assignmentHeaders.map(header => (
                                                    <th
                                                        scope="col"
                                                        key={header.assignmentId}
                                                        title={header.title}
                                                        className="text-light p-3"
                                                    >
                                                        <div className="heatmap-assignment-title">{header.title}</div>
                                                    </th>
                                                ))}
                                            </tr>
                                        </thead>

                                        {/* Y-plane and data: Student names and the percentages */}
                                        <tbody>
                                            {advancedStats.heatmapData.map((row, idx) => (
                                                <tr key={idx}>
                                                    <th
                                                        scope="row"
                                                        className="text-start fw-bold text-light bg-black bg-opacity-25 p-3 border-end border-2 border-info"
                                                    >
                                                        <ProfileLink
                                                            userId={row.studentId}
                                                            name={row.studentName}
                                                            picture={row.studentPictureUrl}
                                                        />
                                                    </th>

                                                    {advancedStats.assignmentHeaders.map(header => {
                                                        const score = row.scores[header.assignmentId];
                                                        const hasScore =
                                                            typeof score === 'number' && Number.isFinite(score);
                                                        return (
                                                            <td
                                                                key={header.assignmentId}
                                                                className={`p-0 ${getHeatmapColor(score)}`}
                                                            >
                                                                <div className="p-3 w-100 h-100 d-flex align-items-center justify-content-center">
                                                                    {hasScore ? `${score}%` : 'Nincs beadva'}
                                                                </div>
                                                            </td>
                                                        );
                                                    })}
                                                </tr>
                                            ))}
                                            {advancedStats.heatmapData.length === 0 && (
                                                <tr>
                                                    <td
                                                        colSpan={advancedStats.assignmentHeaders.length + 1}
                                                        className="text-muted py-4"
                                                    >
                                                        Nincsenek adatok a hőtérképhez.
                                                    </td>
                                                </tr>
                                            )}
                                        </tbody>
                                    </Table>
                                </div>
                            </Card>
                        </Tab>

                        <Tab eventKey="mistakes" title="Gyakori Hibák">
                            <Card className="bg-dark text-light border-secondary shadow-lg mt-3">
                                <Card.Header className="bg-dark border-secondary fw-bold text-danger">
                                    <h3 className="h6 m-0">Top 5 Leggyakrabban Elrontott Kérdés</h3>
                                </Card.Header>
                                <ListGroup variant="flush">
                                    {advancedStats.topMistakes.length === 0 ? (
                                        <ListGroup.Item className="bg-dark text-light text-center py-4 border-0">
                                            Még nincsenek rögzített hibák az osztályban.
                                        </ListGroup.Item>
                                    ) : (
                                        advancedStats.topMistakes.map((mistake, idx) => (
                                            <ListGroup.Item
                                                key={idx}
                                                className="bg-dark text-light border-secondary p-3"
                                            >
                                                {/* TITLES AND BUTTONS */}
                                                <div className="d-flex flex-wrap gap-3 justify-content-between align-items-center">
                                                    <div className="d-flex flex-wrap align-items-center gap-3">
                                                        <div className="fs-4 fw-bold text-secondary">#{idx + 1}</div>
                                                        <div>
                                                            <div className="fw-bold">
                                                                <LanguageText
                                                                    text={mistake.question}
                                                                    lang={
                                                                        mistake.exercise?.content?.questionLang || 'hu'
                                                                    }
                                                                    parts={mistake.exercise?.content?.questionParts}
                                                                />
                                                            </div>
                                                            <div className="small text-info mt-1">
                                                                <span className="text-secondary">Forrás:</span>{' '}
                                                                {mistake.assignmentTitle}
                                                            </div>
                                                        </div>
                                                    </div>
                                                    <div className="d-flex flex-wrap align-items-center gap-3">
                                                        <Badge bg="danger" pill className="fs-6 px-3 py-2">
                                                            {mistake.mistakeCount} rontott válasz
                                                        </Badge>
                                                        {mistake.exercise && (
                                                            <Button
                                                                aria-label={`${expandedMistakeIndex === idx ? 'elrejtés' : 'előnézet'}: ${mistake.assignmentTitle}, ${idx + 1}. hibacsoport`}
                                                                aria-expanded={expandedMistakeIndex === idx}
                                                                aria-controls={
                                                                    expandedMistakeIndex === idx
                                                                        ? `teacher-mistake-preview-${idx}`
                                                                        : undefined
                                                                }
                                                                variant="link"
                                                                size="sm"
                                                                className="text-info p-0 text-decoration-none"
                                                                onClick={() => toggleMistakePreview(idx)}
                                                            >
                                                                {expandedMistakeIndex === idx ? (
                                                                    'elrejtés'
                                                                ) : (
                                                                    <>
                                                                        előnézet
                                                                        <UiIcon name="eye" />
                                                                    </>
                                                                )}
                                                            </Button>
                                                        )}
                                                    </div>
                                                </div>

                                                {/* EXPANDABLE PREVIEW */}
                                                {expandedMistakeIndex === idx && mistake.exercise && (
                                                    <div id={`teacher-mistake-preview-${idx}`} className="mt-3">
                                                        <ExercisePreviewCard
                                                            exercise={mistake.exercise}
                                                            serverCorrectAnswer={mistake.serverCorrectAnswer}
                                                        />
                                                    </div>
                                                )}
                                            </ListGroup.Item>
                                        ))
                                    )}
                                </ListGroup>
                            </Card>
                        </Tab>
                    </Tabs>
                </div>
            )}
        </>
    );
}
