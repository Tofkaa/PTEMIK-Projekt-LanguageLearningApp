import './cosmetics.css';

import { cosmeticStyle } from './cosmeticAppearance';

export function ProfileBackdrop({ appearance, children, className = '' }) {
    const style = cosmeticStyle(appearance);
    if (!style) return <div className={className}>{children}</div>;
    const colors = className === 'profile-page' ? { '--profile-color': appearance.color, '--profile-accent': appearance.accent } : style;
    return <div className={`profile-backdrop cosmetic-pattern-${appearance.pattern.toLowerCase()} ${className}`} style={colors}>
        {children}
    </div>;
}
