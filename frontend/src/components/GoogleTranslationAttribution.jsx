import colorBadge from '../assets/google-translate-color.png';
import whiteBadge from '../assets/google-translate-white.png';

export default function GoogleTranslationAttribution({ provider }) {
    if (provider !== 'GOOGLE_TRANSLATE') return null;

    return <a href="https://translate.google.com/" className="d-inline-block mt-1">
        <img src={colorBadge} alt="Powered by Google Translate" className="google-translation-badge google-translation-badge-color" />
        <img src={whiteBadge} alt="Powered by Google Translate" className="google-translation-badge google-translation-badge-white" />
    </a>;
}
