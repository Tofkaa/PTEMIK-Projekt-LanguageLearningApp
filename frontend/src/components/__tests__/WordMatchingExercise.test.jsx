import { act, fireEvent, render, screen } from '@testing-library/react';
import { useState } from 'react';
import { expect, it, vi } from 'vitest';
import WordMatchingExercise from '../exercises/WordMatchingExercise';
import { matchingComplete } from '../../utils/wordMatching';

const board = {
    wordLang: 'en',
    words: [{ id: 'a', text: 'apple' }, { id: 'b', text: 'pear' }, { id: 'c', text: 'peach' }, { id: 'd', text: 'plum' }],
    meanings: [{ id: 'D', text: 'szilva' }, { id: 'C', text: 'barack' }, { id: 'B', text: 'körte' }, { id: 'A', text: 'alma' }],
};

it('keeps a strict answer editable without announcing correctness', () => {
    function StrictExercise() {
        const [answer, setAnswer] = useState('');
        return <>
            <WordMatchingExercise board={board} currentAnswer={answer} onAnswer={setAnswer} />
            <button disabled={!matchingComplete(board, answer)}>Beadás</button>
        </>;
    }
    render(<StrictExercise />);
    const apple = screen.getByRole('button', { name: 'apple' });
    expect(apple).toHaveClass('btn-matching-neutral');
    expect(apple).toHaveAttribute('lang', 'en');
    expect(screen.getByRole('button', { name: 'körte' })).toHaveAttribute('lang', 'hu');
    fireEvent.click(apple);
    fireEvent.click(screen.getByRole('button', { name: 'körte' }));
    expect(apple).toHaveAccessibleName('apple');
    expect(apple).toHaveAccessibleDescription('(1. pár)');
    const label = document.getElementById(apple.getAttribute('aria-labelledby'));
    expect(label).toHaveAttribute('lang', 'en');
    const description = document.getElementById(apple.getAttribute('aria-describedby'));
    expect(description).toHaveAttribute('lang', 'hu');
    expect(screen.getByRole('button', { name: /körte/ })).toHaveTextContent('1. pár');
    expect(screen.getByRole('status')).toHaveTextContent('1 / 4 pár');
    expect(screen.getByRole('button', { name: 'Beadás' })).toBeDisabled();
    fireEvent.click(screen.getByRole('button', { name: /apple/ }));
    fireEvent.click(screen.getByRole('button', { name: 'alma' }));
    expect(screen.getByRole('button', { name: /alma/ })).toHaveTextContent('1. pár');
    expect(screen.getByRole('button', { name: 'körte' })).toBeEnabled();
});

it('submits only completed pair gestures and restores focus to the active word after an error', () => {
    const onMatch = vi.fn();
    const view = render(<WordMatchingExercise board={board} onMatch={onMatch} />);
    const apple = screen.getByRole('button', { name: 'apple' });
    fireEvent.click(apple);
    expect(onMatch).not.toHaveBeenCalled();
    fireEvent.click(screen.getByRole('button', { name: 'körte' }));
    expect(onMatch).toHaveBeenCalledExactlyOnceWith('a', 'B');
    view.rerender(<WordMatchingExercise board={board} onMatch={onMatch} disabled />);
    view.rerender(<WordMatchingExercise board={board} onMatch={onMatch} status={{
        progress: { revision: 1, activeWord: 'a', misses: 1, rejected: ['B'], pairs: {} },
        errorsAllowed: 2, finished: false, correct: false,
    }} />);
    expect(apple).toHaveFocus();
    expect(apple).toHaveClass('btn-outline-danger');
    expect(screen.getByRole('button', { name: 'körte' })).toHaveClass('btn-outline-danger');
    expect(screen.getByRole('button', { name: 'pear' })).toBeDisabled();
    expect(screen.getByRole('status')).toHaveTextContent('még 1 hiba fér bele');
    fireEvent.click(screen.getByRole('button', { name: 'alma' }));
    expect(onMatch).toHaveBeenLastCalledWith('a', 'A');
});

it('clears the red markers shortly after the server rejects a pair', () => {
    vi.useFakeTimers();
    try {
        const onMatch = vi.fn();
        const view = render(<WordMatchingExercise board={board} onMatch={onMatch} />);
        fireEvent.click(screen.getByRole('button', { name: 'apple' }));
        fireEvent.click(screen.getByRole('button', { name: 'körte' }));
        view.rerender(<WordMatchingExercise board={board} onMatch={onMatch} status={{
            progress: { revision: 1, activeWord: 'a', misses: 1, rejected: ['B'], pairs: {} },
            errorsAllowed: 2, finished: false, correct: false,
        }} />);
        expect(screen.getByRole('button', { name: 'apple' })).toHaveClass('btn-outline-danger');
        act(() => vi.advanceTimersByTime(900));
        expect(screen.getByRole('button', { name: 'apple' })).not.toHaveClass('btn-outline-danger');
        expect(screen.getByRole('button', { name: 'körte' })).toBeDisabled();
    } finally {
        vi.useRealTimers();
    }
});
