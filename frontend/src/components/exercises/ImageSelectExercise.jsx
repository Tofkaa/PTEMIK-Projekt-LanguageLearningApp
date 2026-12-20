import { useId } from 'react';
import { Col, Row } from 'react-bootstrap';
import { safeImageUrl } from '../../utils/contentUrl';

/** Four images share one native radio group, so arrows and Space work without custom keyboard handling. */
export default function ImageSelectExercise({ exercise, currentAnswer, onAnswer, disabled = false }) {
    const groupId = useId();
    const options = exercise?.content?.imageOptions || [];
    return <fieldset disabled={disabled} className="exercise-choices">
        <legend className="visually-hidden">Válassz egy képet a négy közül</legend>
        <Row className="g-3 justify-content-center">
            {options.map((option, index) => {
                const imageUrl = safeImageUrl(option.url);
                return <Col xs={6} md={3} key={option.id}>
                    <label className="exercise-choice h-100 d-flex flex-column align-items-center gap-2" htmlFor={`${groupId}-${option.id}`}>
                        <input id={`${groupId}-${option.id}`} type="radio" name={groupId} value={option.id}
                            checked={currentAnswer === option.id} disabled={disabled} onChange={() => onAnswer(option.id)} />
                        {imageUrl ? <img src={imageUrl} referrerPolicy="no-referrer" alt={option.alt}
                            className="img-fluid rounded" style={{ width: '100%', height: '150px', objectFit: 'contain' }} />
                            : <span role="img" aria-label="A kép nem jeleníthető meg">Kép nem elérhető</span>}
                        <span className="fw-bold">{index + 1}. kép</span>
                        <span className={`exercise-choice-mark${currentAnswer === option.id ? '' : ' invisible'}`} aria-hidden="true">✓</span>
                    </label>
                </Col>;
            })}
        </Row>
    </fieldset>;
}
