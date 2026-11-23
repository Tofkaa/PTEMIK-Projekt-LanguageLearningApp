import { useId } from 'react';
import { Dropdown } from 'react-bootstrap';
import { useTheme } from '../context/ThemeContext';
import UiIcon from './UiIcon';

const themes = {
    system: { label: 'Rendszer', icon: 'contrast' },
    light: { label: 'Világos', icon: 'sun' },
    dark: { label: 'Sötét', icon: 'moon' },
};

export default function ThemeToggle() {
    const { themePreference, setThemePreference } = useTheme();
    const id = useId();
    const selected = themes[themePreference];

    return <Dropdown align="end" className="theme-picker flex-shrink-0">
        <Dropdown.Toggle id={id} variant="outline-info" size="sm"
            aria-label={`Megjelenési téma, jelenleg ${selected.label}`}>
            <UiIcon name={selected.icon} />
        </Dropdown.Toggle>
        <Dropdown.Menu aria-labelledby={id}>
            {Object.entries(themes).map(([value, item]) =>
                <Dropdown.Item key={value} as="button" active={value === themePreference}
                    aria-pressed={value === themePreference} onClick={() => setThemePreference(value)}>
                    {item.label}
                </Dropdown.Item>
            )}
        </Dropdown.Menu>
    </Dropdown>;
}
