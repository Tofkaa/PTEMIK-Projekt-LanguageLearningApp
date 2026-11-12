export default function WordMatchingPreview({ board, pairs, wordLang = board?.wordLang }) {
    return <>
        {board && <div className="row g-2 my-2">
            {[
                { title: 'Idegen szavak', cards: board.words, lang: wordLang },
                { title: 'Magyar jelentések', cards: board.meanings, lang: 'hu' },
            ].map(({ title, cards, lang }) => <section key={title} className="col-6" aria-label={title}>
                <strong>{title}</strong>
                <ul className="list-unstyled d-grid gap-1 mb-0 mt-1" lang={lang}>
                    {cards.map(card => <li key={card.id} className="border rounded px-2 py-1 text-break">{card.text}</li>)}
                </ul>
            </section>)}
        </div>}
        {pairs?.length > 0 && <section aria-label="Helyes párok" className="mt-2">
            <strong>Helyes párok</strong>
            <ul className="mb-0 mt-1">
                {pairs.map(({ word, meaning }) => <li key={word}>
                    <span lang={wordLang}>{word}</span> – <span lang="hu">{meaning}</span>
                </li>)}
            </ul>
        </section>}
    </>;
}
