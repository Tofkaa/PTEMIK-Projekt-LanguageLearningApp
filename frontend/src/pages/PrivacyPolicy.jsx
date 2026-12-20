import UiIcon from '../components/UiIcon';
import React from 'react';
import { Container, Card, Button } from 'react-bootstrap';
import { useNavigate } from 'react-router-dom';
import ThemeToggle from '../components/ThemeToggle';

const PrivacyPolicy = () => {
    const navigate = useNavigate();

    return (
        <Container className="mt-5 pt-4 pb-5 position-relative" style={{ maxWidth: '900px' }}>
            <div className="position-absolute top-0 end-0 p-3" style={{ zIndex: 1000 }}>
                <ThemeToggle />
            </div>

            <Button
                variant="link"
                className="text-info text-decoration-none p-0 mb-4 fw-bold"
                onClick={() => navigate(-1)}
            >
                <UiIcon name="back" /> Vissza
            </Button>

            <Card className="bg-dark text-light border-secondary shadow-lg rounded-4">
                <Card.Body className="p-4 p-md-5">
                    <h1 className="fw-bold text-info mb-4">Adatkezelési tájékoztató</h1>
                    <p className="text-secondary mb-4">Utolsó frissítés: 2026. november 22.</p>

                    <h2 className="h4 fw-bold text-light mt-4">1. Milyen adatokat gyűjtünk?</h2>
                    <p className="opacity-75">
                        A regisztráció és a platform használata során a következő személyes és tevékenységi adatokat
                        kezeljük:
                    </p>
                    <ul className="opacity-75">
                        <li>
                            <strong>Fiók és azonosítás:</strong> e-mail-cím, felhasználónév, belső azonosító, jelszavas
                            fióknál jelszólenyomat, illetve kapcsolt Google- vagy Discord-fiók azonosítója. A kétlépcsős
                            belépéshez és a fiók-helyreállításhoz szükséges adatokat is kezeljük.
                        </li>
                        <li>
                            <strong>Profil és közösség:</strong> felhasználói tag, barátkód, profilkép, barátságok,
                            meghívások, kihívások és láthatósági beállítások.
                        </li>
                        <li>
                            <strong>Tanulás és oktatás:</strong> kurzusok, szótár, leckék és gyakorlások előzményei,
                            válaszok, pontszámok, sorozat, jutalmak, osztálytermi tagság és feladatok, valamint a tanári
                            értékelések.
                        </li>
                        <li>
                            <strong>Felhasználói bejelentések:</strong> az ügy azonosítója, kategóriája, címe, leírása,
                            beküldési ideje, állapota, beküldője és az e-mailes kiegészítés jelzése.
                        </li>
                        <li>
                            <strong>Üzemeltetés:</strong> biztonsági és adminisztrációs események, valamint a rendszer
                            által küldött levelek kézbesítési állapota.
                        </li>
                    </ul>

                    <h2 className="h4 fw-bold text-light mt-4">2. Miért gyűjtjük ezeket az adatokat?</h2>
                    <p className="opacity-75">
                        A fiókadatokat belépésre, az e-mail-címet megerősítésre, biztonsági értesítésekre és
                        fiók-helyreállításra használjuk. A tanulási eredményekből számoljuk a haladást, a jutalmakat és
                        az adaptív gyakorlás következő feladatait. A közösségi és osztálytermi adatokat a választott
                        funkciók működtetéséhez, a bejelentéseket az észrevételek adminisztrátori kezeléséhez, a
                        technikai eseményeket a biztonsághoz és hibakereséshez kezeljük.
                    </p>

                    <h2 className="h4 fw-bold text-light mt-4">3. Ki láthatja az adataidat?</h2>
                    <p className="opacity-75">
                        A ranglistán a felhasználónév, a tag, a profilkép, az XP és a sorozat más bejelentkezett
                        felhasználók számára is látható lehet. A tag és a barátkód profilbeli megjelenését a láthatósági
                        beállítások befolyásolják. A barátok egymás tanulási haladását is összehasonlíthatják;
                        osztályteremben a tanár és az érintett diák az oktatási feladatokhoz szükséges adatokat
                        láthatja. Az adminisztrátorok jogosultságuk szerint férhetnek hozzá a fiók- és működési
                        adatokhoz.
                    </p>
                    <p className="opacity-75">
                        A bejelentés teljes szövegét a beküldő és az adminisztrátorok láthatják. Más felhasználók ügyei
                        nem jelennek meg a saját bejelentések listájában.
                    </p>
                    <p className="opacity-75">
                        A levélküldéshez SMTP-szolgáltatót, a kezelt profilképekhez Cloudinary-t használhat az
                        üzemeltetés. Google- vagy Discord-belépés választásakor az adott azonosító szolgáltató is részt
                        vesz a belépésben. Az e-mail-cím vagy a küldött levél tartalma ezért a levélküldő szolgáltatóhoz
                        is kerülhet; a profilkép a képszolgáltatónál tárolódhat.
                    </p>
                    <p className="opacity-75">
                        {'A külső szótári segítséghez az alkalmazás a keresett szót vagy kifejezést és a nyelvpárt küldi a Google Cloud Translation API-nak. A fordítási kéréshez az alkalmazás nem mellékel fiókazonosítót. A tárolt közös jelentéseket az alkalmazás újra felhasználja. A külső szótári keresésbe ne írj személyes adatot. '}
                        <a href="https://docs.cloud.google.com/translate/data-usage">A Google fordítási adatkezelése</a>
                    </p>

                    <h2 className="h4 fw-bold text-light mt-4">4. Sütik (Cookies) és adattárolás</h2>
                    <p className="opacity-75">
                        A hozzáférési tokent a „maradjak bejelentkezve” választástól függően a böngésző helyi vagy
                        munkameneti tárhelye őrzi. A munkamenet megújításához biztonságos, JavaScriptből nem olvasható
                        sütit használunk; a megbízható kétlépcsős eszköz választásakor külön eszközsüti is létrejöhet. A
                        böngésző a felületi beállításokat is tárolhatja.
                    </p>

                    <h2 className="h4 fw-bold text-light mt-4">5. Megőrzés és fióktörlés</h2>
                    <p className="opacity-75">
                        A fiók törlésekor a közvetlen profilazonosítók, a privát válaszok, a szótár, a beküldött
                        alkalmazáson belüli bejelentések és a belépési adatok eltávolításra kerülnek. A közös
                        eredménytörténet és a megosztott tanári tartalom belső azonosítóhoz kötve megmarad; a saját
                        osztálytermek archiválódnak. Ez pszeudonimizálás, amely mellett egyes adatok továbbra is
                        személyes adatnak minősülhetnek. A feltöltött profilkép törlését háttérfeladat végzi; a
                        szolgáltatói másolatok és a biztonsági mentések külön megőrzési rend alá esnek.
                    </p>

                    <h2 className="h4 fw-bold text-light mt-4">6. A jogaid</h2>
                    <p className="opacity-75">
                        A Beállításokban önállóan módosíthatod a profilod egy részét, letöltheted a saját adataidat, és
                        kezdeményezheted a fiókod törlését. Az adatkezeléssel kapcsolatban tájékoztatást, hozzáférést,
                        helyesbítést, törlést vagy korlátozást kérhetsz, és az alkalmazandó jogalaptól függően
                        tiltakozhatsz, illetve kérheted az adathordozhatóságot. A kérelmeket az adatkezelőnek kell
                        elbírálnia; a felületi műveletek nem fednek le minden jogot.
                    </p>
                    <ul className="opacity-75">
                        <li>
                            <strong>Adatletöltés:</strong> A Beállításokban JSON-másolatot kérhetsz a profilodról,
                            tanulási előzményeidről, szótáradról, kapcsolataidról, saját bejelentéseidről és
                            osztálytermi adataidról. Belépési titkokat, más diák munkáját és még nem közölt
                            vizsgaértékelést nem tartalmaz. A letöltés kerete 10 000 rekord és 10 MiB; nagyobb exportot
                            az üzemeltetőtől kérhetsz.
                        </li>
                        <li>
                            <strong>Panasz:</strong>{' Ha az adatkezeléssel kapcsolatos kérelmedre nem kapsz megfelelő választ, a '}
                            <a href="https://www.naih.hu/erintetti-jogok" target="_blank" rel="noopener noreferrer">
                                Nemzeti Adatvédelmi és Információszabadság Hatósághoz (NAIH)
                            </a>{' fordulhatsz.'}
                        </li>
                    </ul>
                </Card.Body>
            </Card>
        </Container>
    );
};

export default PrivacyPolicy;
