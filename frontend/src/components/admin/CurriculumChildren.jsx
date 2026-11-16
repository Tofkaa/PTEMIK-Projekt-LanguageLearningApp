import { topicSearchValues, lessonSearchValues, exerciseSearchValues } from '../../utils/listSearchValues';
import { useState } from 'react';
import { Badge, Button, Form } from 'react-bootstrap';
import { adminApi } from '../../services/adminApi';
import useCursorList from '../../hooks/useCursorList';
import ListNavigation from '../ListNavigation';
import ListToolbar from '../ListToolbar';
import { exerciseTypeLabel } from '../../utils/exerciseTypeLabel';
import LanguageText from '../LanguageText';

export default function CurriculumChildren({ kind, id, revision, value, selectedLabel, onSelect, onStatus, onPreview, disabled, parentTitle }) {
    const [query, setQuery] = useState('');
    const [expanded, setExpanded] = useState(null);
    const exercises = kind === 'exercises';
    const topicPicker = kind === 'topic-picker';
    const picker = topicPicker || kind === 'lesson-picker';
    const list = useCursorList((params, signal) => topicPicker ? adminApi.getAllTopics(params, signal) : !id ? Promise.resolve({ data: { items: [] } })
        : (exercises ? adminApi.getExercises : adminApi.getLessons)(id, params, signal),
    { q: query }, [kind, id, revision], topicPicker ? topicSearchValues : exercises ? exerciseSearchValues : lessonSearchValues);
    const label = topicPicker ? 'Importtémakörök' : exercises ? 'Feladatok' : 'Leckék';
    if (kind === 'lesson-picker' && !id) return <Form.Select id="curriculum-import-lesson" aria-label="Cél Lecke" disabled><option>Előbb válassz témakört</option></Form.Select>;
    const changeStatus = async (itemId, title, active) => {
        if (disabled) return;
        const changed = await onStatus(itemId, exercises ? 'Feladat' : 'Lecke', title, active);
        if (changed) list.setItems(previous => previous.map(row => (exercises ? row.exerciseId : row.lessonId) === itemId ? { ...row, active: !row.active } : row));
    };
    return <div className={picker ? 'cms-picker' : 'cms-children'}>
        <ListToolbar list={list} label={label} query={query} setQuery={setQuery} disabled={disabled}
            searchLabel={`${label} keresése név, tartalom vagy teljes UUID alapján`} placeholder="Név, tartalom vagy teljes UUID…" />
        {picker ? <Form.Select id={topicPicker ? 'curriculum-import-topic' : 'curriculum-import-lesson'} aria-label={topicPicker ? 'Cél Témakör' : 'Cél Lecke'} value={value}
            disabled={disabled} onChange={e => onSelect(e.target.value, e.target.selectedOptions[0]?.textContent || '')}>
            <option value="">{topicPicker ? '-- Válassz Témakört --' : '-- Válassz Leckét --'}</option>
            {value && !list.items.some(l => (topicPicker ? l.topicId : l.lessonId) === value) && <option value={value}>{selectedLabel || 'Kiválasztott lecke'} (másik oldalon)</option>}
            {list.items.map(l => <option key={topicPicker ? l.topicId : l.lessonId} value={topicPicker ? l.topicId : l.lessonId}>{topicPicker ? `[${l.courseCode}] ${l.topicName}` : l.title}</option>)}
        </Form.Select> : list.items.map((item, index) => {
            const itemId = exercises ? item.exerciseId : item.lessonId;
            const title = exercises ? `${parentTitle}, ${(list.page - 1) * 25 + index + 1}. feladat` : item.title;
            return <div key={itemId} className={`${exercises ? 'cms-exercise' : 'cms-lesson'} ${!item.active ? 'cms-inactive' : ''}`}>
                <div className={exercises ? 'cms-exercise-row' : 'cms-lesson-heading'}>
                    {exercises ? <div className="cms-exercise-copy">
                        <div className="cms-exercise-meta"><span>{(list.page - 1) * 25 + index + 1}. feladat</span>
                            <Badge bg="info" text="dark">{exerciseTypeLabel(item.type)}</Badge>
                            <span>{({ EASY: 'Könnyű', MEDIUM: 'Közepes', HARD: 'Nehéz' })[item.difficulty] || item.difficulty}</span></div>
                        <div className="cms-question"><LanguageText text={item.question} lang={item.questionLang || 'hu'} parts={item.questionParts} /></div>
                    </div> : <h6 className="cms-title"><Button variant="link" className="cms-expand" aria-label={title} aria-controls={`lesson-${itemId}`} aria-expanded={expanded === itemId}
                        onClick={() => setExpanded(expanded === itemId ? null : itemId)}>
                        <span className="cms-chevron" aria-hidden="true">{expanded === itemId ? '⌄' : '›'}</span>
                        <span className="cms-lesson-number" aria-hidden="true">{item.orderIndex ?? index + 1}</span>{title}</Button></h6>}
                    <div className="cms-actions">
                        {!item.active && <Badge bg="danger">Felfüggesztve</Badge>}
                        {exercises && <Button variant="outline-info" size="sm" aria-label={`Megtekintés: ${title}`} onClick={() => onPreview(item)}>Megtekintés</Button>}
                        <Button variant={item.active ? 'outline-danger' : 'outline-success'} size="sm" aria-disabled={disabled}
                            aria-label={`${item.active ? 'Felfüggesztés' : 'Visszaállítás'}: ${title}`}
                            onClick={() => changeStatus(itemId, title, item.active)}>{item.active ? 'Felfüggesztés' : 'Visszaállítás'}</Button>
                    </div>
                </div>
                {!exercises && expanded === itemId && <div id={`lesson-${itemId}`} className="cms-lesson-body"><CurriculumChildren kind="exercises" id={itemId} revision={revision}
                    parentTitle={item.title} onStatus={onStatus} onPreview={onPreview} disabled={disabled} /></div>}
            </div>;
        })}
        {!picker && !list.pending && list.items.length === 0 && <p className="cms-empty">{exercises ? 'Nincs megjeleníthető feladat.' : 'Nincs megjeleníthető lecke.'}</p>}
        <ListNavigation list={list} label={label} disabled={disabled} />
    </div>;
}
