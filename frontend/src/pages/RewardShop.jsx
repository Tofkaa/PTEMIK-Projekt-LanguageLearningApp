import TimedSuccessFeedback from '../components/TimedSuccessFeedback';
import BiographyEditor from '../components/profile/BiographyEditor';
import { useCallback, useContext, useEffect, useRef, useState } from 'react';
import { Alert, Button, Card, Container, Modal, Spinner } from 'react-bootstrap';
import { Link } from 'react-router-dom';
import api from '../services/api';
import { useNotifications } from '../context/NotificationContext';
import { useAuth } from '../context/AuthContext';
import { AvatarFramesContext } from '../context/avatarFrames';
import CosmeticPreview from '../components/profile/CosmeticPreview';
import { ITEM_KINDS } from '../components/profile/cosmeticAppearance';

const options = { skipGlobalError: true };
const failures = {
    PRICE_CHANGED: 'Az ár közben megváltozott. Ellenőrizd és erősítsd meg az új árat.',
    UNAVAILABLE: 'Ez az elem már nem vásárolható meg.',
    INSUFFICIENT_BALANCE: 'Nincs elegendő jutalompontod.',
};
const messageFor = (error, fallback) => error.response?.data?.message || fallback;

function ShopContent({ user }) {
    const frames = useContext(AvatarFramesContext);
    const refreshBalance = useNotifications()?.refreshNotifications;
    const [shop, setShop] = useState(null);
    const [selection, setSelection] = useState(null);
    const [busy, setBusy] = useState(false);
    const [notice, setNotice] = useState('');
    const heading = useRef(null);
    const [error, setError] = useState('');
    const [purchaseError, setPurchaseError] = useState('');

    const load = useCallback(async signal => {
        try {
            const { data } = await api.get('/rewards/shop', { ...options, signal });
            if (!signal?.aborted) setShop(data);
        } catch (failure) {
            if (!signal?.aborted) setError(messageFor(failure, 'A profilbolt betöltése sikertelen.'));
        }
    }, []);

    useEffect(() => {
        const controller = new AbortController();
        void load(controller.signal);
        return () => controller.abort();
    }, [load]);

    async function purchase() {
        if (busy) return;
        setBusy(true);
        setPurchaseError('');
        setError('');
        try {
            const { data } = await api.post(
                '/rewards/shop/' + selection.id + '/purchase',
                { price: selection.price },
                options
            );
            setShop(previous => ({ ...previous, balance: data.balance }));
            void refreshBalance?.();
            setSelection(null);
            setNotice(data.status === 'ALREADY_OWNED' ? 'Ez az elem már a tiéd.' : 'Sikeres vásárlás.');
            await load();
        } catch (failure) {
            const data = failure.response?.data;
            if (data?.status === 'PRICE_CHANGED') setSelection(previous => ({ ...previous, price: data.price }));
            if (data?.status === 'UNAVAILABLE') setSelection(previous => ({ ...previous, active: false }));
            if (typeof data?.balance === 'number') setShop(previous => ({ ...previous, balance: data.balance }));
            setPurchaseError(failures[data?.status] || messageFor(failure, 'A vásárlás sikertelen.'));
            await load();
        } finally {
            setBusy(false);
        }
    }

    async function equip(entry) {
        setError('');
        setNotice('');
        setBusy(true);
        const { item, equipped } = entry;
        try {
            await api.put('/rewards/equipment', { kind: item.kind, itemId: equipped ? null : item.id }, options);
            if (item.kind === 'FRAME') frames?.set(user.userId, equipped ? null : item.appearance);
            setNotice(equipped ? 'Visszaállítottad az alapértelmezett megjelenést.' : 'A dísz beállítva.');
            await load();
        } catch (failure) {
            setError(messageFor(failure, 'A dísz beállítása sikertelen.'));
        } finally {
            setBusy(false);
        }
    }

    return (
        <Container className="py-4">
            <Link to="/profile">Vissza a profilomra</Link>
            <header className="d-flex flex-wrap align-items-center justify-content-between gap-3 my-3">
                <h1 ref={heading} tabIndex={-1} className="h2 mb-0">
                    Profilbolt
                </h1>
                {shop && (
                    <p className="mb-0 fw-bold" aria-live="polite">
                        Egyenleg: {shop.balance} RP
                    </p>
                )}
            </header>
            <TimedSuccessFeedback
                message={notice ? { id: notice, text: notice } : null}
                focusTarget={heading}
                onDismiss={() => setNotice('')}
            />
            {error && (
                <Alert variant="danger">
                    {error}
                    {!shop && (
                        <Button
                            className="ms-2"
                            size="sm"
                            onClick={() => {
                                setError('');
                                void load();
                            }}
                        >
                            Újrapróbálás
                        </Button>
                    )}
                </Alert>
            )}
            {!shop && !error && (
                <p role="status">
                    <Spinner size="sm" aria-hidden="true" /> A profilbolt betöltése…
                </p>
            )}
            {shop?.biography && <BiographyEditor biography={shop.biography} />}
            {shop?.items.length === 0 && <p>A kínálat jelenleg üres.</p>}
            <div className="row g-3">
                {shop?.items.map(entry => {
                    const { item, owned, equipped } = entry;
                    return (
                        <article className="col-sm-6 col-xl-4" key={item.id}>
                            <Card className="h-100">
                                <Card.Body className="d-flex flex-column gap-2">
                                    <CosmeticPreview item={item} picture={user.profilePictureUrl} />
                                    <p className="small text-body-secondary mb-0">{ITEM_KINDS[item.kind]}</p>
                                    <h2 className="h5 mb-0">{item.name}</h2>
                                    <p className="mb-1">{item.description}</p>
                                    <p className="fw-semibold mt-auto mb-1">
                                        {owned ? (equipped ? 'Használatban' : 'Megszerezve') : item.price + ' RP'}
                                    </p>
                                    {!item.active && <p className="small mb-1">Új vásárlásra felfüggesztve</p>}
                                    {owned && item.kind === 'BIOGRAPHY' && (
                                        <a className="btn btn-outline-info" href="#reward-biography-editor">
                                            Bemutatkozás szerkesztése
                                        </a>
                                    )}
                                    {owned && item.kind !== 'BIOGRAPHY' && (
                                        <Button
                                            disabled={busy}
                                            variant="outline-info"
                                            aria-label={item.name + (equipped ? ' levétele' : ' beállítása')}
                                            onClick={() => equip(entry)}
                                        >
                                            {equipped ? 'Levétel' : 'Beállítás'}
                                        </Button>
                                    )}
                                    {!owned && (
                                        <Button
                                            variant="info"
                                            disabled={busy || shop.balance < item.price}
                                            aria-label={item.name + ' megvásárlása'}
                                            onClick={() => {
                                                setSelection(item);
                                                setPurchaseError('');
                                                setNotice('');
                                            }}
                                        >
                                            {shop.balance < item.price ? 'Nincs elég pont' : 'Megvásárlás'}
                                        </Button>
                                    )}
                                </Card.Body>
                            </Card>
                        </article>
                    );
                })}
            </div>
            <Modal
                show={Boolean(selection)}
                onHide={() => !busy && setSelection(null)}
                aria-labelledby="reward-purchase-title"
                centered
            >
                {selection && (
                    <>
                        <Modal.Header closeButton={!busy}>
                            <Modal.Title id="reward-purchase-title">{selection.name}</Modal.Title>
                        </Modal.Header>
                        <Modal.Body>
                            <CosmeticPreview item={selection} picture={user.profilePictureUrl} />
                            <p className="mt-3 mb-0">Vásárlás {selection.price} RP-ért.</p>
                            {purchaseError && (
                                <Alert className="mt-2 mb-0" variant="warning">
                                    {purchaseError}
                                </Alert>
                            )}
                        </Modal.Body>
                        <Modal.Footer>
                            <Button variant="secondary" disabled={busy} onClick={() => setSelection(null)}>
                                Mégse
                            </Button>
                            <Button
                                variant="info"
                                disabled={busy || !selection.active || shop.balance < selection.price}
                                onClick={purchase}
                            >
                                {busy ? 'Vásárlás…' : `Megerősítés · ${selection.price} RP`}
                            </Button>
                        </Modal.Footer>
                    </>
                )}
            </Modal>
        </Container>
    );
}

export default function RewardShop() {
    const user = useAuth()?.user;
    return user ? <ShopContent key={user.userId} user={user} /> : null;
}
