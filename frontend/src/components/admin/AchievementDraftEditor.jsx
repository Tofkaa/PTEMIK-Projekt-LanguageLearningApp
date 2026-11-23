import { useState } from 'react';
import { Button, Card, Form } from 'react-bootstrap';
import EditorField from './EditorField';
import AchievementIcon from '../AchievementIcon';
import { achievementIcons } from '../../utils/achievementIcons';
import { downloadAdminJson } from './adminContentFiles';

const newDraft = () => ({ name: '', description: '', iconUrl: 'svg:trophy', type: 'FIRST_LESSON', target: '' });
const noTarget = new Set(['FIRST_LESSON', 'PERFECT_SCORE']);

export default function AchievementDraftEditor({
    criteriaLabels,
    busy,
    onPreview,
    onDraftChange,
    onFeedback,
    children,
    initial,
    editing = false,
}) {
    const [drafts, setDrafts] = useState(() => [
        initial
            ? {
                  ...newDraft(),
                  name: initial.name,
                  description: initial.description ?? '',
                  iconUrl: initial.iconUrl ?? '',
                  type: initial.criteria?.type || '',
                  target: initial.criteria?.target ?? '',
              }
            : newDraft(),
    ]);
    const change = update => {
        onDraftChange();
        setDrafts(update);
    };
    const update = (index, key, value) =>
        change(previous => previous.map((draft, row) => (row === index ? { ...draft, [key]: value } : draft)));
    const submit = async event => {
        event.preventDefault();
        if (busy) return;
        const items = drafts.map(({ name, description, iconUrl, type, target }) => ({
            name: name.trim(),
            description: description.trim(),
            iconUrl: iconUrl.trim(),
            criteria: editing ? initial.criteria : noTarget.has(type) ? { type } : { type, target: Number(target) },
        }));
        if (items.some(item => !item.name || (!editing && !item.description))) {
            onFeedback({ type: 'danger', text: 'Adj meg nevet és leírást minden kitüntetéshez.' });
            return;
        }
        if (
            !editing &&
            items.some(
                ({ criteria }) =>
                    !noTarget.has(criteria.type) &&
                    (!Number.isInteger(criteria.target) || criteria.target < 1 || criteria.target > 2147483647)
            )
        ) {
            onFeedback({ type: 'danger', text: 'A küszöbérték 1 és 2 147 483 647 közötti egész szám legyen.' });
            return;
        }
        if (event.nativeEvent.submitter?.value === 'export') {
            try {
                downloadAdminJson(items, 'kituntetesek.json');
                onFeedback({ type: 'success', text: 'Elkészült a kitüntetések JSON-fájlja.' });
            } catch (error) {
                onFeedback({ type: 'danger', text: error.message });
            }
        } else {
            await onPreview(items);
        }
    };
    return (
        <Card className="bg-dark border-secondary mb-4">
            <Card.Body>
                {!editing && <h3 className="h5">Vizuális kitüntetésszerkesztő</h3>}
                <Form onSubmit={submit}>
                    <fieldset disabled={busy}>
                        {drafts.map((draft, index) => (
                            <fieldset className="admin-editor-block" key={index}>
                                <legend>{index + 1}. kitüntetés</legend>
                                <div className="admin-editor-fields">
                                    <EditorField
                                        label="Név"
                                        required
                                        value={draft.name}
                                        maxLength={255}
                                        onChange={value => update(index, 'name', value)}
                                    />
                                    <fieldset className="admin-editor-wide">
                                        <legend className="form-label fs-6">Kitüntetés ikonja</legend>
                                        <div className="admin-editor-actions">
                                            {Object.entries(achievementIcons).map(([key, icon]) => {
                                                const value = `svg:${key}`;
                                                const selected = draft.iconUrl === value;
                                                return (
                                                    <Button
                                                        key={key}
                                                        size="sm"
                                                        variant={selected ? 'info' : 'outline-info'}
                                                        aria-pressed={selected}
                                                        onClick={() => update(index, 'iconUrl', value)}
                                                    >
                                                        <AchievementIcon value={value} className="me-1" />
                                                        {icon.label}
                                                    </Button>
                                                );
                                            })}
                                            {initial?.iconUrl && !initial.iconUrl.startsWith('svg:') && (
                                                <Button
                                                    size="sm"
                                                    variant={
                                                        draft.iconUrl === initial.iconUrl ? 'info' : 'outline-info'
                                                    }
                                                    aria-pressed={draft.iconUrl === initial.iconUrl}
                                                    onClick={() => update(index, 'iconUrl', initial.iconUrl)}
                                                >
                                                    <AchievementIcon value={initial.iconUrl} className="me-1" />
                                                    Korábbi ikon
                                                </Button>
                                            )}
                                        </div>
                                    </fieldset>
                                    <EditorField
                                        label="Leírás"
                                        wide
                                        multiline
                                        required={!editing}
                                        maxLength={10000}
                                        value={draft.description}
                                        onChange={value => update(index, 'description', value)}
                                    />
                                    {editing ? (
                                        <div className="admin-editor-wide">
                                            <p className="mb-1">
                                                {'Megszerzés feltétele: '}
                                                <strong>
                                                    {criteriaLabels[draft.type] || draft.type || '—'}
                                                    {draft.target !== '' && ` · ${draft.target}`}
                                                </strong>
                                            </p>
                                            <p className="small mb-0">
                                                Új feltételhez készíts másolatot. A korábban megszerzett kitüntetések
                                                feltétele így megmarad.
                                            </p>
                                        </div>
                                    ) : (
                                        <EditorField
                                            label="Megszerzés feltétele"
                                            options={Object.entries(criteriaLabels)}
                                            value={draft.type}
                                            onChange={value => update(index, 'type', value)}
                                        />
                                    )}
                                    {!editing && !noTarget.has(draft.type) && (
                                        <EditorField
                                            label="Küszöbérték"
                                            type="number"
                                            required
                                            min={1}
                                            max={2147483647}
                                            step={1}
                                            value={draft.target}
                                            onChange={value => update(index, 'target', value)}
                                        />
                                    )}
                                </div>
                                {drafts.length > 1 && (
                                    <Button
                                        className="mt-3"
                                        variant="outline-danger"
                                        size="sm"
                                        onClick={() => change(previous => previous.filter((_, row) => row !== index))}
                                    >
                                        Kitüntetés eltávolítása
                                    </Button>
                                )}
                            </fieldset>
                        ))}
                        <div className="admin-editor-actions">
                            <Button variant="info" type="submit" value={editing ? 'save' : 'preview'}>
                                {editing ? 'Módosítások mentése' : 'Ellenőrzés és előnézet'}
                            </Button>
                            <Button variant="outline-info" type="submit" value="export">
                                JSON letöltése
                            </Button>
                            {!editing && (
                                <Button
                                    variant="outline-secondary"
                                    disabled={drafts.length >= 1000}
                                    onClick={() => change(previous => [...previous, newDraft()])}
                                >
                                    Kitüntetés hozzáadása
                                </Button>
                            )}
                        </div>
                    </fieldset>
                </Form>
                {children}
            </Card.Body>
        </Card>
    );
}
