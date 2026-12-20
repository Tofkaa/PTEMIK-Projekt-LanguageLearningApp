import UiIcon from './UiIcon';
import { useState, useRef, useCallback } from 'react';
import { Row, Col, Button, Spinner, Modal } from 'react-bootstrap';
import Cropper from 'react-easy-crop';
import api from '../services/api.jsx';
import { ProfileAvatar } from './profile/ProfileLink';
import { safeError } from '../utils/safeError';
import getCroppedImg from '../utils/cropImage.js';
import ImageCropControls from './ImageCropControls';
import LearningFeedback from './LearningFeedback';
import ConfirmActionDialog from './ConfirmActionDialog';

/** Owns the file, crop and upload lifecycle, including modal focus restoration. */
export default function ProfilePictureSettings({ user, setUser }) {
    const [isUploadingImage, setIsUploadingImage] = useState(false);
    const [imageMessage, setImageMessage] = useState({ type: '', text: '' });
    const [confirmDelete, setConfirmDelete] = useState(false);
    const fileInputRef = useRef(null);

    const [imageSrc, setImageSrc] = useState(null);
    const [showCropModal, setShowCropModal] = useState(false);
    const [crop, setCrop] = useState({ x: 0, y: 0 });
    const [zoom, setZoom] = useState(1);
    const [croppedAreaPixels, setCroppedAreaPixels] = useState(null);
    const [cropMediaSize, setCropMediaSize] = useState(null);
    const [cropViewportSize, setCropViewportSize] = useState(null);

    const MAX_FILE_SIZE_MB = 5;
    const ALLOWED_TYPES = ['image/jpeg', 'image/png', 'image/webp'];

    // --- IMAGE UPLOAD LOGIC ---
    const handleFileChange = e => {
        const file = e.target.files[0];
        if (!file) return;

        setImageMessage({ type: '', text: '' });

        if (!ALLOWED_TYPES.includes(file.type)) {
            const extension = file.name.includes('.') ? `.${file.name.split('.').pop().toLowerCase()}` : 'ismeretlen';

            setImageMessage({
                type: 'danger',
                text: `Nem támogatott fájlformátum (${extension})! Kérlek, csak JPG, PNG vagy WEBP képet válassz.`,
            });
            e.target.value = '';
            return;
        }

        const fileSizeMB = file.size / (1024 * 1024);
        if (fileSizeMB > MAX_FILE_SIZE_MB) {
            setImageMessage({
                type: 'danger',
                text: `A kiválasztott kép túl nagy (${fileSizeMB.toFixed(1)} MB)! A maximális megengedett méret ${MAX_FILE_SIZE_MB} MB.`,
            });
            e.target.value = '';
            return;
        }

        const reader = new FileReader();
        reader.addEventListener('load', () => {
            setImageSrc(reader.result);
            setCrop({ x: 0, y: 0 });
            setZoom(1);
            setCroppedAreaPixels(null);
            setCropMediaSize(null);
            setCropViewportSize(null);
            setShowCropModal(true);
        });
        reader.readAsDataURL(file);
    };

    const onCropComplete = useCallback((croppedArea, croppedAreaPixels) => {
        setCroppedAreaPixels(croppedAreaPixels);
    }, []);

    const handleCropAndUpload = async () => {
        if (isUploadingImage || !imageSrc || !croppedAreaPixels) return;

        setIsUploadingImage(true);
        setImageMessage({ type: '', text: '' });

        try {
            const croppedBlob = await getCroppedImg(imageSrc, croppedAreaPixels);
            if (!croppedBlob) throw new Error('A kép kivágása nem sikerült.');
            const formData = new FormData();
            formData.append('file', croppedBlob, 'profile.jpg');

            const response = await api.post('/users/me/profile-picture', formData, {
                headers: { 'Content-Type': 'multipart/form-data' },
            });

            setUser(prevUser => ({ ...prevUser, profilePictureUrl: response.data }));
            setShowCropModal(false);
            setImageSrc(null);
            setImageMessage({ type: 'success', text: 'Profilkép sikeresen frissítve!' });
        } catch (error) {
            console.error('Hiba a profilkép feltöltésekor:', safeError(error));
            const backendError = error.response?.data;
            setImageMessage({
                type: 'danger',
                text:
                    typeof backendError === 'string'
                        ? backendError
                        : 'Nem sikerült feltölteni a képet a szerverre. Kérlek, próbáld újra!',
            });
        } finally {
            setIsUploadingImage(false);
            if (fileInputRef.current) fileInputRef.current.value = '';
        }
    };

    const handleCloseCropModal = () => {
        if (isUploadingImage) return;
        setShowCropModal(false);
        setImageSrc(null);
        if (fileInputRef.current) fileInputRef.current.value = '';
    };

    const removePicture = async () => {
        await api.delete('/users/me/profile-picture', { skipGlobalError: true });
        setUser(current => current?.userId === user.userId ? { ...current, profilePictureUrl: null } : current);
        setImageMessage({ type: 'success', text: 'A profilképet eltávolítottuk.' });
    };

    return (
        <>
            <LearningFeedback
                label="Profilkép"
                error={!showCropModal && imageMessage.type === 'danger' ? imageMessage.text : null}
                feedback={imageMessage.type === 'success' ? { type: 'success', msg: imageMessage.text } : null}
            />
            <Row className="align-items-center mb-5">
                <Col xs="auto">
                    <input
                        type="file"
                        aria-label="Új profilkép fájlja"
                        accept="image/png, image/jpeg, image/webp"
                        ref={fileInputRef}
                        style={{ display: 'none' }}
                        onChange={handleFileChange}
                    />
                    <button
                        type="button"
                        aria-label="Profilkép kiválasztása"
                        disabled={isUploadingImage}
                        className="position-relative border-0 bg-transparent p-0"
                        style={{ width: '100px', height: '100px', cursor: 'pointer' }}
                        onClick={() => !isUploadingImage && fileInputRef.current.click()}
                    >
                        {isUploadingImage ? (
                            <span className="w-100 h-100 rounded-circle bg-secondary d-flex justify-content-center align-items-center">
                                <Spinner aria-hidden="true" animation="border" variant="light" />
                            </span>
                        ) : (
                            <ProfileAvatar url={user.profilePictureUrl} userId={user.userId} size={100} />
                        )}
                        {!isUploadingImage && (
                            <span
                                aria-hidden="true"
                                className="position-absolute bottom-0 end-0 bg-info text-dark rounded-circle p-1"
                                style={{
                                    width: '28px',
                                    height: '28px',
                                    display: 'flex',
                                    justifyContent: 'center',
                                    alignItems: 'center',
                                }}
                            >
                                <UiIcon name="edit" />
                            </span>
                        )}
                    </button>
                </Col>
                <Col>
                    <p className="text-secondary mb-0 small">
                        Engedélyezett formátumok: JPG, PNG, WEBP. Maximum 5MB, 4096 × 4096 képpont és 16 megapixel.
                    </p>
                    <Button
                        variant="outline-secondary"
                        size="sm"
                        disabled={isUploadingImage}
                        className="mt-2"
                        onClick={() => fileInputRef.current.click()}
                    >
                        Kép módosítása
                    </Button>
                    {user.profilePictureUrl && (
                        <Button variant="outline-danger" size="sm" disabled={isUploadingImage} className="mt-2 ms-2"
                            onClick={() => setConfirmDelete(true)}>
                            <UiIcon name="trash" className="me-1" /> Profilkép törlése
                        </Button>
                    )}
                </Col>
            </Row>

            {confirmDelete && (
                <ConfirmActionDialog title="Profilkép törlése" confirmLabel="Törlés" onConfirm={removePicture}
                    onClose={() => setConfirmDelete(false)} errorMessage="Nem sikerült törölni a profilképet. Próbáld újra!">
                    A profilodon az alapértelmezett ikon jelenik meg.
                </ConfirmActionDialog>
            )}

            {/* --- PROFILE PICTURE CROPPING AND ZOOMING MODAL --- */}
            <Modal
                show={showCropModal}
                onHide={handleCloseCropModal}
                aria-labelledby="avatar-crop-title"
                centered
                backdrop="static"
                contentClassName="bg-dark text-light border-secondary"
            >
                <Modal.Header closeButton closeLabel="Ablak bezárása" className="border-secondary">
                    <Modal.Title id="avatar-crop-title" className="fw-bold app-accent-text">
                        Profilkép beállítása
                    </Modal.Title>
                </Modal.Header>
                <Modal.Body className="p-4">
                    <div
                        className="position-relative w-100 rounded-3 overflow-hidden mb-4"
                        style={{ height: '320px', backgroundColor: '#111' }}
                    >
                        {imageSrc && (
                            <Cropper
                                image={imageSrc}
                                crop={crop}
                                zoom={zoom}
                                aspect={1}
                                cropShape="round"
                                showGrid={false}
                                onCropChange={next => {
                                    if (!isUploadingImage) setCrop(next);
                                }}
                                onCropComplete={onCropComplete}
                                onZoomChange={next => {
                                    if (!isUploadingImage) setZoom(next);
                                }}
                                onMediaLoaded={setCropMediaSize}
                                onCropSizeChange={setCropViewportSize}
                                cropperProps={{
                                    role: 'group',
                                    'aria-label': 'Profilkép kivágási területe',
                                    tabIndex: isUploadingImage ? -1 : 0,
                                }}
                                mediaProps={{ alt: 'Profilkép kivágási előnézete' }}
                            />
                        )}
                    </div>

                    <ImageCropControls
                        crop={crop}
                        onCropChange={setCrop}
                        zoom={zoom}
                        onZoomChange={setZoom}
                        bounds={{
                            x:
                                cropMediaSize && cropViewportSize
                                    ? Math.abs((cropMediaSize.width * zoom - cropViewportSize.width) / 2)
                                    : 0,
                            y:
                                cropMediaSize && cropViewportSize
                                    ? Math.abs((cropMediaSize.height * zoom - cropViewportSize.height) / 2)
                                    : 0,
                        }}
                        disabled={isUploadingImage || !cropMediaSize || !cropViewportSize}
                    />
                    <LearningFeedback error={imageMessage.type === 'danger' ? imageMessage.text : null} />
                    <div role="status" aria-atomic="true">
                        {isUploadingImage ? 'Profilkép feltöltése folyamatban.' : ''}
                    </div>
                </Modal.Body>
                <Modal.Footer className="border-secondary">
                    <Button variant="outline-secondary" onClick={handleCloseCropModal} disabled={isUploadingImage}>
                        Mégse
                    </Button>
                    <Button
                        variant="info"
                        className="fw-bold text-dark px-4"
                        onClick={handleCropAndUpload}
                        disabled={!croppedAreaPixels}
                        aria-disabled={isUploadingImage}
                        aria-busy={isUploadingImage}
                    >
                        {isUploadingImage ? (
                            <>
                                <Spinner size="sm" className="me-2" />
                                Feltöltés...
                            </>
                        ) : (
                            'Kivágás és Mentés'
                        )}
                    </Button>
                </Modal.Footer>
            </Modal>
        </>
    );
}
