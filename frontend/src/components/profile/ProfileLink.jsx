import { Link, useInRouterContext } from 'react-router-dom';
import { safeImageUrl } from '../../utils/contentUrl';
import { useAuth } from '../../context/AuthContext.jsx';

export function ProfileAvatar({ url, size = 28 }) {
    const image = safeImageUrl(url);
    return image ? (
        <img src={image} alt="" referrerPolicy="no-referrer" width={size} height={size}
            className="rounded-circle object-fit-cover flex-shrink-0" />
    ) : (
        <span aria-hidden="true" className="rounded-circle bg-secondary bg-opacity-25 d-inline-flex align-items-center justify-content-center flex-shrink-0"
            style={{ width: size, height: size, fontSize: size * 0.55 }}>👤</span>
    );
}

export default function ProfileLink({ userId, name, tag, picture, available = true }) {
    const user = useAuth()?.user;
    const inRouter = useInRouterContext();
    const content = <><ProfileAvatar url={picture} /><span>{name}</span></>;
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
