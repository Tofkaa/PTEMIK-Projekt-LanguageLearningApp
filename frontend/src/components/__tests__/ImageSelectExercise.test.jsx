import { fireEvent, render, screen } from '@testing-library/react';
import { describe, expect, it, vi } from 'vitest';
import ImageSelectExercise from '../exercises/ImageSelectExercise';

const exercise = { content: { imageOptions: [1, 2, 3, 4].map(number => ({
    id: String(number), url: `/images/${number}.png`, alt: `${number}. képleírás`,
})) } };

describe('ImageSelectExercise', () => {
    it('offers four native radio cards and reports the selected card id', () => {
        const onAnswer = vi.fn();
        render(<ImageSelectExercise exercise={exercise} currentAnswer="2" onAnswer={onAnswer} />);
        const radios = screen.getAllByRole('radio');
        expect(radios).toHaveLength(4);
        expect(radios[1]).toBeChecked();
        expect(screen.getByRole('img', { name: '1. képleírás' })).toHaveAttribute('src', '/images/1.png');
        fireEvent.click(radios[2]);
        expect(onAnswer).toHaveBeenCalledWith('3');
    });
    it('does not load an unsupported image source', () => {
        render(<ImageSelectExercise exercise={{ content: { imageOptions: [{ id: '1', url: 'https://evil.test/pixel', alt: 'Kép' }] } }}
            currentAnswer="" onAnswer={() => {}} />);
        expect(screen.queryByRole('img', { name: 'Kép' })).not.toBeInTheDocument();
        expect(screen.getByText('Kép nem elérhető')).toBeInTheDocument();
    });
});
