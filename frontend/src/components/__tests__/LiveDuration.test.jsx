import { cleanup, fireEvent, render, screen } from '@testing-library/react';
import { afterEach, expect, it } from 'vitest';
import LiveDuration from '../LiveDuration';

afterEach(cleanup);

it.each([[0, '00:00', '0 perc 0 másodperc'], [31, '00:31', '0 perc 31 másodperc'],
    [3601, '60:01', '60 perc 1 másodperc']])('reads %s seconds only after an explicit request', (seconds, visual, speech) => {
    render(<LiveDuration seconds={seconds} />);
    const button = screen.getByRole('button', { name: 'Eltelt idő lekérése' });
    const readout = document.getElementById(button.getAttribute('aria-controls'));
    expect(button).toHaveTextContent(visual);
    expect(readout).toHaveTextContent('');
    expect(readout).toHaveAttribute('aria-live', 'polite');
    fireEvent.click(button);
    expect(readout).toHaveTextContent(`Eltelt idő: ${speech}`);
});

it('keeps the focused control name and spoken snapshot unchanged while the visual clock ticks', () => {
    const view = render(<LiveDuration seconds={31} />);
    const button = screen.getByRole('button', { name: 'Eltelt idő lekérése' });
    const readout = document.getElementById(button.getAttribute('aria-controls'));
    button.focus();fireEvent.click(button);
    for (let seconds = 32; seconds < 40; seconds++) view.rerender(<LiveDuration seconds={seconds} />);
    expect(button).toHaveFocus();expect(button).toHaveAccessibleName('Eltelt idő lekérése');
    expect(button).toHaveTextContent('00:39');expect(readout).toHaveTextContent('Eltelt idő: 0 perc 31 másodperc');
    expect(button.querySelector('[aria-hidden="true"]')).toHaveTextContent('00:39');
    fireEvent.click(button);expect(readout).toHaveTextContent('Eltelt idő: 0 perc 39 másodperc');
});

it('reports overtime with explicit units only when requested', () => {
    render(<LiveDuration seconds={-74} overtime label="Időtúllépés" />);
    const button = screen.getByRole('button', { name: 'Időtúllépés lekérése' });
    fireEvent.click(button);
    expect(button).toHaveTextContent('+01:14');
    expect(document.getElementById(button.getAttribute('aria-controls'))).toHaveTextContent('Időtúllépés: 1 perc 14 másodperc');
});

it('gives simultaneously mounted clocks separate readouts', () => {
    render(<><LiveDuration seconds={20} label="Hátralévő idő" /><LiveDuration seconds={20} label="Hátralévő idő" /></>);
    const buttons = screen.getAllByRole('button', { name: 'Hátralévő idő lekérése' });
    expect(buttons[0].getAttribute('aria-controls')).not.toBe(buttons[1].getAttribute('aria-controls'));
    fireEvent.click(buttons[1]);
    expect(document.getElementById(buttons[0].getAttribute('aria-controls'))).toBeEmptyDOMElement();
    expect(document.getElementById(buttons[1].getAttribute('aria-controls'))).toHaveTextContent('0 perc 20 másodperc');
});
