export const achievementIcons = {
    trophy: {
        label: 'Trófea',
        path: 'M8 21h8m-4-4v4M7 4h10v7a5 5 0 0 1-10 0V4Zm0 2H3v2a4 4 0 0 0 4 4m10-6h4v2a4 4 0 0 1-4 4',
    },
    medal: { label: 'Érem', path: 'M9 10 5 3h4l3 6 3-6h4l-4 7m3 5a6 6 0 1 1-12 0 6 6 0 0 1 12 0Zm-6-2v4m-1 0h2' },
    star: { label: 'Csillag', path: 'm12 3 2.8 5.8 6.4.9-4.6 4.5 1.1 6.4-5.7-3-5.7 3 1.1-6.4-4.6-4.5 6.4-.9L12 3Z' },
    book: {
        label: 'Könyv',
        path: 'M12 6v14M3 5h4a5 5 0 0 1 5 3 5 5 0 0 1 5-3h4v13h-4a5 5 0 0 0-5 2 5 5 0 0 0-5-2H3V5Z',
    },
    target: {
        label: 'Céltábla',
        path: 'M21 12a9 9 0 1 1-18 0 9 9 0 0 1 18 0Zm-4 0a5 5 0 1 1-10 0 5 5 0 0 1 10 0Zm-4 0a1 1 0 1 1-2 0 1 1 0 0 1 2 0Z',
    },
    flame: {
        label: 'Láng',
        path: 'M12 22c-4 0-7-3-7-7 0-3 2-5 3-6 0 3 2 4 2 4 0-4 4-7 4-11 4 5 5 9 5 13 0 4-3 7-7 7Zm0 0c-2 0-3-2-3-3 0-2 3-4 3-5 2 2 3 3 3 5 0 1-1 3-3 3Z',
    },
    sprout: { label: 'Hajtás', path: 'M12 21v-7m0 1C6 15 3 11 3 6c5 0 9 2 9 8m0-2c0-5 3-8 9-8 0 6-3 9-9 9m-5 8h10' },
    people: {
        label: 'Közösség',
        path: 'M14 8a3 3 0 1 1-6 0 3 3 0 0 1 6 0ZM3 20v-2a5 5 0 0 1 5-5h6a5 5 0 0 1 5 5v2M17 5a3 3 0 0 1 0 6m3 3a4 4 0 0 1 2 4v2',
    },
    diamond: { label: 'Gyémánt', path: 'm3 9 4-5h10l4 5-9 12L3 9Zm0 0h18M9 4 8 9l4 12 4-12-1-5' },
};

const legacyIcons = {
    '🌱': 'sprout',
    '📖': 'book',
    '📚': 'book',
    '🧠': 'book',
    '👑': 'trophy',
    '🎯': 'target',
    '⭐': 'star',
    '🌟': 'star',
    '🏆': 'trophy',
    '🏅': 'medal',
    '🔥': 'flame',
    '🤝': 'people',
    '⚔️': 'target',
    '🌍': 'people',
    '💎': 'diamond',
};

export function achievementIcon(value) {
    const key = value?.startsWith('svg:') ? value.slice(4) : legacyIcons[value];
    return Object.hasOwn(achievementIcons, key) ? achievementIcons[key] : null;
}
