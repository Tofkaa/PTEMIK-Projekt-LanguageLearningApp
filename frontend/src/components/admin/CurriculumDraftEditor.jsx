import { Button } from 'react-bootstrap';
import EditorField from './EditorField';
import ExerciseEditor from './ExerciseEditor';
import { newCurriculumItem } from './curriculumDraft';

const levels = {
    FULL_TOPIC: { label: 'Témakör', field: 'topicName', child: 'lessons', childLevel: 'LESSON', count: 'topics' },
    LESSON: { label: 'Lecke', field: 'title', child: 'exercises', childLevel: 'EXERCISE', count: 'lessons' },
    EXERCISE: { label: 'Feladat', count: 'exercises' },
};

function CurriculumItems({ level, items, onChange, language, remaining, root, path = '$.items' }) {
    const { label, field, child, childLevel, count } = levels[level];
    const replace = (index, next) => onChange(items.map((item, row) => (row === index ? next : item)));
    const move = (index, delta) => {
        const next = [...items];
        [next[index], next[index + delta]] = [next[index + delta], next[index]];
        onChange(next);
    };
    return (
        <>
            {items.map((item, index) => (
                <fieldset
                    key={index}
                    className="admin-editor-block"
                    tabIndex={-1}
                    data-curriculum-item={`${path}[${index}]`}
                >
                    <legend>
                        {index + 1}. {label.toLocaleLowerCase('hu')}
                    </legend>
                    {field ? (
                        <>
                            <div className="admin-editor-fields">
                                <EditorField
                                    label={`${label} neve`}
                                    data-curriculum-field={field}
                                    wide
                                    required
                                    maxLength={255}
                                    value={item[field]}
                                    onChange={next => replace(index, { ...item, [field]: next })}
                                />
                                <EditorField
                                    label="Leírás"
                                    wide
                                    multiline
                                    maxLength={10000}
                                    value={item.description}
                                    onChange={next => replace(index, { ...item, description: next })}
                                />
                            </div>
                            <div className="mt-3">
                                <CurriculumItems
                                    level={childLevel}
                                    items={item[child]}
                                    language={language}
                                    remaining={remaining}
                                    path={`${path}[${index}].${child}`}
                                    onChange={next => replace(index, { ...item, [child]: next })}
                                />
                            </div>
                        </>
                    ) : (
                        <ExerciseEditor value={item} language={language} onChange={next => replace(index, next)} />
                    )}
                    <div className="admin-editor-actions mt-3">
                        {(!root || items.length > 1) && (
                            <Button
                                size="sm"
                                variant="outline-danger"
                                onClick={() => onChange(items.filter((_, row) => row !== index))}
                            >
                                {label} eltávolítása
                            </Button>
                        )}
                        {level === 'LESSON' && items.length > 1 && (
                            <>
                                <Button
                                    size="sm"
                                    variant="outline-secondary"
                                    disabled={index === 0}
                                    onClick={() => move(index, -1)}
                                >
                                    Lecke feljebb
                                </Button>
                                <Button
                                    size="sm"
                                    variant="outline-secondary"
                                    disabled={index === items.length - 1}
                                    onClick={() => move(index, 1)}
                                >
                                    Lecke lejjebb
                                </Button>
                            </>
                        )}
                    </div>
                </fieldset>
            ))}
            <Button
                size="sm"
                variant="outline-info"
                disabled={remaining[count] <= 0}
                onClick={() => onChange([...items, newCurriculumItem(level)])}
            >
                {label} hozzáadása
            </Button>
        </>
    );
}

export default function CurriculumDraftEditor({
    level,
    items,
    limits,
    language,
    onItemsChange,
    firstOrder,
    onFirstOrderChange,
}) {
    const topics = level === 'FULL_TOPIC' ? items : [];
    const lessons = level === 'LESSON' ? items : topics.flatMap(topic => topic.lessons);
    const exerciseCount =
        level === 'EXERCISE' ? items.length : lessons.reduce((total, lesson) => total + lesson.exercises.length, 0);
    const remaining = {
        topics: limits.topics - topics.length,
        lessons: limits.lessons - lessons.length,
        exercises: limits.exercises - exerciseCount,
    };
    return (
        <>
            <div className="admin-editor-fields mb-3">
                {language && (
                    <p className="small mb-0">
                        A kurzus célnyelve: <strong>{language}</strong>
                    </p>
                )}
                {level === 'LESSON' && (
                    <EditorField
                        label="Az első új lecke sorszáma (opcionális)"
                        type="number"
                        min={0}
                        step={1}
                        placeholder="Üresen a témakör végére kerül"
                        value={firstOrder}
                        onChange={onFirstOrderChange}
                    />
                )}
            </div>
            <p className="small" aria-live="polite">
                A csomagban eddig{' '}
                {level === 'FULL_TOPIC' && `${topics.length}/${limits.topics} témakör, `}
                {level !== 'EXERCISE' && `${lessons.length}/${limits.lessons} lecke, `}
                {exerciseCount}/{limits.exercises} feladat.
            </p>
            <CurriculumItems
                root
                level={level}
                items={items}
                language={language.trim()}
                remaining={remaining}
                onChange={onItemsChange}
            />
        </>
    );
}
