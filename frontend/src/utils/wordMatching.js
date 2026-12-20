export function encodeMatching(pairs) {
    return Object.keys(pairs).sort().map(word => `${word}:${pairs[word]}`).join(',');
}

export function decodeMatching(answer) {
    return Object.fromEntries(answer.split(',').filter(pair => pair.includes(':')).map(pair => pair.split(':')));
}

export function matchingComplete(board, answer) {
    return Object.keys(decodeMatching(answer)).length === board.words.length;
}

export function matchingDescription(board, answer) {
    const pairs = decodeMatching(answer);
    return board.words.flatMap(word => {
        const meaning = board.meanings.find(card => card.id === pairs[word.id]);
        return meaning ? [`${word.text} – ${meaning.text}`] : [];
    }).join(', ');
}
