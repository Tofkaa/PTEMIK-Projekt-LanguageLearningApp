import { render, screen } from '@testing-library/react';
import { it, expect } from 'vitest';
import ExerciseImage from '../ExerciseImage';

it('does not create a network-capable image element for disallowed lesson content', () => {
    render(<ExerciseImage exercise={{type:'IMAGE_CHOICE', content:{imageUrl:'https://evil.test/pixel'}}} />);
    expect(screen.queryByRole('img')).toBeNull();
    expect(screen.getByRole('status')).toHaveTextContent('A kép forrása nem engedélyezett.');
});
it('preserves accessible approved image content without sending referrers', () => {
    render(<ExerciseImage exercise={{type:'IMAGE_CHOICE', imageUrl:'https://placehold.co/200', content:{imageAlt:'Egy alma'}}} />);
    expect(screen.getByRole('img',{name:'Egy alma'})).toHaveAttribute('referrerpolicy','no-referrer');
});
