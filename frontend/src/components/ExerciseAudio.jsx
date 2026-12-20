import { useEffect, useRef, useState } from 'react';
import { safeAudioUrl } from '../utils/contentUrl';

let activeAudio = null;

/** A new task/retry gets its own media element; never autoplay or grade a media failure. */
export default function ExerciseAudio({ exercise, transcript }) {
    const source = exercise?.audioUrl;
    if (!source) return null;
    return (
        <AudioPlayer
            key={`${exercise.exerciseId}:${source}`}
            source={source}
            content={exercise.content || {}}
            transcript={transcript}
        />
    );
}

function AudioPlayer({ source, content, transcript }) {
    const ref = useRef(null);
    const [status, setStatus] = useState('idle');
    const [alternative, setAlternative] = useState(false);
    const url = safeAudioUrl(source);
    useEffect(() => {
        const media = ref.current;
        return () => {
            if (!media) return;
            media.pause();
            media.removeAttribute('src');
            media.load();
            if (activeAudio === media) activeAudio = null;
        };
    }, []);
    return (
        <section
            aria-label="Hangos kérdés"
            className="border rounded p-3 mb-3 w-100"
            style={{ minHeight: 130, maxWidth: 800 }}
        >
            <p className="mb-2">Hallgasd meg a hangot! Kézzel indítható, korlátlanul újrahallgatható.</p>
            {url && (
                <audio
                    ref={ref}
                    controls
                    preload="none"
                    src={url}
                    aria-label="Feladat hangjának lejátszása"
                    style={{ width: '100%', height: 54 }}
                    onPlay={() => {
                        if (activeAudio && activeAudio !== ref.current) activeAudio.pause();
                        activeAudio = ref.current;
                        setStatus(ref.current.readyState < 3 ? 'loading' : 'ready');
                    }}
                    onCanPlay={() => setStatus('ready')}
                    onWaiting={() => setStatus('loading')}
                    onPlaying={() => setStatus('ready')}
                    onError={() => setStatus('error')}
                />
            )}
            <div role="status" className="small" style={{ minHeight: 24 }}>
                {!url
                    ? 'A hang forrása nem engedélyezett.'
                    : status === 'error'
                      ? 'A hang nem tölthető be. Próbáld újra, vagy jelezd az oktatónak. Az időmérés tovább fut.'
                      : status === 'loading'
                        ? 'Hang betöltése…'
                        : ''}
            </div>
            {url && status === 'error' && (
                <button
                    type="button"
                    className="btn btn-outline-info btn-sm"
                    onClick={() => {
                        setStatus('loading');
                        ref.current.preload = 'auto';
                        ref.current.load();
                    }}
                >
                    Hang újratöltése
                </button>
            )}
            {content.audioAlternative && (
                <div className="mt-2">
                    <button
                        type="button"
                        className="btn btn-outline-info btn-sm"
                        aria-expanded={alternative}
                        onClick={() => setAlternative(value => !value)}
                    >
                        Szöveges alternatíva
                    </button>
                    {alternative && (
                        <p className="mt-2 mb-0" lang={content.audioAlternativeLang}>
                            {content.audioAlternative}
                        </p>
                    )}
                </div>
            )}
            {transcript && (
                <div className="mt-2">
                    <strong>Leirat: </strong>
                    <span lang={content.audioLang}>{transcript}</span>
                </div>
            )}
        </section>
    );
}
