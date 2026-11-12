const labels = {
    MULTIPLE_CHOICE: 'Feleletválasztás',
    WORD_BANK: 'Szóbank',
    WORD_MATCHING: 'Szópárosítás',
    TRANSLATION: 'Fordítás',
    IMAGE_CHOICE: 'Képes választás',
};

export const exerciseTypeLabel = type => labels[type] || 'Ismeretlen feladattípus';
