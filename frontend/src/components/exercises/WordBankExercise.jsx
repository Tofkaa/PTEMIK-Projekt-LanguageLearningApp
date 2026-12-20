import { useEffect, useEffectEvent, useId, useLayoutEffect, useRef, useState } from 'react';
import { createPortal } from 'react-dom';
import { startWordBankAutoScroll } from '../../utils/wordBankAutoScroll';

/** A changed exercise or checking state cancels any unfinished gesture. */
export default function WordBankExercise(props) {
    return (
        <>
            <details className="word-bank-help small text-start mb-2" lang="hu">
                <summary>Billentyűzetes súgó</summary>
                <p className="mb-0">
                    Enterrel vagy Szóközzel hozzáadhatsz és visszavehetsz szavakat. Húzd magát a szókártyát a kívánt
                    helyre. A válaszban a Bal és Jobb nyíl áthelyezi a kijelölt szót, a Home és az End az elejére vagy
                    végére teszi. A Shift+Enter beszúrási helyet választ, az Escape megszakítja a mozgatást. A teljes
                    mondat külön Tab-lépéssel elérhető.
                </p>
            </details>
            <WordBank key={JSON.stringify([props.data, props.disabled])} {...props} />
        </>
    );
}

function WordBank({ data, currentAnswer, onAnswer, disabled = false }) {
    const id = useId();
    const root = useRef(null),
        buttons = useRef(new Map()),
        pendingFocus = useRef(null);
    const gesture = useRef(null),
        suppressClick = useRef(false),
        clickTimer = useRef(null);
    const [movement, setMovement] = useState(null);
    const [announcement, setAnnouncement] = useState(null);
    const selectedWords = currentAnswer?.trim() ? currentAnswer.trim().split(/\s+/) : [];
    const tokens = (data?.options || []).map((word, index) => ({ word, id: index }));
    const used = new Set();
    const selectedIds = selectedWords.map(word => {
        const token = tokens.find(token => token.word === word && !used.has(token.id));
        if (token) used.add(token.id);
        return token?.id;
    });
    const available = tokens.filter(token => !used.has(token.id));
    // External draft/recovery changes invalidate the old selection without changing the supplied answer.
    if (movement && movement.answer !== currentAnswer) setMovement(null);

    const release = () => {
        const previous = gesture.current;
        gesture.current = null;
        try {
            if (previous?.node.hasPointerCapture?.(previous.pointerId))
                previous.node.releasePointerCapture(previous.pointerId);
        } catch {
            /* The browser may already have released a cancelled pointer. */
        }
    };
    useLayoutEffect(() => {
        if (gesture.current && gesture.current.answer !== currentAnswer) release();
        if (pendingFocus.current !== null) {
            buttons.current.get(pendingFocus.current)?.focus();
            pendingFocus.current = null;
        }
    }, [currentAnswer, movement, announcement]);
    useEffect(
        () => () => {
            release();
            clearTimeout(clickTimer.current);
        },
        []
    );

    const register = key => node => {
        if (node) buttons.current.set(key, node);
        else buttons.current.delete(key);
    };
    const say = (text, answer = currentAnswer) =>
        setAnnouncement(previous => ({ text, revision: (previous?.revision || 0) + 1, answer }));
    const sourceKey = source => `${source.zone}-${source.index}`;
    const sourceWord = source =>
        source.zone === 'selected'
            ? selectedWords[source.index]
            : available.find(token => token.id === source.index)?.word;
    const sourceExists = source => sourceWord(source) !== undefined;
    const finish = (words, focus, message) => {
        release();
        setMovement(null);
        pendingFocus.current = focus;
        const answer = words.join(' ');
        say(message, answer);
        if (answer !== (currentAnswer || '')) onAnswer(answer);
    };
    const cancel = () => {
        const source = gesture.current?.source || movement?.source;
        release();
        setMovement(null);
        if (source) pendingFocus.current = sourceKey(source);
        say('Mozgatás megszakítva. A válasz nem változott.');
    };
    const select = token => {
        if (disabled) return;
        const removed = available.find(item => item.word === token.word);
        const remaining = available.filter(item => item.id !== removed.id);
        const next = remaining.find(item => item.id > token.id) || remaining.at(-1);
        finish(
            [...selectedWords, token.word],
            next ? `available-${next.id}` : `selected-${selectedWords.length}`,
            'Szó hozzáadva a válaszhoz.'
        );
    };
    const deselect = index => {
        if (disabled) return;
        const remaining = selectedWords.filter((_, position) => position !== index);
        finish(
            remaining,
            remaining.length
                ? `selected-${Math.min(index, remaining.length - 1)}`
                : `available-${selectedIds[index] ?? available[0]?.id}`,
            'Szó eltávolítva a válaszból.'
        );
    };
    const drop = (source, target) => {
        if (disabled || !sourceExists(source) || !target) {
            cancel();
            return;
        }
        if (target.zone === 'available') {
            if (source.zone === 'selected') deselect(source.index);
            else cancel();
            return;
        }
        const words = [...selectedWords],
            word = sourceWord(source);
        let index = Math.max(0, Math.min(target.index, words.length));
        if (source.zone === 'selected') {
            words.splice(source.index, 1);
            if (source.index < index) index--;
        }
        words.splice(index, 0, word);
        finish(words, `selected-${index}`, `Szó a válasz ${index + 1}. helyére mozgatva.`);
    };
    const pick = source => {
        if (disabled) return;
        if (movement && sourceKey(movement.source) === sourceKey(source)) {
            cancel();
            return;
        }
        release();
        setMovement({ source, mode: 'choice', answer: currentAnswer });
        pendingFocus.current = `slot-${source.zone === 'selected' ? source.index : selectedWords.length}`;
        say('Válassz beszúrási helyet a válaszban, vagy nyomj Escape-et a megszakításhoz.');
    };
    const hit = event => {
        const node = document.elementFromPoint?.(event.clientX, event.clientY);
        if (!node || !root.current?.contains(node)) return null;
        const slot = node.closest('[data-word-bank-slot]');
        if (slot) return { zone: 'selected', index: Number(slot.dataset.wordBankSlot) };
        const word = node.closest('[data-word-bank-selected]');
        if (word) {
            const rect = (word.querySelector('.word-token') || word).getBoundingClientRect();
            return {
                zone: 'selected',
                index: Number(word.dataset.wordBankSelected) + (event.clientX > rect.left + rect.width / 2 ? 1 : 0),
            };
        }
        const zone = node.closest('[data-word-bank-zone]')?.dataset.wordBankZone;
        if (zone === 'selected') {
            // The gap between two cards belongs to their nearest insertion boundary.
            const nearest = [...root.current.querySelectorAll('[data-word-bank-selected]')]
                .map(card => {
                    const rect = card.getBoundingClientRect();
                    const dx = Math.max(rect.left - event.clientX, event.clientX - rect.right, 0);
                    const dy = Math.max(rect.top - event.clientY, event.clientY - rect.bottom, 0);
                    return { index: Number(card.dataset.wordBankSelected), rect, distance: Math.hypot(dx, dy) };
                })
                .filter(card => card.rect.width > 0)
                .sort((a, b) => a.distance - b.distance)[0];
            if (nearest) {
                return {
                    zone,
                    index: nearest.index + (event.clientX > nearest.rect.left + nearest.rect.width / 2 ? 1 : 0),
                };
            }
            return { zone, index: selectedWords.length };
        }
        return zone === 'available' ? { zone } : null;
    };
    const scrolled = useEffectEvent((x, y) => {
        const target = hit({ clientX: x, clientY: y });
        setMovement(previous => (previous?.mode === 'pointer' ? { ...previous, target } : previous));
    });
    const pointerMode = movement?.mode,
        pointerX = movement?.x,
        pointerY = movement?.y;
    useEffect(() => {
        if (pointerMode !== 'pointer') return;
        return startWordBankAutoScroll(root.current, pointerX, pointerY, () => scrolled(pointerX, pointerY));
    }, [pointerMode, pointerX, pointerY]);
    const pointerDown = (event, source) => {
        if (disabled || event.button !== 0 || event.isPrimary === false || gesture.current) return;
        suppressClick.current = false;
        clearTimeout(clickTimer.current);
        const node = event.currentTarget;
        gesture.current = {
            source,
            answer: currentAnswer,
            node,
            pointerId: event.pointerId,
            x: event.clientX,
            y: event.clientY,
            active: false,
        };
        try {
            node.setPointerCapture?.(event.pointerId);
        } catch {
            /* Ordinary click selection remains available. */
        }
    };
    const pointerMove = event => {
        const current = gesture.current;
        if (!current || current.pointerId !== event.pointerId) return;
        if (disabled || current.answer !== currentAnswer) {
            cancel();
            return;
        }
        if (!current.active && Math.hypot(event.clientX - current.x, event.clientY - current.y) < 8) return;
        if (!current.active) say('Mozgatás elkezdve. A válasz csak elengedéskor változik.');
        current.active = true;
        event.preventDefault();
        setMovement({
            source: current.source,
            answer: currentAnswer,
            mode: 'pointer',
            target: hit(event),
            x: event.clientX,
            y: event.clientY,
        });
    };
    const pointerUp = event => {
        const current = gesture.current;
        if (!current || current.pointerId !== event.pointerId) return;
        if (current.active) {
            event.preventDefault();
            suppressClick.current = true;
            clearTimeout(clickTimer.current);
            clickTimer.current = setTimeout(() => {
                suppressClick.current = false;
            }, 0);
            if (current.answer === currentAnswer && !disabled) drop(current.source, hit(event));
            else cancel();
        } else release();
    };
    const cardPointers = source => ({
        onPointerDown: event => pointerDown(event, source),
        onPointerMove: pointerMove,
        onPointerUp: pointerUp,
        onPointerCancel: () => {
            if (gesture.current) cancel();
        },
        onLostPointerCapture: () => {
            if (gesture.current) cancel();
        },
    });
    // Pointer targets use the existing card geometry; no extra buttons move the layout during a drag.
    const slot = index =>
        movement?.mode === 'choice' && (
            <button
                key={`slot-${index}`}
                type="button"
                disabled={disabled}
                className={`word-bank-slot${movement.target?.zone === 'selected' && movement.target.index === index ? ' word-bank-drop-active' : ''}`}
                data-word-bank-slot={index}
                lang="hu"
                aria-label={`Beszúrás a válasz ${index + 1}. helyére`}
                ref={register(`slot-${index}`)}
                onClick={() => drop(movement.source, { zone: 'selected', index })}
            >
                <span aria-hidden="true">+</span>
            </button>
        );
    const reorderKey = (event, index) => {
        if (disabled || event.ctrlKey || event.metaKey || event.shiftKey) return;
        const position = { ArrowLeft: index - 1, ArrowRight: index + 1, Home: 0, End: selectedWords.length - 1 }[
            event.key
        ];
        if (position === undefined) return;
        event.preventDefault();
        event.stopPropagation();
        if (position < 0 || position >= selectedWords.length || position === index) return;
        drop({ zone: 'selected', index }, { zone: 'selected', index: position > index ? position + 1 : position });
    };
    const cardKey = (event, source) => {
        if (disabled) return;
        if (event.shiftKey && (event.key === 'Enter' || event.key === ' ')) {
            event.preventDefault();
            event.stopPropagation();
            pick(source);
        } else if (source.zone === 'selected') reorderKey(event, source.index);
    };
    const pointerTarget =
        movement?.mode === 'pointer' && movement.target?.zone === 'selected' ? movement.target.index : null;

    return (
        <fieldset
            ref={root}
            disabled={disabled}
            className={`word-bank text-center${movement?.mode === 'pointer' ? ' word-bank-dragging' : ''}`}
            onClickCapture={event => {
                if (suppressClick.current) {
                    suppressClick.current = false;
                    event.preventDefault();
                    event.stopPropagation();
                }
            }}
            onKeyDown={event => {
                if (event.key === 'Escape' && (movement || gesture.current)) {
                    event.preventDefault();
                    event.stopPropagation();
                    cancel();
                }
            }}
        >
            <legend className="visually-hidden">Mondatépítés</legend>
            <p id={`${id}-instructions`} lang="hu" className="visually-hidden">
                Enter vagy Szóköz: szó hozzáadása vagy visszavétele. A mozgatás billentyűi a Billentyűzetes súgóban
                találhatók.
            </p>
            <div className="word-bank-answer-frame">
                {/* Measure with all tokens so an assembled sentence fits without moving the controls. */}
                <div className="word-bank-answer word-bank-answer-sizing word-bank-token-layout p-2" aria-hidden="true">
                    {tokens.map(token => (
                        <span key={token.id} className="word-bank-piece">
                            <span className="word-token word-token-placeholder" data-word={token.word} />
                        </span>
                    ))}
                </div>
                <div
                    role="group"
                    aria-label="Összeállított válasz"
                    data-word-bank-zone="selected"
                    className={`word-bank-answer word-bank-token-layout p-2${movement?.target?.zone === 'selected' ? ' word-bank-zone-active' : ''}`}
                >
                    {selectedWords.length === 0 && (
                        <span className="text-body-secondary fst-italic">Még nem választottál szót.</span>
                    )}
                    {selectedWords.map((word, index) => (
                        <span
                            key={`selected-${index}`}
                            className={`word-bank-piece${pointerTarget === index ? ' word-bank-insert-before' : ''}${pointerTarget === selectedWords.length && index === selectedWords.length - 1 ? ' word-bank-insert-after' : ''}`}
                            data-word-bank-selected={index}
                        >
                            {slot(index)}
                            <button
                                type="button"
                                lang={data?.answerLang}
                                aria-labelledby={`${id}-selected-word-${index}`}
                                className="word-token word-token-selected"
                                disabled={disabled}
                                ref={register(`selected-${index}`)}
                                aria-describedby={`${id}-instructions`}
                                {...cardPointers({ zone: 'selected', index })}
                                onClick={() => deselect(index)}
                                onKeyDown={event => cardKey(event, { zone: 'selected', index })}
                            >
                                <span id={`${id}-selected-word-${index}`} lang={data?.answerLang}>
                                    {word}
                                </span>
                            </button>
                        </span>
                    ))}
                    {slot(selectedWords.length)}
                    {movement?.mode === 'choice' && movement.source.zone === 'selected' && (
                        <button
                            type="button"
                            disabled={disabled}
                            className="btn btn-outline-secondary"
                            lang="hu"
                            onClick={() => drop(movement.source, { zone: 'available' })}
                        >
                            Vissza a választható szavakhoz
                        </button>
                    )}
                </div>
                {currentAnswer && (
                    <p
                        tabIndex={0}
                        lang={data?.answerLang}
                        className="word-bank-sentence visually-hidden-focusable text-body mb-0"
                    >
                        {currentAnswer}
                    </p>
                )}
            </div>
            <div
                role="group"
                aria-label="Választható szavak"
                data-word-bank-zone="available"
                className={`word-bank-available word-bank-token-layout mt-2${movement?.target?.zone === 'available' ? ' word-bank-zone-active' : ''}`}
            >
                {tokens.map(token =>
                    used.has(token.id) ? (
                        <span key={token.id} className="word-bank-piece invisible" aria-hidden="true">
                            <span className="word-token word-token-placeholder" data-word={token.word} />
                        </span>
                    ) : (
                        <span key={token.id} className="word-bank-piece">
                            <button
                                type="button"
                                className="word-token"
                                lang={data?.answerLang}
                                aria-labelledby={`${id}-available-word-${token.id}`}
                                disabled={disabled}
                                ref={register(`available-${token.id}`)}
                                aria-describedby={`${id}-instructions`}
                                {...cardPointers({ zone: 'available', index: token.id })}
                                onClick={() => select(token)}
                                onKeyDown={event => cardKey(event, { zone: 'available', index: token.id })}
                            >
                                <span id={`${id}-available-word-${token.id}`} lang={data?.answerLang}>
                                    {token.word}
                                </span>
                            </button>
                        </span>
                    )
                )}
            </div>
            <p role="status" aria-atomic="true" lang="hu" className="visually-hidden">
                {announcement?.answer === currentAnswer ? `${announcement.text} ` : ''}
                {selectedWords.length
                    ? `${selectedWords.length} szó az összeállított válaszban.`
                    : 'Az összeállított válasz üres.'}
            </p>
            {movement?.mode === 'pointer' &&
                createPortal(
                    <div
                        aria-hidden="true"
                        lang={data?.answerLang}
                        className="word-bank-drag-preview"
                        style={{ left: movement.x, top: movement.y }}
                    >
                        {sourceWord(movement.source)}
                    </div>,
                    document.body
                )}
        </fieldset>
    );
}
