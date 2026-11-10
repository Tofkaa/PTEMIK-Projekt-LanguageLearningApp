import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { cleanup, fireEvent, render, screen } from '@testing-library/react';
import ExerciseAudio from '../ExerciseAudio';
import { safeAudioUrl } from '../../utils/contentUrl';

const exercise = { exerciseId: 'a', audioUrl: '/media/audio/test.wav', content: {
    audioLang: 'en', audioTranscript: 'Protected transcript', audioAlternative: 'Alternative question', audioAlternativeLang: 'hu',
} };
beforeEach(() => {
    vi.spyOn(HTMLMediaElement.prototype, 'pause').mockImplementation(() => {});
    vi.spyOn(HTMLMediaElement.prototype, 'load').mockImplementation(() => {});
});
afterEach(() => { cleanup(); vi.restoreAllMocks(); });
describe('audio question', () => {
    it('requires manual playback and never renders a transcript from prompt content', () => {
        const { container } = render(<ExerciseAudio exercise={exercise} />);
        expect(container.querySelector('audio')).not.toHaveAttribute('autoplay');
        expect(container.querySelector('audio')).toHaveAttribute('preload', 'none');
        expect(screen.queryByText('Protected transcript')).not.toBeInTheDocument();
        fireEvent.click(screen.getByRole('button', { name: 'Szöveges alternatíva' }));
        expect(screen.getByText('Alternative question')).toHaveAttribute('lang', 'hu');
    });
    it('retries failures without producing an answer and releases the old media on task change', () => {
        const { container, rerender } = render(<ExerciseAudio exercise={exercise} />);
        const previous = container.querySelector('audio');
        fireEvent.error(previous);
        expect(screen.getByRole('status')).toHaveTextContent('Az időmérés tovább fut');
        fireEvent.click(screen.getByRole('button', { name: 'Hang újratöltése' }));
        expect(previous.load).toHaveBeenCalledOnce();
        expect(previous).toHaveAttribute('preload', 'auto');
        rerender(<ExerciseAudio exercise={{ ...exercise, exerciseId: 'b' }} transcript="Released transcript" />);
        expect(previous.pause).toHaveBeenCalled();expect(previous).not.toHaveAttribute('src');
        expect(screen.getByText('Released transcript')).toHaveAttribute('lang', 'en');
    });
    it('pauses another preview before playing', () => {
        const { container }=render(<><ExerciseAudio exercise={exercise} /><ExerciseAudio exercise={{...exercise, exerciseId:'b'}} /></>);
        const [first, second]=container.querySelectorAll('audio');
        fireEvent.play(first);fireEvent.play(second);expect(first.pause).toHaveBeenCalledOnce();
    });
    it.each(['//evil.test/a.mp3','http://res.cloudinary.com/a.mp3','/media/audio/../a.mp3','/media/audio/%2e%2e/a.mp3',
        'https://evil.test/a.mp3','https://res.cloudinary.com/a.svg','data:audio/mp3;base64,AAA'])('blocks %s', source => {
        expect(safeAudioUrl(source)).toBeNull();
        const {container}=render(<ExerciseAudio exercise={{...exercise,audioUrl:source}} />);
        expect(container.querySelector('audio')).toBeNull();
    });
});
