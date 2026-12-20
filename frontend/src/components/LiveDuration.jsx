import { useId, useState } from 'react';
import DurationText from './DurationText';
import UiIcon from './UiIcon';

/** The ticking display never changes an accessible name or spoken snapshot. */
export default function LiveDuration({ seconds, label = 'Eltelt idő', overtime = false, id, className }) {
    const generatedId = useId();
    const readoutId = `${id || generatedId}-spoken`;
    const [spoken, setSpoken] = useState('');
    const readTime = () => {
        const total = Math.max(0, Math.floor(Math.abs(seconds)));
        setSpoken(`${label}: ${Math.floor(total / 60)} perc ${total % 60} másodperc`);
    };
    return (
        <span id={id} className={className}>
            <button
                type="button"
                className="btn btn-link p-0 text-reset text-decoration-none"
                style={{ font: 'inherit' }}
                aria-label={`${label} lekérése`}
                aria-controls={readoutId}
                title="Aktuális idő felolvasása"
                onClick={readTime}
            >
                <span aria-hidden="true">
                    <UiIcon name="clockTimer" /> {overtime ? 'Túllépés: ' : ''}
                    <DurationText seconds={seconds} overtime={overtime} />
                </span>
            </button>
            <span id={readoutId} className="visually-hidden" lang="hu" aria-live="polite" aria-atomic="true">
                {spoken}
            </span>
        </span>
    );
}
