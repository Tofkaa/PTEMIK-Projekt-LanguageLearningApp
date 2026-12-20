import { lessonSearchValues, exerciseSearchValues } from '../../utils/listSearchValues';
import { useState } from 'react';
import { Badge, Button } from 'react-bootstrap';
import { adminApi } from '../../services/adminApi';
import useCursorList from '../../hooks/useCursorList';
import ListNavigation from '../ListNavigation';
import ListToolbar from '../ListToolbar';
import { exerciseTypeLabel } from '../../utils/exerciseTypeLabel';
import LanguageText from '../LanguageText';

export default function CurriculumChildren({
    kind,
    id,
    revision,
    onStatus,
    onPreview,
    disabled,
    parentTitle,
    path = [],
    onWork,
    clipboard,
    clipboardBusy,
    onCopyOrCut,
    onPaste,
}) {
    const [query, setQuery] = useState('');
    const [expanded, setExpanded] = useState(null);
    const exercises = kind === 'exercises';
    const list = useCursorList(
        (params, signal) => (exercises ? adminApi.getExercises : adminApi.getLessons)(id, params, signal),
        { q: query },
        [kind, id, revision],
        exercises ? exerciseSearchValues : lessonSearchValues
    );
    const label = exercises ? 'Feladatok' : 'Leckék';
    const changeStatus = async (itemId, title, active) => {
        if (disabled) return;
        const changed = await onStatus(itemId, exercises ? 'Feladat' : 'Lecke', title, active);
        if (changed)
            list.setItems(previous =>
                previous.map(row =>
                    (exercises ? row.exerciseId : row.lessonId) === itemId ? { ...row, active: !row.active } : row
                )
            );
    };
    return (
        <div className="cms-children">
            <ListToolbar
                list={list}
                label={label}
                query={query}
                setQuery={setQuery}
                disabled={disabled}
                searchLabel={`${label} keresése név, tartalom vagy teljes UUID alapján`}
                placeholder="Név, tartalom vagy teljes UUID…"
            />
            {list.items.map((item, index) => {
                const itemId = exercises ? item.exerciseId : item.lessonId;
                const title = exercises ? `${parentTitle}, ${(list.page - 1) * 25 + index + 1}. feladat` : item.title;
                return (
                    <div
                        key={itemId}
                        className={`${exercises ? 'cms-exercise' : 'cms-lesson'} ${!item.active ? 'cms-inactive' : ''}`}
                    >
                        <div className={exercises ? 'cms-exercise-row' : 'cms-lesson-heading'}>
                            {exercises ? (
                                <div className="cms-exercise-copy">
                                    <div className="cms-exercise-meta">
                                        <span>{(list.page - 1) * 25 + index + 1}. feladat</span>
                                        <Badge bg="info" text="dark">
                                            {exerciseTypeLabel(item.type)}
                                        </Badge>
                                        <span>
                                            {{ EASY: 'Könnyű', MEDIUM: 'Közepes', HARD: 'Nehéz' }[item.difficulty] ||
                                                item.difficulty}
                                        </span>
                                    </div>
                                    <div className="cms-question">
                                        <LanguageText
                                            text={item.question}
                                            lang={item.questionLang || 'hu'}
                                            parts={item.questionParts}
                                        />
                                    </div>
                                </div>
                            ) : (
                                <h6 className="cms-title">
                                    <Button
                                        variant="link"
                                        className="cms-expand"
                                        aria-label={title}
                                        aria-controls={`lesson-${itemId}`}
                                        aria-expanded={expanded === itemId}
                                        onClick={() => setExpanded(expanded === itemId ? null : itemId)}
                                    >
                                        <span className="cms-chevron" aria-hidden="true">
                                            {expanded === itemId ? '⌄' : '›'}
                                        </span>
                                        <span className="cms-lesson-number" aria-hidden="true">
                                            {item.orderIndex ?? index + 1}
                                        </span>
                                        {title}
                                    </Button>
                                </h6>
                            )}
                            <div className="cms-actions">
                                {!item.active && <Badge bg="danger">Felfüggesztve</Badge>}
                                {exercises && (
                                    <Button
                                        variant="outline-info"
                                        size="sm"
                                        aria-label={`Megtekintés: ${title}`}
                                        onClick={() => onPreview(item)}
                                    >
                                        Megtekintés
                                    </Button>
                                )}
                                {onWork && (
                                    <Button
                                        variant="outline-info"
                                        size="sm"
                                        disabled={disabled}
                                        onClick={() =>
                                            onWork({
                                                level: exercises ? 'EXERCISE' : 'LESSON',
                                                id: itemId,
                                                ...(exercises ? { lessonId: id } : { topicId: id }),
                                                path: [
                                                    ...path,
                                                    exercises ? `${(list.page - 1) * 25 + index + 1}. feladat` : title,
                                                ],
                                            })
                                        }
                                    >
                                        {exercises ? 'Feladat szerkesztése' : 'Lecke szerkesztése'}
                                    </Button>
                                )}
                                {exercises && onCopyOrCut && (
                                    <>
                                        <Button
                                            variant="outline-secondary"
                                            size="sm"
                                            disabled={disabled || clipboardBusy}
                                            aria-label={`Feladat másolása: ${title}`}
                                            onClick={() => onCopyOrCut(item, 'COPY', id, path)}
                                        >
                                            Másolás
                                        </Button>
                                        <Button
                                            variant="outline-secondary"
                                            size="sm"
                                            disabled={disabled || clipboardBusy}
                                            aria-label={`Feladat kivágása: ${title}`}
                                            onClick={() => onCopyOrCut(item, 'MOVE', id, path)}
                                        >
                                            Kivágás
                                        </Button>
                                    </>
                                )}
                                <Button
                                    variant={item.active ? 'outline-danger' : 'outline-success'}
                                    size="sm"
                                    aria-disabled={disabled}
                                    aria-label={`${item.active ? 'Felfüggesztés' : 'Visszaállítás'}: ${title}`}
                                    onClick={() => changeStatus(itemId, title, item.active)}
                                >
                                    {item.active ? 'Felfüggesztés' : 'Visszaállítás'}
                                </Button>
                            </div>
                        </div>
                        {!exercises && expanded === itemId && (
                            <div id={`lesson-${itemId}`} className="cms-lesson-body">
                                {onWork && (
                                    <div className="admin-editor-actions my-3">
                                        <h6 className="mb-0 me-auto">Feladatok · {item.title}</h6>
                                        <Button
                                            size="sm"
                                            variant="info"
                                            onClick={() =>
                                                onWork({
                                                    level: 'EXERCISE',
                                                    lessonId: itemId,
                                                    path: [...path, item.title],
                                                })
                                            }
                                        >
                                            Új feladat ebbe a leckébe
                                        </Button>
                                        {clipboard &&
                                            (clipboard.mode === 'COPY' || clipboard.sourceLessonId !== itemId) && (
                                                <Button
                                                    size="sm"
                                                    variant="outline-info"
                                                    disabled={disabled || clipboardBusy}
                                                    onClick={() => onPaste(itemId, item.title)}
                                                >
                                                    Beillesztés ebbe a leckébe
                                                </Button>
                                            )}
                                    </div>
                                )}
                                <CurriculumChildren
                                    kind="exercises"
                                    id={itemId}
                                    revision={revision}
                                    path={[...path, item.title]}
                                    onWork={onWork}
                                    clipboardBusy={clipboardBusy}
                                    onCopyOrCut={onCopyOrCut}
                                    parentTitle={item.title}
                                    onStatus={onStatus}
                                    onPreview={onPreview}
                                    disabled={disabled}
                                />
                            </div>
                        )}
                    </div>
                );
            })}
            {!list.pending && list.items.length === 0 && (
                <p className="cms-empty">
                    {exercises ? 'Nincs megjeleníthető feladat.' : 'Nincs megjeleníthető lecke.'}
                </p>
            )}
            <ListNavigation list={list} label={label} disabled={disabled} />
        </div>
    );
}
