import './cosmeticPatterns.css';

const PATTERNS = new Set(['SOLID', 'BOTANICAL', 'STARS', 'PAPER', 'WAVES']);
const HEX = /^#[a-f0-9]{6}$/i;

export function cosmeticStyle(appearance) {
    if (!appearance || !HEX.test(appearance.color) || !HEX.test(appearance.accent)
        || !PATTERNS.has(appearance.pattern)) return null;
    return { '--cosmetic-color': appearance.color, '--cosmetic-accent': appearance.accent };
}

export const ITEM_KINDS = { FRAME: 'Avatarkeret', BACKGROUND: 'Profilháttér', BIOGRAPHY: 'Bemutatkozás' };
