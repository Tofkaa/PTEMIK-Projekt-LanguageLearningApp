import { useState } from 'react';
import { Badge, Button, Card, Form } from 'react-bootstrap';
import { adminApi } from '../../services/adminApi';
import useCursorList from '../../hooks/useCursorList';
import ListNavigation from '../ListNavigation';
import ListToolbar from '../ListToolbar';
import { exerciseTypeLabel } from '../../utils/exerciseTypeLabel';
import LanguageText from '../LanguageText';

export default function CurriculumChildren({ kind, id, revision, value, onSelect, onStatus, onPreview, disabled, parentTitle }) {
    const [query, setQuery] = useState('');
    const [expanded, setExpanded] = useState(null);
    const exercises = kind === 'exercises';
    const list = useCursorList((params, signal) => !id ? Promise.resolve({ data: { items: [] } })
        : (exercises ? adminApi.getExercises : adminApi.getLessons)(id, params, signal),
    { q: query }, [kind, id, revision]);
    const label = exercises ? 'Feladatok' : 'Leckék';
    return <div>
        <ListToolbar list={list} label={label} query={query} setQuery={setQuery} disabled={disabled} />
        {kind === 'lesson-picker' ? <Form.Select id="curriculum-import-lesson" aria-label="Cél Lecke" value={value}
            disabled={!id || disabled} onChange={e => onSelect(e.target.value)}>
            <option value="">-- Válassz Leckét --</option>
            {value && !list.items.some(l => l.lessonId === value) && <option value={value}>Kiválasztott lecke</option>}
            {list.items.map(l => <option key={l.lessonId} value={l.lessonId}>{l.title}</option>)}
        </Form.Select> : list.items.map((item, index) => {
            const itemId = exercises ? item.exerciseId : item.lessonId;
            const title = exercises ? `${parentTitle}, ${(list.page - 1) * 25 + index + 1}. feladat` : item.title;
            return <Card key={itemId} className="bg-dark border-secondary my-2"><Card.Body>
                <div className="d-flex flex-wrap gap-3 align-items-center">
                    {exercises ? <span>{exerciseTypeLabel(item.type)} ({item.difficulty})</span> : <h6><Button variant="outline-info" aria-expanded={expanded === itemId}
                        onClick={() => setExpanded(expanded === itemId ? null : itemId)}>{title}</Button></h6>}
                    {exercises && <LanguageText text={item.question} lang={item.questionLang || 'hu'} parts={item.questionParts} />}
                    <Badge bg={item.active ? 'success' : 'danger'}>{item.active ? 'Aktív' : 'Felfüggesztve'}</Badge>
                    {exercises && <Button variant="outline-info" onClick={() => onPreview(item)}>Megtekintés: {title}</Button>}
                    <Button variant="outline-warning" aria-disabled={disabled} onClick={async () => {
                        if (disabled) return;
                        const changed = await onStatus(itemId, exercises ? 'Feladat' : 'Lecke', title, item.active);
                        if (changed) list.setItems(previous => previous.map(row => (exercises ? row.exerciseId : row.lessonId) === itemId ? { ...row, active: !row.active } : row));
                    }}>{item.active ? 'Felfüggesztés' : 'Visszaállítás'}: {title}</Button>
                </div>
                {!exercises && expanded === itemId && <CurriculumChildren kind="exercises" id={itemId} revision={revision}
                    parentTitle={item.title} onStatus={onStatus} onPreview={onPreview} disabled={disabled} />}
            </Card.Body></Card>;
        })}
        <ListNavigation list={list} label={label} disabled={disabled} />
    </div>;
}
