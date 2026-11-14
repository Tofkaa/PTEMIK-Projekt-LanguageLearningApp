import { useEffect, useId, useLayoutEffect, useMemo, useRef, useState } from 'react';
import { Button } from 'react-bootstrap';
import { decodeMatching, encodeMatching } from '../../utils/wordMatching';

export default function WordMatchingExercise({ board, status, currentAnswer = '', onAnswer, onMatch, disabled, showOutcome = true }) {
    const id = useId();
    const [selection, setSelection] = useState(null);
    const [attemptedPair, setAttemptedPair] = useState(null);
    const buttons = useRef(new Map());
    const drag = useRef(null);
    const focusAfterCheck = useRef(false);
    const feedbackRef = useRef(null);
    const progress = status?.progress;
    const immediate = !!onMatch;
    const pairs = useMemo(() => immediate ? progress?.pairs || {} : decodeMatching(currentAnswer),
        [immediate, progress, currentAnswer]);
    const active = progress?.activeWord;
    const finished = status?.finished;
    const busy = disabled || finished;
    const selected = selection || (active ? { side: 'words', id: active } : null);
    const orderedPairs = board.words.filter(card => pairs[card.id]);
    const rejectedPair = attemptedPair && progress?.revision === attemptedPair.revision + 1
        && active === attemptedPair.word && progress.rejected.includes(attemptedPair.meaning) ? attemptedPair : null;

    useEffect(() => {
        if (!rejectedPair) return;
        const timer = setTimeout(() => setAttemptedPair(null), 900);
        return () => clearTimeout(timer);
    }, [rejectedPair]);

    useLayoutEffect(() => {
        if (disabled || !focusAfterCheck.current) return;
        focusAfterCheck.current = false;
        if (finished) {
            feedbackRef.current?.focus();
            return;
        }
        const next = active || board.words.find(card => !pairs[card.id])?.id;
        buttons.current.get(next)?.focus();
    }, [active, board, disabled, finished, pairs]);

    function connect(source, target) {
        if (busy || source.side === target.side) return;
        const word = source.side === 'words' ? source.id : target.id;
        const meaning = source.side === 'meanings' ? source.id : target.id;
        setSelection(null);
        if (onMatch) {
            focusAfterCheck.current = true;
            setAttemptedPair({ word, meaning, revision: progress?.revision ?? 0 });
            onMatch(word, meaning);
        } else {
            const updated = Object.fromEntries(Object.entries(pairs).filter(([id, value]) => id !== word && value !== meaning));
            updated[word] = meaning;
            onAnswer(encodeMatching(updated));
        }
    }

    function choose(tile) {
        if (selected && selected.side !== tile.side) connect(selected, tile);
        else setSelection(selected?.id === tile.id ? null : tile);
    }

    function column(side, title, lang) {
        return <section className="col-6" aria-label={title}>
            <h3 className="h6 text-center">{title}</h3>
            <ul className="list-unstyled d-grid gap-2" lang={lang}>
                {board[side].map(card => {
                    const index = orderedPairs.findIndex(word => side === 'words' ? word.id === card.id : pairs[word.id] === card.id);
                    const locked = !!onMatch && index >= 0;
                    const unavailable = busy || locked || (side === 'words'
                        ? !!active && active !== card.id
                        : progress?.rejected.includes(card.id));
                    const tile = { side, id: card.id };
                    const rejected = rejectedPair?.[side === 'words' ? 'word' : 'meaning'] === card.id;
                    const labelId = `${id}-${side}-${card.id}`;
                    const pairId = `${labelId}-pair`;
                    return <li key={card.id}>
                        <Button type="button" className="word-matching-card w-100 text-break" disabled={unavailable}
                            variant={rejected ? 'outline-danger' : selected?.id === card.id ? 'info'
                                : index >= 0 && immediate ? 'outline-success' : index >= 0 ? 'outline-info' : 'matching-neutral'}
                            lang={lang} aria-labelledby={labelId} aria-describedby={index >= 0 ? pairId : undefined}
                            aria-pressed={selected?.id === card.id}
                            ref={node => { if (node) buttons.current.set(card.id, node); else buttons.current.delete(card.id); }}
                            draggable={!unavailable}
                            onDragStart={event => {
                                drag.current = tile;
                                event.dataTransfer.setData('text/plain', card.id);
                                event.dataTransfer.effectAllowed = 'move';
                            }}
                            onDragEnd={() => { drag.current = null; }}
                            onDragOver={event => {
                                if (drag.current && drag.current.side !== side) event.preventDefault();
                            }}
                            onDrop={event => {
                                event.preventDefault();
                                if (!unavailable && drag.current) connect(drag.current, tile);
                                drag.current = null;
                            }}
                            onClick={() => choose(tile)}>
                            <span id={labelId} lang={lang}>{card.text}</span>
                            {index >= 0 ? <span id={pairId} className="ms-2" lang="hu">({index + 1}. pár)</span>
                                : <span className="ms-2 matching-pair-placeholder" aria-hidden="true">{rejected && '✕'}</span>}
                        </Button>
                    </li>;
                })}
            </ul>
        </section>;
    }

    return <div className="text-start">
        <p className="small">Húzd egymásra a kártyákat, vagy jelölj ki egyet-egyet a két oszlopból.</p>
        <div className="row g-2">
            {column('words', 'Idegen szavak', board.wordLang)}
            {column('meanings', 'Magyar jelentések', 'hu')}
        </div>
        <p ref={feedbackRef} tabIndex={finished && !showOutcome ? undefined : -1} className="matching-progress small text-body-secondary mb-0"
            role={finished && !showOutcome ? undefined : 'status'}>
            {finished ? (showOutcome ? (status.correct ? 'Minden pár helyes.' : 'Elfogyott a hibakeret. A feladat hibás.') : null)
                : active ? `Hibás pár. Ennél a szónál még ${status.errorsAllowed - progress.misses} hiba fér bele.`
                    : `${orderedPairs.length} / ${board.words.length} pár`}
        </p>
    </div>;
}
