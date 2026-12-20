import { courseSearchValues } from '../utils/listSearchValues';
import { useEffect, useId, useState } from 'react';
import { Button, Form } from 'react-bootstrap';
import useCursorList from '../hooks/useCursorList';
import { COURSE_STATUS_NAMES } from '../utils/courseStatus';
import { courseApi } from '../services/courseApi';
import { useAuth } from '../context/AuthContext';
import CourseLanguageFilter from './CourseLanguageFilter';

/** Bounded catalog pages; UUID values also distinguish courses teaching the same language. */
export default function CoursePicker({
    value,
    onChange,
    selectedLabel,
    disabled,
    admin = false,
    includeEnrolled = false,
    id,
    label,
}) {
    const generatedId = useId();
    const selectId = id || generatedId;
    const { user } = useAuth() || {};
    const [query, setQuery] = useState('');
    const [language, setLanguage] = useState('');
    const list = useCursorList(
        admin ? courseApi.adminList : courseApi.list,
        { q: query, includeEnrolled, language: language || undefined },
        `${user?.userId || 'guest'}:${admin}`,
        courseSearchValues
    );
    const firstId = list.items[0]?.courseId;
    useEffect(() => {
        window.addEventListener('course-catalog-updated', list.reload);
        return () => window.removeEventListener('course-catalog-updated', list.reload);
    }, [list.reload]);
    useEffect(() => {
        if (!value && !query && !language && firstId) onChange(firstId);
    }, [value, query, language, firstId, onChange]);

    return (
        <div>
            {label && <Form.Label htmlFor={selectId}>{label}</Form.Label>}
            <Form.Group controlId={`${selectId}-search`}>
                <Form.Control
                    type="search"
                    aria-label="Kurzusok keresése"
                    value={query}
                    onChange={event => setQuery(event.target.value)}
                    disabled={disabled}
                    className="mb-2"
                />
            </Form.Group>
            <div className="mb-2">
                <CourseLanguageFilter value={language} onChange={setLanguage} admin={admin}
                    includeEnrolled={includeEnrolled} disabled={disabled} scope={user?.userId} />
            </div>
            <Form.Group controlId={selectId}>
                <Form.Select
                    value={value}
                    required
                    className="border-info fw-semibold"
                    disabled={disabled || list.pending}
                    onChange={event => {
                        if (event.target.value) onChange(event.target.value);
                    }}
                    aria-describedby={`${selectId}-status`}
                >
                    {!value && <option value="">Válassz kurzust</option>}
                    {value && !list.items.some(course => course.courseId === value) && (
                        <option value={value}>{selectedLabel || 'Kiválasztott kurzus'}</option>
                    )}
                    {list.items
                        .filter(course => course.courseId)
                        .map(course => (
                            <option key={course.courseId} value={course.courseId}>
                                {course.title} ({course.languageCode})
                                {course.status && course.status !== 'PUBLISHED'
                                    ? ` – ${COURSE_STATUS_NAMES[course.status]}`
                                    : ''}
                            </option>
                        ))}
                </Form.Select>
            </Form.Group>
            <div id={`${selectId}-status`} role="status" className="small mt-1">
                {list.error || (list.pending ? 'Kurzusok betöltése…' : !list.items.length ? 'Nincs találat.' : '')}
            </div>
            {list.error && (
                <Button size="sm" variant="outline-secondary" onClick={list.reload}>
                    Kurzusok újratöltése
                </Button>
            )}
            {(list.hasPrevious || list.hasNext) && (
                <div className="d-flex gap-2 mt-2">
                    <Button
                        size="sm"
                        variant="outline-secondary"
                        onClick={list.previous}
                        disabled={disabled || list.pending || !list.hasPrevious}
                    >
                        Előző kurzusoldal
                    </Button>
                    <Button
                        size="sm"
                        variant="outline-secondary"
                        onClick={list.next}
                        disabled={disabled || list.pending || !list.hasNext}
                    >
                        Következő kurzusoldal
                    </Button>
                </div>
            )}
        </div>
    );
}
