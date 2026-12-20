import './avatar.css';
import UiIcon from '../UiIcon';
import { Link, useInRouterContext } from 'react-router-dom';
import { safeImageUrl } from '../../utils/contentUrl';
import { useAvatarFrame } from '../../context/avatarFrames';
import { cosmeticStyle } from './cosmeticAppearance';
import { useAuth } from '../../context/AuthContext.jsx';

export function ProfileAvatar({ url, userId, frame, size = 28 }) {
    const appearance = useAvatarFrame(userId, frame);
    const visual = cosmeticStyle(appearance);
    const image = safeImageUrl(url);
    const classes = 'cosmetic-avatar' + (visual ? ' cosmetic-pattern-' + appearance.pattern.toLowerCase() : '');
    return <span aria-hidden="true" className={classes} style={{
        ...visual, width: size, height: size, padding: visual ? Math.max(2, Math.round(size * .08)) : 0,
        fontSize: size * .55,
    }}>
        {image ? <img src={image} alt="" referrerPolicy="no-referrer" className="object-fit-cover" /> :
            <span className="cosmetic-avatar-fallback bg-body-secondary"><UiIcon name="person" /></span>}
    </span>;
}

export default function ProfileLink({ userId, name, tag, picture, available = true }) {
    const user = useAuth()?.user;
    const inRouter = useInRouterContext();
    const content = <><ProfileAvatar url={picture} userId={available ? userId : null} /><span>{name}</span></>;
    const className = 'd-inline-flex align-items-center gap-2 fw-semibold';
    const linkable = inRouter && available && userId && (user?.verified || user?.isVerified || user?.userId === userId);
    return <>
        {linkable ? <Link className={className + ' link-info'} to={user?.userId === userId ? '/profile' : '/profile/' + userId}
            state={{ fromProfileLink: true }}>
            {content}
        </Link> : <span className={className}>{content}</span>}
        {tag && <> <span className="text-body-secondary ms-1">#{tag}</span></>}
    </>;
}
