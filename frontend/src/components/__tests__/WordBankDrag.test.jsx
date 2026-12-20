import { useState } from 'react';
import { cleanup, fireEvent, render, screen, within } from '@testing-library/react';
import { afterEach, beforeEach, expect, it, vi } from 'vitest';
import WordBankExercise from '../exercises/WordBankExercise';

let originalHit, hit;
beforeEach(() => {
    originalHit = Object.getOwnPropertyDescriptor(document, 'elementFromPoint');
    hit = vi.fn();
    Object.defineProperty(document, 'elementFromPoint', { configurable: true, value: hit });
});
afterEach(() => {
    cleanup();
    vi.restoreAllMocks();
    if (originalHit) Object.defineProperty(document, 'elementFromPoint', originalHit);
    else delete document.elementFromPoint;
});
function Example({ initial = '', options = ['I', 'like', 'apples'], disabled = false }) {
    const [answer, setAnswer] = useState(initial);
    return (
        <WordBankExercise
            data={{ options, answerLang: 'en' }}
            currentAnswer={answer}
            onAnswer={setAnswer}
            disabled={disabled}
        />
    );
}
const answer = () => screen.queryByText(/.+/, { selector: '.word-bank-sentence' })?.textContent || '';
const chosen = () => screen.getByRole('group', { name: 'Összeállított válasz' });
const bank = () => screen.getByRole('group', { name: 'Választható szavak' });
const card = (word, group = bank()) => within(group).getByRole('button', { name: word });
const choosePosition = node => fireEvent.keyDown(node, { key: 'Enter', shiftKey: true });
const point = (pointerType = 'mouse', extra = {}) => ({
    pointerId: 1,
    pointerType,
    isPrimary: true,
    button: 0,
    clientX: 10,
    clientY: 10,
    ...extra,
});
function begin(node, pointerType = 'mouse') {
    fireEvent.pointerDown(node, point(pointerType));
    fireEvent.pointerMove(node, point(pointerType, { clientX: 40, clientY: 40 }));
}
function end(node, target, pointerType = 'mouse') {
    hit.mockReturnValue(target);
    fireEvent.pointerUp(node, point(pointerType, { clientX: 40, clientY: 40 }));
}

it.each(['mouse', 'touch', 'pen'])(
    'drags an available word into the answer using %s and suppresses the following compatibility click',
    pointerType => {
        render(<Example />);
        const source = card('I');
        hit.mockReturnValue(chosen());
        begin(source, pointerType);
        expect(screen.queryByRole('button', { name: /Beszúrás/ })).not.toBeInTheDocument();
        end(source, chosen(), pointerType);
        fireEvent.click(source);
        expect(answer()).toBe('I');
        expect(within(chosen()).getByRole('button', { name: 'I' })).toHaveFocus();
        expect(within(bank()).queryByRole('button', { name: 'I' })).not.toBeInTheDocument();
    }
);
it('reorders a selected word to an exact insertion position without modifying the answer while dragging', () => {
    render(<Example initial="I like apples" />);
    const source = card('apples', chosen());
    hit.mockReturnValue(chosen());
    begin(source);
    expect(answer()).toBe('I like apples');
    const firstWord = card('I', chosen());
    vi.spyOn(firstWord, 'getBoundingClientRect').mockReturnValue({ left: 20, width: 100 });
    end(source, firstWord);
    expect(answer()).toBe('apples I like');
    expect(within(chosen()).getByRole('button', { name: 'apples' })).toHaveFocus();
    expect(screen.getByRole('status')).toHaveTextContent('1. helyére mozgatva');
});
it('moves a selected word back to the bank by touch without losing duplicate words', () => {
    render(<Example initial="very very" options={['very', 'very']} />);
    const source = within(chosen()).getAllByRole('button', { name: 'very' })[1];
    hit.mockReturnValue(bank());
    begin(source, 'touch');
    end(source, bank(), 'touch');
    expect(answer()).toBe('very');
    expect(within(chosen()).getAllByRole('button', { name: 'very' })).toHaveLength(1);
    expect(within(bank()).getAllByRole('button', { name: 'very' })).toHaveLength(1);
});
it('offers explicit insertion positions without dragging and restores focus to the moved word', () => {
    render(<Example initial="I apples" />);
    choosePosition(card('like'));
    const slot = screen.getByRole('button', { name: 'Beszúrás a válasz 3. helyére' });
    expect(slot).toHaveFocus();
    fireEvent.click(screen.getByRole('button', { name: 'Beszúrás a válasz 2. helyére' }));
    expect(answer()).toBe('I like apples');
    expect(within(chosen()).getByRole('button', { name: 'like' })).toHaveFocus();
});
it.each([false, true])('supports focused-card arrows and Home/End (legacy Alt: %s)', altKey => {
    render(<Example initial="I like apples" />);
    fireEvent.keyDown(within(chosen()).getByRole('button', { name: 'apples' }), { key: 'ArrowLeft', altKey });
    expect(answer()).toBe('I apples like');
    expect(within(chosen()).getByRole('button', { name: 'apples' })).toHaveFocus();
    fireEvent.keyDown(within(chosen()).getByRole('button', { name: 'apples' }), { key: 'Home', altKey });
    expect(answer()).toBe('apples I like');
    fireEvent.keyDown(within(chosen()).getByRole('button', { name: 'apples' }), { key: 'End', altKey });
    expect(answer()).toBe('I like apples');
    expect(within(chosen()).getByRole('button', { name: 'apples' })).toHaveAttribute('lang', 'en');
    fireEvent.keyDown(within(chosen()).getByRole('button', { name: 'apples' }), { key: 'ArrowRight', altKey });
    expect(answer()).toBe('I like apples');
});
it('cancels click movement with Escape and keeps the original answer', () => {
    render(<Example initial="I like apples" />);
    choosePosition(card('like', chosen()));
    fireEvent.keyDown(document.activeElement, { key: 'Escape' });
    expect(answer()).toBe('I like apples');
    expect(screen.queryByRole('button', { name: /Beszúrás/ })).not.toBeInTheDocument();
    expect(within(chosen()).getByRole('button', { name: 'like' })).toHaveFocus();
    expect(screen.getByRole('status')).toHaveTextContent('megszakítva');
});
it.each(['pointerCancel', 'lostPointerCapture'])('cancels %s without committing a partially dragged answer', event => {
    render(<Example initial="I apples" />);
    const source = card('like');
    hit.mockReturnValue(chosen());
    begin(source);
    fireEvent[event](source, point());
    end(source, chosen());
    expect(answer()).toBe('I apples');
    expect(screen.queryByRole('button', { name: /Beszúrás/ })).not.toBeInTheDocument();
});
it('does not accept drops outside the originating exercise or from a second pointer', () => {
    render(
        <>
            <Example />
            <Example initial="I" />
        </>
    );
    const groups = screen.getAllByRole('group', { name: 'Összeállított válasz' });
    const banks = screen.getAllByRole('group', { name: 'Választható szavak' });
    const source = card('like', banks[0]);
    hit.mockReturnValue(groups[0]);
    begin(source);
    fireEvent.pointerUp(source, point('touch', { pointerId: 2, clientX: 40, clientY: 40 }));
    expect(within(groups[0]).queryByRole('button', { name: 'like' })).not.toBeInTheDocument();
    end(source, groups[1]);
    expect(within(groups[0]).queryByRole('button', { name: 'like' })).not.toBeInTheDocument();
    expect(within(groups[1]).getByRole('button', { name: 'I' })).toBeInTheDocument();
});
it('does not begin dragging for a right click or a short movement', () => {
    render(<Example />);
    const source = card('I');
    fireEvent.pointerDown(source, point('mouse', { button: 2 }));
    fireEvent.pointerMove(source, point('mouse', { clientX: 40 }));
    expect(screen.queryByRole('button', { name: /Beszúrás/ })).not.toBeInTheDocument();
    fireEvent.pointerDown(source, point());
    fireEvent.pointerMove(source, point('mouse', { clientX: 13, clientY: 12 }));
    fireEvent.pointerUp(source, point());
    expect(answer()).toBe('');
    expect(screen.queryByRole('button', { name: /Beszúrás/ })).not.toBeInTheDocument();
    fireEvent.click(source);
    expect(answer()).toBe('I');
});
it('cancels when checking disables the exercise and does not resume the gesture when unlocked', () => {
    const changed = vi.fn(),
        data = { options: ['I', 'like'], answerLang: 'en' };
    const view = render(<WordBankExercise data={data} currentAnswer="I" onAnswer={changed} />);
    const source = card('like');
    hit.mockReturnValue(chosen());
    begin(source);
    view.rerender(<WordBankExercise data={data} currentAnswer="I" onAnswer={changed} disabled />);
    screen.getAllByRole('button').forEach(button => expect(button).toBeDisabled());
    view.rerender(<WordBankExercise data={data} currentAnswer="I" onAnswer={changed} />);
    fireEvent.pointerUp(card('like'), point());
    expect(changed).not.toHaveBeenCalled();
    expect(screen.queryByRole('button', { name: /Beszúrás/ })).not.toBeInTheDocument();
});
it('does not overwrite an externally restored answer with a stale drag', () => {
    const changed = vi.fn(),
        data = { options: ['I', 'like', 'apples'], answerLang: 'en' };
    const view = render(<WordBankExercise data={data} currentAnswer="I" onAnswer={changed} />);
    const source = card('like');
    hit.mockReturnValue(chosen());
    begin(source);
    view.rerender(<WordBankExercise data={data} currentAnswer="apples" onAnswer={changed} />);
    end(source, chosen());
    expect(changed).not.toHaveBeenCalled();
    expect(answer()).toBe('apples');
});
it('uses the hovered word geometry to choose the before/after insertion boundary', () => {
    render(<Example initial="I apples" />);
    const source = card('like');
    const target = within(chosen()).getByRole('button', { name: 'apples' }).closest('[data-word-bank-selected]');
    vi.spyOn(target.querySelector('.word-token'), 'getBoundingClientRect').mockReturnValue({ left: 20, width: 100 });
    hit.mockReturnValue(target);
    begin(source);
    end(source, target);
    expect(answer()).toBe('I like apples');
});

it('drags the word itself without adding handles, cancellation buttons or changing target geometry', () => {
    render(<Example initial="I apples" />);
    const source = card('like');
    const buttonCount = screen.getAllByRole('button').length;
    const originalChildren = [...chosen().children];

    const target = card('apples', chosen());
    vi.spyOn(target, 'getBoundingClientRect').mockReturnValue({ left: 20, width: 100 });
    hit.mockReturnValue(target);
    begin(source);

    expect(source).toHaveClass('word-token');
    expect(document.querySelector('.word-bank-handle')).not.toBeInTheDocument();
    expect(screen.queryByRole('button', { name: 'Mozgatás megszakítása' })).not.toBeInTheDocument();
    expect(screen.getAllByRole('button')).toHaveLength(buttonCount);
    expect([...chosen().children]).toEqual(originalChildren);
    expect(card('apples', chosen()).parentElement).toHaveClass('word-bank-insert-before');

    fireEvent.keyDown(source, { key: 'Escape' });
    end(source, chosen());
    expect(answer()).toBe('I apples');
});

it.each(['ArrowLeft', 'ArrowRight', 'Home', 'End'])('consumes %s on a focused card, including boundary moves', key => {
    render(<Example initial="I" />);
    const event = new KeyboardEvent('keydown', { key, altKey: true, bubbles: true, cancelable: true });
    fireEvent(card('I', chosen()), event);
    expect(event.defaultPrevented).toBe(true);
    expect(answer()).toBe('I');
});

it('inserts into the gap between cards using their existing geometry', () => {
    render(<Example initial="I apples" />);
    vi.spyOn(card('I', chosen()).parentElement, 'getBoundingClientRect').mockReturnValue({
        left: 0,
        right: 30,
        top: 0,
        bottom: 60,
        width: 30,
    });
    vi.spyOn(card('apples', chosen()).parentElement, 'getBoundingClientRect').mockReturnValue({
        left: 50,
        right: 150,
        top: 0,
        bottom: 60,
        width: 100,
    });
    const source = card('like');
    hit.mockReturnValue(chosen());
    begin(source);
    end(source, chosen());
    expect(answer()).toBe('I like apples');
});
