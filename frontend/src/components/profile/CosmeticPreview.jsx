import { ProfileAvatar } from './ProfileLink';
import { ProfileBackdrop } from './ProfileBackdrop';


export default function CosmeticPreview({ item, picture }) {
    if (item.kind === 'FRAME') {
        return <div className="profile-backdrop-preview bg-body-tertiary rounded">
            <ProfileAvatar url={picture} frame={item.appearance} size={76} />
        </div>;
    }
    if (item.kind === 'BACKGROUND') {
        return <ProfileBackdrop appearance={item.appearance} className="profile-backdrop-preview">
            <ProfileAvatar url={picture} size={52} />
        </ProfileBackdrop>;
    }
    return <div className="profile-backdrop-preview bg-body-tertiary rounded">
        <span className="border rounded px-3 py-2">A bemutatkozásod helye</span>
    </div>;
}
