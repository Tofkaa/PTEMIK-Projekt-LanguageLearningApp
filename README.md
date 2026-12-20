# LanguageApp

A LanguageApp nyelvtanulást támogató webalkalmazás, amely az önálló gyakorlást és a tanári feladatkiadást közös felületen biztosítja. A projekt szakdolgozati munka részeként készül.

## Fő funkciók

- **Tanulás:** leckék, többféle feladattípus, dinamikus vagy rögzített nehézség, korábbi leckék ismétlése és szintenkénti mastery-csillagok.
- **Szótár HUB:** mentett és kézzel felvett szavak, saját jelentések, rendezés és szűrés, szókártyák, esedékességhez igazodó dinamikus gyakorlás.
- **Osztálytermek:** meghívásos csatlakozás, tanári feladatok és vizsgák, egyéni időbeállítások, értékelés és haladási statisztikák.
- **Közösség és motiváció:** barátkérelmek, kihívások, ranglisták, XP, napi sorozat és kitüntetések.
- **Fiókkezelés:** e-mailes regisztráció és megerősítés, Google- és Discord-belépés, belépési módok összekapcsolása, profil- és biztonsági beállítások.
- **Akadálymentes használat:** billentyűzetes navigáció, képernyőolvasót támogató jelölések, világos/sötét megjelenés és nagyítható felület.

A tananyag egyes képei jelenleg helykitöltők. Ezek nem minden esetben alkalmasak a képfelismerési feladatok tartalmi értékelésére.

## Fejlesztői dokumentáció

Az [útmutató](developer/README.md) bemutatja a rendszer felépítését és a fejlesztési
ellenőrzéseket. Az [API-leírás](developer/api.md) a hitelesítést, hibákat és fontosabb
folyamatokat, a [végpontjegyzék](developer/endpoints.md) a controllerdeklarációkat
tartalmazza. Utóbbi a `python scripts/generate_api_reference.py` paranccsal frissíthető.

## Technológiák

| Réteg | Technológia |
|---|---|
| Felhasználói felület | React, Vite, Bootstrap / React Bootstrap |
| Szerver | Java 21, Spring Boot, Spring Security, JPA / Hibernate |
| Adatbázis | PostgreSQL 15 |
| Futtatás | Docker Compose, Nginx, helyi HTTPS |
| Külső szolgáltatások | SMTP / Mailtrap, Cloudinary, Google OAuth, Discord OAuth |

## Telepítés Dockerrel

Privát HTTPS proxy mögötti telepítéshez lásd a [kiadási útmutatót](developer/deployment.md).

Az alábbi lépések egy saját gépen futó, oktatói kipróbálásra használható példányt állítanak össze. A parancsok Windows PowerShellhez készültek; a Docker a Java-, Node.js- és adatbázis-környezetet is felépíti, ezért ezeket a futtatáshoz nem kell külön telepíteni.

### 1. Előfeltételek

Telepítsd a következőket:

- [Git](https://git-scm.com/downloads).
- [Docker Desktop](https://docs.docker.com/desktop/setup/install/windows-install/), működő Linux-konténeres környezettel.
- [mkcert](https://github.com/FiloSottile/mkcert), a saját gépen megbízható localhost-tanúsítvány létrehozásához.

Indítsd el a Docker Desktopot. Ellenőrizd a terminálban:

```powershell
git --version
docker version
docker compose version
mkcert -version
```

A `docker version` parancsnál a szervernek is elérhetőnek kell lennie. Legyen szabad a 80-as és 443-as port, valamint elegendő hely az image-eknek és a build cache-nek a Docker által használt lemezen is. A külön fejlesztői konfigurációhoz a helyi 8080-as és 5432-es port is szükséges.

### 2. A projekt letöltése

A jelenlegi kipróbálható változat a `feature/app-polishing-and-oauth` ágon található:

```powershell
git clone --branch feature/app-polishing-and-oauth https://github.com/Tofkaa/PTEMIK-Projekt-LanguageLearningApp.git
cd PTEMIK-Projekt-LanguageLearningApp
```

A további parancsokat ebből a gyökérkönyvtárból futtasd. Ha másik kiadás vagy ág kipróbálására kaptál felkérést, annak verzióját használd.

### 3. Környezeti beállítások

Első telepítéskor készíts helyi konfigurációt a [`.env.example`](.env.example) alapján:

```powershell
Copy-Item -LiteralPath .env.example -Destination .env
```

Nyisd meg a létrehozott `.env` fájlt egy szövegszerkesztőben, és töltsd ki a mezőket. Meglévő telepítés `.env` fájlját ne írd felül a mintával.

| Változók | Kitöltés |
|---|---|
| `DB_USER`, `DB_PASSWORD`, `DB_NAME` | Az adatbázist létrehozó, bootstraphoz és mentéshez használt adminisztrátor, egyedi jelszava és az adatbázis neve. A backend külön szerepkört használ. |
| `APP_DB_USER`, `APP_DB_PASSWORD` | Külön alkalmazásszerepkör (alapérték: `languageapp_runtime`), önálló, legalább 32 karakteres véletlen jelszóval. Ne használd újra a `DB_PASSWORD` értékét. Meglévő telepítésnél is töltsd ki. |
| `APP_DB_CONNECTION_LIMIT`, `APP_DB_POOL_MAX` | Kezdetben `16`, illetve `12`; a pool + egy LISTEN-kapcsolat + két tartalék férjen a szerepkör keretébe. |
| `MAIL_OUTBOX_KEY`, `MAIL_OUTBOX_PREVIOUS_KEY` | A tartós levélsor önálló titkosítókulcsa és opcionális korábbi kulcsa; beállításuk lentebb. |
| `APP_TOTP_KEY` | Független, Base64 kódolású 32 bájtos kulcs a kétfaktoros titkokhoz. A bekapcsoláshoz szükséges. Részletek a [TOTP üzemeltetési útmutatóban](developer/totp.md). |
| `APP_AUDIT_EXPORT_USER_IDS` | Az exportálásra feljogosított adminisztrátorok fiókazonosítói, vesszővel elválasztva. Üres értéknél az export inaktív. Részletek az [audit útmutatóban](developer/audit.md). |
| `JWT_SECRET` | Saját gépen generált, Base64-kódolt aláírókulcs; generálása lentebb. |
| `FRONTEND_URL` | A mellékelt Dockeres telepítésnél `https://localhost`. Ez az e-mailes linkek és az engedélyezett böngészős eredet alapja. |
| `OAUTH_AUTHORIZATION_BASE_URL` | Alaptelepítésnél `https://localhost`, a Google/Discord hitelesítés nyilvános eredete. A frontend buildje és a backend callbackje ugyanazt kapja. |
| `SMTP_HOST`, `SMTP_PORT`, `SMTP_USERNAME`, `SMTP_PASSWORD` | Az SMTP-szolgáltató kapcsolati adatai. A backend STARTTLS-t és ellenőrizhető szervertanúsítványt igényel. Teszteléshez Mailtrap sandbox használható. |
| `SMTP_FROM_ADDRESS` | Éles környezetben a szolgáltatónál hitelesített feladói cím. Üres értéknél a meglévő `SMTP_USERNAME` lesz a feladó. |
| `CLOUDINARY_URL` | A képfeltöltést biztosító Cloudinary-fiók kapcsolati adata, a mintában jelzett formátumban. |
| `GOOGLE_CLIENT_ID`, `GOOGLE_CLIENT_SECRET` | A Google OAuth-alkalmazás saját vagy külön biztosított azonosítói. |
| `DISCORD_CLIENT_ID`, `DISCORD_CLIENT_SECRET` | A Discord OAuth-alkalmazás saját vagy külön biztosított azonosítói. |
| `VITE_APP_SECURITY_EXERCISE_SALT` | A kliens és a backend meglévő válasz-hash formátumához tartozó nyilvános kompatibilitási érték. A mintában megadott értéket hagyd változatlanul. Ez nem API-kulcs vagy JWT-titok. |

**A külső szolgáltatások oktatói kipróbálásához szükséges hozzáférések a projekt készítőjétől igényelhetők, külön egyeztetéssel.** A publikus repository nem tartalmaz használható szolgáltatói titkokat. Saját szolgáltatói fiókok is beállíthatók; az üres mezők és a mintabeli helykitöltők önmagukban nem adnak működő integrációt.

A JWT-aláírókulcsot az alábbi PowerShell-paranccsal generálhatod:

```powershell
$jwtBytes = New-Object byte[] 64
$jwtGenerator = [Security.Cryptography.RandomNumberGenerator]::Create()
try {
    $jwtGenerator.GetBytes($jwtBytes)
    [Convert]::ToBase64String($jwtBytes)
} finally {
    $jwtGenerator.Dispose()
}
```

A kiírt értéket a saját `.env` fájlod `JWT_SECRET` mezőjébe másold. Telepítésenként saját kulcsot használj; normál újraindításkor nem kell újragenerálni.

A levélsorhoz **külön, pontosan 32 véletlen bájtból álló, Base64-kódolt kulcs** szükséges. Ne a JWT-kulcsot használd újra:

```powershell
$mailBytes = New-Object byte[] 32
$mailGenerator = [Security.Cryptography.RandomNumberGenerator]::Create()
try {
    $mailGenerator.GetBytes($mailBytes)
    [Convert]::ToBase64String($mailBytes)
} finally {
    $mailGenerator.Dispose()
}
```

Az értéket a `.env` `MAIL_OUTBOX_KEY` mezőjébe másold; a `MAIL_OUTBOX_PREVIOUS_KEY` kezdetben üres. A kulcsot az adatbázismentéssel együtt, attól elkülönítve és biztonságosan őrizd meg. Minden backendpéldány azonos kulcsokat kapjon, újraindításkor ne generálj újakat. Rotációnál előbb minden példány kapja meg az új kulcsot korábbi kulcsként, majd összehangoltan váltsd aktívra; a régit addig tartsd a korábbi mezőben, amíg nincs vele titkosított függő levél. Kettőnél több egyidejű kulcsot ez a megoldás nem kezel.

A biztonsági művelet és a titkosított levélsor ugyanabban az adatbázis-tranzakcióban mentődik. Az SMTP-küldés külön háttérfolyamat, adatbázis-tranzakció nélkül, példányonként legfeljebb két párhuzamos küldéssel. Átmeneti hibánál legfeljebb hat próbálkozás történik növekvő várakozással; újraindítás után a sor folytatható. A kódok és linkek eredeti érvényessége változatlan, a küldési határidő ennél 30 másodperccel korábbi. A felhasznált vagy lecserélt kérelmek kódját a worker már nem kezdi el küldeni.

Az `ACCEPTED` állapot az SMTP-szerver átvételét jelzi, **nem a postaládába érkezést**. Bizonytalan hálózati vagy adatbázis-visszaigazolás után ismételt levél előfordulhat, azonos üzenetazonosítóval. A lezárt sorból a titkosított tartalom azonnal törlődik; a tartalom nélküli technikai állapot legfeljebb hét napig marad meg a rendszeres takarítás előtt. A saját adatexport ezeket a technikai adatokat tartalmazza, a levél szövegét és kódját nem. A védett üzemeltetési metrikák között a függő levelek száma, kora, aktív küldései és hibái is megjelennek (`app.mail.outbox.*`).

Saját OAuth-alkalmazásnál az engedélyezett visszatérési címek:

- Google: `https://localhost/login/oauth2/code/google`
- Discord: `https://localhost/login/oauth2/code/discord`

Ha a szolgáltatónál már a régi `http://localhost:8080/login/oauth2/code/...` cím van regisztrálva, a helyi fejlesztői konfigurációval megtartható: `docker compose -f docker-compose.yml -f docker-compose.dev.yml up -d --build`. Ennél hagyd üresen az `OAUTH_AUTHORIZATION_BASE_URL` értékét, vagy add meg explicit a `http://localhost:8080` címet. Ez a változat a backend és az adatbázis portját kizárólag `127.0.0.1`-re publikálja. Az OAuth-eredet módosítása után a frontendet is újra kell buildelni, és a szolgáltatónál a hozzá tartozó callbacket engedélyezni.

A frontend címe ettől továbbra is `https://localhost`. A Dockeres futtatáshoz elegendő a gyökér `.env`; a `frontend/.env.example` csak külön Vite-indítás esetén szükséges. A `VITE_` előtagú változók a böngészőnek készülő kódba kerülhetnek, ezért szolgáltatói titkot nem szabad ilyen változóba írni.

### 4. Helyi HTTPS

Minden gépen saját tanúsítványt készíts. Először telepítsd a saját helyi hitelesítőt:

```powershell
mkcert -install
```

Ez a gép tanúsítványtárát módosítja, ezért fogadd el a szükséges rendszerengedélyt. Intézményi gépen ehhez rendszergazdai segítségre lehet szükség. Ezután a projekt gyökerében:

```powershell
New-Item -ItemType Directory -Path ./frontend/ssl -Force | Out-Null
mkcert -cert-file ./frontend/ssl/cert.crt -key-file ./frontend/ssl/cert.key localhost 127.0.0.1 ::1
```

A két fájlt az Nginx csak olvashatóan kapja meg a Compose-konfiguráción keresztül. A tanúsítványokat és a privát kulcsokat ne töltsd fel Gitbe, és az mkcert helyi hitelesítőjének privát kulcsát ne oszd meg. A generálás pontos működését az [mkcert hivatalos leírása](https://github.com/FiloSottile/mkcert) ismerteti.

### 5. Első indítás

Ha az `.env` kitöltése és a tanúsítványok létrehozása kész:

```powershell
docker compose up -d --build
docker compose ps
```

Az első build a letöltések és a fordítás miatt több percig tarthat. A PostgreSQL, a backend és az Nginx/frontend külön konténerben indul. A backend az üres adatbázis sémáját létrehozza, és a csomagban található kezdő tananyagokat és kitüntetéseket betölti; első telepítéshez külön migrációs SQL nem szükséges.

A konténerek elindulása után várd meg a backend indulásának végét:

```powershell
docker compose logs --tail 50 backend
```

Ezután nyisd meg: **[https://localhost](https://localhost)**. A böngészőnek érvényesnek kell elfogadnia a saját gépeden generált tanúsítványt.

### 6. Első használat

1. Regisztrálj saját tesztfiókot; a regisztráció során diák- vagy tanári szerepkör választható.
2. Nyisd meg a megerősítő levelet, és erősítsd meg az e-mail-címet. Mailtrap sandbox esetén a levél a sandbox postaládájában jelenik meg, nem a tényleges címzett postaládájában.
3. Jelentkezz be, és válassz tanulási irányt vagy hozz létre tanári osztálytermet.
4. A tanári és diákfolyamatok közös kipróbálásához használj két saját tesztfiókot, például két külön böngészőben.
5. A Google/Discord gombok a konfigurált szolgáltatói hozzáférésekkel használhatók. Meglévő fiókhoz új belépési mód a **Beállítások → Biztonság** oldalon kapcsolható.

A telepítés új, saját adatbázist használ: nem tölti le a készítő felhasználóit, jelszavait vagy korábbi eredményeit. Általános, előre megadott adminisztrátori belépési adat nincs a telepítési útmutatóban; adminisztrátori bemutatóigényt külön egyeztess a készítővel.

## Jelszavak

Új jelszó regisztrációnál, módosításnál és e-mailes visszaállításnál is legalább 15 Unicode-karakterből álljon, és tartalmazzon kisbetűt, nagybetűt, számot és speciális karaktert. Ékezetes betűk és szóközök használhatók; a szóköz önmagában nem speciális karakter. A bcrypt miatt legfeljebb 72 UTF-8 bájt adható meg, ezért az ékezetes karakterekkel és emojikkal hamarabb elérhető a felső korlát. Nincs csendes levágás vagy a beírt jelszó átalakítása. A szerver egy korlátozott, helyi gyakori-jelszó-listát is ellenőriz; ez nem teljes kiszivárgottjelszó-adatbázis, és a szabályok teljesítése önmagában nem garantálja a jelszó biztonságát. Egyedi jelmondat vagy jelszókezelő által generált jelszó használható, a beillesztés engedélyezett.

A már meglévő jelszavakkal továbbra is be lehet lépni; az új szabályt a következő jelszóbeállításkor kell teljesíteni. Sikeres módosítás vagy visszaállítás minden korábbi munkamenetet megszüntet.

## Leállítás, újraindítás és frissítés

```powershell
# Leállítás az adatvolume megtartásával
docker compose stop

# A meglévő konténerek újraindítása
docker compose start
```

Új forrásverzió átvételéhez előbb készíts adatbázismentést, majd a megfelelő ágon:

```powershell
git pull --ff-only
docker compose up -d --build
```

Az adatbázis névvel ellátott Docker-volume-ban marad meg. A `docker compose down -v` ezt az adatot is törölné, ezért normál leállításhoz vagy frissítéshez ne használd. Már létrehozott adatbázis jelszavát az `.env` átírása önmagában nem módosítja.

### Párhuzamos fiókmódosítások

A felhasználói rekord verzióellenőrzést használ: egy régi állapotból induló mentés nem írhatja felül egy másik kérés XP-, streak-, profil- vagy jogosultságmódosítását. Ütközéskor az API 409-et ad; frissítés után a művelet újra megpróbálható. A szerver nem ismétel meg automatikusan tetszőleges módosító kéréseket.

A verziózott V1 séma tartalmazza a `users.row_version` nem nullázható, 0 alapértékű oszlopát; a Hibernate kizárólag validál. Az automatikus R26-átvétel a már R24-kompatibilis sémát támogatja. Előtte készíts adatbázismentést, és állítsd le az összes régi backendpéldányt; régi és új írók ne fussanak együtt. Saját adatjavító SQL esetén a módosított User-sor `row_version` értékét is növeld eggyel. A közvetlen SQL-es kurzus-, profilkép-, státusz-, streak- és kihívásbónusz-írások ezt az alkalmazásban már megteszik.

### Adatbázis-egyediség meglévő adatoknál

A backend induláskor ellenőrzi a haladások `(user, lecke, szint)`, kitüntetések `(user, kitüntetés)`, szótári szavak `(user, kurzus, normalizált szó)` és iránytól független barátpárok egyediségét. A szótári kulcs a szélső szóközöket, kis-/nagybetűt és az ékezetek NFC-ábrázolását egységesen kezeli. A régi, ismeretlen szintű haladásból is legfeljebb egy lehet ugyanarra a felhasználóra és leckére. Saját magával barátkapcsolat nem hozható létre.

Az első ilyen frissítés előtt készíts mentést, és állítsd le a régi backendpéldányokat. Az ellenőrzés és a védőindexek létrehozása közös tranzakcióban, korlátos zárolási várakozással történik. A már létező indexek tényleges definícióját is ellenőrzi. Meglévő ütközésnél az indulás megáll, és csak a hibás csoportok számát naplózza; nem töröl vagy olvaszt össze történeti rekordokat. Az ütköző adatokat a mentés megőrzésével, külön felülvizsgálattal kell rendezni, majd a backend újraindítható. Normál használat közben egy adatbázis-egyediségi ütközés 409-es választ ad.

## Gyakori indulási problémák

| Jelenség | Ellenőrzés |
|---|---|
| A Docker szerver nem érhető el | Indítsd el a Docker Desktopot, ellenőrizd a Linux-konténeres környezetet és a `docker version` kimenetét. |
| Foglalt port | Állítsd le az ugyanazt a portot használó másik szolgáltatást. A mellékelt címek a változatlan Compose-portokra vonatkoznak. |
| Hiányzó `JWT_SECRET` | A projekt gyökeréből indíts; legyen ott kitöltött `.env` és saját, érvényes Base64-kulcs. |
| Tanúsítványhiba vagy újrainduló frontend | Ellenőrizd a `frontend/ssl/cert.crt` és `cert.key` fájlokat, az `mkcert -install` lépést, majd indítsd újra a böngészőt. |
| Átmeneti 502 induláskor | Várd meg a backend indulását; tartós hibánál nézd meg a `docker compose logs --tail 50 backend frontend` kimenetét. |
| Nem érkezik megerősítő levél | Ellenőrizd az SMTP-beállításokat és a megfelelő Mailtrap sandboxot; a kézbesítésre rövid ideig várni kellhet. |
| Nem működik az OAuth | Ellenőrizd a provider-azonosítókat, a két regisztrált callback címet és a `FRONTEND_URL` értékét. |
| Nem működik a profilképfeltöltés | Ellenőrizd a `CLOUDINARY_URL` szolgáltatói adatait. |
| Docker `input/output error` | Ellenőrizd a Docker lemezének és a rendszermeghajtónak a szabad helyét; ne próbáld az alkalmazás adatvolume-jának törlésével javítani. |

Hiba jelzésekor a hibaüzenetet és a kipróbált verziót add meg; `.env` fájlt, privát kulcsot, jelszót vagy teljes hitelesítési linket ne másolj nyilvános hibajegybe.

## Automatizált ellenőrzések

A [Quality gates](.github/workflows/quality.yml) GitHub Actions workflow négy ellenőrzést futtat:

- `frontend`: függőségaudit, lint, tesztek és build.
- `backend`: runner-tesztek, egységtesztek, izolált PostgreSQL-tesztek, csomagolás és Maven-függőségaudit.
- `container-images`: a három futtatási image sérülékenységvizsgálata és SBOM-készítése.
- `secrets`: titokellenőrzés a Git-történeten és a publikálható fájlokon.

Ezek az alkalmazás kipróbálásához nem igényelnek külön kézi tesztkörnyezetet. A helyi CI-runner használatához Python 3.12+, Java 21 és Docker szükséges; a projekt gyökeréből:

```powershell
python -m unittest discover -s scripts -p 'test_*.py'
python scripts/quality_gate.py unit
python scripts/quality_gate.py integration
```

Az integrációs runner saját eldobható adatbázisokat hoz létre; ne helyettesítsd őket az alkalmazás adatbázisával. A tesztek nem helyettesítik a kézi képernyőolvasós és használhatósági ellenőrzéseket.

### Vizsga- és statisztikamodulok

Az `AssignmentService` végzi a jogosultság-ellenőrzést és tartja a tranzakcióhatárokat. A csomagon belüli `AssignmentTiming`, `AssignmentAllocation`, `AssignmentDrafts` és `AssignmentGrading` kezeli az időszabályokat, rögzített kiosztást, piszkozatot és értékelést. Ezek a hívó tranzakciójában és a már megszerzett zárak mellett dolgoznak; az `AssignmentEvents` csak sikeres commit után értesít. Az `AssignmentReporting` állítja össze a statisztikát és az analitikát a meglévő, szűrt és batchelt lekérdezésekből.

Az `AssignmentJson` a konfigurált Jackson 3 mapperből készít típusos olvasókat a mentett kiosztáshoz, piszkozathoz és válaszokhoz. A régi mentések hiányzó logikai mezőinek alapértékét csak ezek az olvasók kezelik. A vizsgák `ExerciseSnapshot` DTO-t adnak vissza JPA-entitás helyett; a kezdési/visszaállítási nézet előtte a meglévő megoldás- és tipszűrésen is átmegy. Az új kiosztás `generationMode` mezője `FIXED` vagy `RANDOM_SUBSET`, hiányában `FIXED`; ismeretlen érték hibás kérés. A régi adatbázisbeli kiosztási beállításokat nem írjuk át.

A `ListViews`, a statisztikai és adminnézeti DTO-k rögzítik a válaszmezőket. A dinamikus gyakorlás `DynamicPracticeResult` válasza az ismételt beadáskor is típusos; a korábbi JSONB-eredmények kompatibilisen visszaolvashatók. A validált, feladattípusonként eltérő tananyagtartalom, a szó→szint szótár és a táblánkénti sajátadat-export továbbra is a saját sémáját követi. A ranglista számítása a `LeaderboardService`-ben van.

Az alkalmazáskód JSON-kezelése Jackson 3-at használ; a JWT-könyvtár saját Jackson 2 runtime-adaptere külön függőség marad. Az `OutboundClients` adja a névvel ellátott fordító- és OAuth-klienseket. A fordító 32 szintes parserkorlátja, válaszméret-, worker-, kvóta- és időkorlátai külön megmaradnak; a HTTP-kliens lezárását a Spring kezeli.

A frontendben a `ClassroomStatistics` kezeli a statisztikanézetet, az `AssignmentBuilder` a feladatösszeállítást, a `ProfilePictureSettings` a képkivágást és feltöltést. Az e-mail-, jelszó- és adatvédelmi folyamatok külön `EmailChangeSettings`, `PasswordChangeSettings` és `PrivacySettings` komponensben vannak. Az oldalakon marad a navigáció és a közös adatok kezelése.


## Üzemeltetési diagnosztika

Az API minden kéréshez saját `X-Request-ID` azonosítót ad, a hibaválaszban `requestId` mezővel. Hibajegyhez ezt és a verziót add meg. A kliens által küldött azonosítót a backend nem fogadja el. A backend JSON-naplója nem tartalmaz alkalmazásszintű személyes azonosítókat, bemenetet, SQL-paramétert, tokent vagy nyers kivételüzenetet; a hibakategória és a kódhely segíti a hibakeresést. A PostgreSQL hibákhoz nem írunk normál SQL-utasítást, bindértéket vagy DETAIL sort. Ne kapcsold be az SQL-, bind-, HTTP-body- vagy SMTP-wire debug naplózást személyes adatokkal működő környezetben.

A Nginx hozzáférési naplója csak időt, kérésazonosítót, státuszt, válaszméretet és időtartamot tartalmaz. A hibanapló sorai megmaradnak, de az idézett kérés-/upstream-/headerértékek, klienscímek és queryértékek kiírás előtt redakciót kapnak. A frontend healthcheck ellenőrzi a szűrőfolyamat életét és a Nginx-konfigurációt; `unhealthy` állapotnál ellenőrizd a konténert és a naplókat, majd javítás után hozd újra létre. A naplózási szabályt az image-CI külön szintetikus esetekkel ellenőrzi.

A Compose `local` naplódriver szolgáltatásonként legfeljebb három 10 MiB-os naplófájlt tart, tömörítéssel. Ez méretkorlát, nem garantált napalapú megőrzés. A forgatás a régebbi operatív sorokat felülírhatja; konténer-újralétrehozáskor sincs automatikus naplóarchívum; időtartamhoz kötött vagy távoli archiválást az üzemeltető külön állítson be. A konfiguráció frissítése a konténerek újralétrehozásakor érvényesül, az adatvolume megmarad. A mentéseket és az adminisztrációs alkalmazásnaplót ez nem törli.

A `/actuator/health` és `/actuator/metrics` végpont kizárólag aktuálisan aktív, megerősített adminisztrátori JWT-vel érhető el. Az `env`, `configprops`, `loggers`, dumpok és részletes health-adatok nem publikusak. A metrikák rögzített művelet-/eredménycímkéket használnak, nem felhasználót vagy nyers URL-t. Az alap HTTP URI-címkék száma is korlátozott, és nyers URL nem kerül trace-attribútumba.

| Megfigyelés | Metrika / jelzés |
|---|---|
| HTTP hibák és időtartam | `http.server.requests`, `app.http.completed`; legalább 100 befejezett kérésből legalább 1% 5xx egy mintában `HTTP_5XX` jelzés |
| DB-kapcsolatok és várakozás | `hikaricp.connections.active`, `.pending`, `.acquire`; `app.database.lock.waiters`, `.oldest` (másodperc), `app.database.query.active`, `.oldest`; 5 s feletti aktív querynél `SLOW_QUERY`, várakozó kapcsolat vagy lock esetén `DATABASE_WAIT` |
| Ütközések | `app.persistence.conflicts`, rögzített `CONSTRAINT`, `OPTIMISTIC`, `LOCK` kategóriával |
| Levelezés | `app.mail.queue`, `.active`, `.events`, `app.operation.duration{operation=MAIL}`; 80 várakozó vagy új hiba/visszautasítás esetén `MAIL_QUEUE` / `MAIL_FAILURE` |
| Auditírás | Az `app.audit.write.failures` számláló növekedése aktiválja az `AUDIT_WRITE_FAILURE` jelzést. |
| SSE | `app.sse.connections`, `app.operation.active{operation=SSE_SEND}`; 5 másodpercnél hosszabb folyamatban lévő küldésnél `SSE_STALL` |
| Háttérjobok | `app.operation.duration`, `.success.age`, `app.job.item.failures`, `.scan.saturated`, `app.job.lag` (másodperc, a legrégebbi még nyitott lejárat kora, a foglalt/újrapróbált sorokkal együtt); friss siker nélkül 45 s vizsga-/kihívás-, 900 s token- és 48 h streak-job küszöb után `JOB_STALE` |
| A mérés frissessége | `app.observability.probe.age`, `.failures`; 180 s után `PROBE_STALE` |

A külön mintavevő 60 másodpercenként ellenőriz; a DB-próba csak összesített kapcsolatszámot és lockvárakozási kort olvas, legfeljebb két másodperces SQL-időkorláttal. Már várakozó kapcsolatkészletnél kihagyja az új DB-próbát. A `app.operations.signal` értéke 1 aktív és 0 megszűnt jelzés; az állapotváltozás a naplóba is bekerül. A jobkor az első futásig az indulástól számolódik. A küszöbök kezdeti üzemeltetési jelzések, nem igazolt kapacitás/SLA vagy automatikus javítás; tartós jelzésnél a hibakategóriát, a poolt, a külső szolgáltatót és a jobokat vizsgáld. A HTTP/worker/SSE mérés példányonkénti; a PostgreSQL-aggregátum az azonos adatbázis és szerepkör összes kapcsolatát látja, queryszöveg és szereplők nélkül. Több replikánál minden példányt gyűjteni kell, a közös DB-aggregátumot ne összegezd többször. Külső riasztási címzett/gyűjtő nincs automatikusan telepítve.


### Lejárati háttérjobok

A vizsga- és kihíváslezáró job alapértelmezésben 15 másodperces késleltetéssel fut. Egy kör legfeljebb 1000 tételt foglal; 10 másodperc után új tételt már nem kezd. A feldolgozási tranzakció időkorlátja 10 másodperc. A még nem esedékes munkát PostgreSQL-index szűri ki, a példányok `FOR UPDATE SKIP LOCKED` segítségével külön tételeket foglalnak. A foglalás 120 másodpercig él, a feldolgozás saját tranzakcióban újraellenőrzi az állapotot és a foglalás azonosítóját. Hiba után 60 másodperc múlva újrapróbálható a tétel; folyamatleállás után a foglalás lejárta teszi ismét elérhetővé. A sor feldolgozása alatt tartott adatbáziszár védi a lezárást a foglalás lejártakor is.

A lejárati függvények, indexek és triggerek a verziózott V1 migráció részei. A meglévő R24 séma átvétele ezeket is ellenőrzi, nem számolja újra a tárolt lejáratokat. Az első R26-telepítéshez készíts adatbázismentést, állítsd le a régi backendpéldányokat, és próbáld ki a frissítést elkülönített visszaállításon. Az inicializált próbák saját időbeállításukat őrzik, a korlátlan idő null marad; a tanári időhosszabbítás, assignment- és osztályterem-aktiválás a tárolt lejáratot ugyanabban a tranzakcióban frissíti.

A kapcsolók: `app.jobs.expiry.enabled` (alapértelmezésben true), `app.assignments.expiry-scan-ms` és `app.challenges.expiry-scan-ms` (15000). A `app.job.lag{operation=ASSIGNMENT_EXPIRY|CHALLENGE_EXPIRY}` a kör végén frissül; növekvő késésnél a hibaszámlálót, telítettséget és DB-várakozásokat együtt vizsgáld. A köteg- és időkorlát nem jelent garantált terhelési SLA-t.

### Élő értesítések több példányon

Az SSE-kapcsolat csak frissítési jelzést küld; a tényleges adatot továbbra is a jogosultságvédett API tölti le. A példányok a közös PostgreSQL `LISTEN/NOTIFY` csatornáján, e-mail-cím és üzleti adat nélküli célazonosítóval jeleznek egymásnak. Ehhez minden backend egy külön adatbáziskapcsolatot tart fenn a normál Hikari-poolon felül; külön broker nem szükséges. A példányok ugyanazt az adatbázist és JWT-kulcsot használják. Kapcsolatvesztés után a busz újracsatlakozik és helyi frissítést kér; az időszakos kliensfrissítés tartalékként megmarad.

A küldés példányonként alapból 8 elkülönített munkaszálat használ, kapcsolatonként összevont pinggel. A maximum 2048 élő kapcsolat, egy felhasználóhoz 6; telítettségnél 429 és `Retry-After: 5` válasz jön. A kliens korlátos késleltetéssel próbálkozik újra. A stream legfeljebb 5 percig, illetve a JWT lejáratáig él. A küldés 5 másodperces watchdogot és a proxy felé blokkoló írás időkorlátot kap; ez nem a teljes stream időkorlátja.

A backend Spring-beállításai: `app.sse.max-connections`, `app.sse.max-connections-per-user`, `app.sse.writer-threads`, `app.sse.send-timeout-ms`. A korlátok példányonként érvényesek. A védett metrikák között a `app.sse.writer.queue`, `.active`, `app.sse.bus.connected`, `.queue`, `.failures`, `.dropped`, `.published` és `.received` mutatja a terhelést és a helyreállást. A busz értesítési pufferének maximuma 2048 cél; túlterhelésnél jelzés maradhat ki, amit a tartalék API-frissítés helyrehoz. Ez nem tartós üzenetküldési sor vagy teljes alkalmazásra vonatkozó kapacitásgarancia.


### Frontend tartalom- és böngészőpolicy

Az éles Nginx CSP-je alapból tilt, saját originről enged szkriptet és API/SSE-kapcsolatot; inline JavaScript, eval, külső szkript, iframe/object és idegen hálózati cél nem engedélyezett. A React, Bootstrap és a képkivágó miatt inline CSS szükséges; ez nem jelent inline JavaScript-engedélyt. A CSP-t az első aktiválás előtt report-only módban, majd valódi böngészős tiltási próbával ellenőriztük. CSP-jelentések külső gyűjtőre nem kerülnek; a böngésző konzolja mutatja a sértéseket.

Kép csak a saját originről, illetve HTTPS-en a következő pontos hostokról tölthető: `res.cloudinary.com`, `cdn.discordapp.com`, `lh3.googleusercontent.com`–`lh6.googleusercontent.com`, `placehold.co`, `upload.wikimedia.org`, `assets-global.website-files.com`. Wildcard és tetszőleges HTTPS-forrás nincs. A `data:`/`blob:` képek a helyi képkivágás és Bootstrap miatt engedélyezettek a CSP-ben; tananyag-/profil-URL-ként a kliensszűrő ezeket sem fogadja el. Tiltott tananyagkép helyett érthető jelzés, tiltott profilkép helyett a meglévő avatar-fallback jelenik meg. Az engedélylistát a `frontend/nginx.conf` és `frontend/src/utils/contentUrl.js` együtt kezeli; egyezésüket teszt védi. Új képforrás bevezetésekor mindkettőt módosítani és az átirányításokat ellenőrizni kell.

A válaszok `Referrer-Policy: no-referrer`, `X-Content-Type-Options: nosniff`, `X-Frame-Options: DENY` és tiltó camera/microphone/geolocation/payment/usb Permissions-Policy fejléceket kapnak. A localhost önaláírt TLS-e fejlesztési állapot: HSTS-t itt nem kapcsolunk be, mert a helyi HTTP:8080 OAuth-belépést is HTTPS-re kényszeríthetné. Megbízható publikus domainre telepítéskor állíts be domainre kiadott TLS-tanúsítványt, ugyanazon HTTPS-originre proxyzott API/OAuth-útvonalakat és HSTS-t (kezdetben rövid max-age; includeSubDomains/preload csak valamennyi érintett host ellenőrzése után). Külső API-originhez a connect-src külön módosítása szükséges. A JS-ből olvasható access-token megmarad a jelenlegi auth-kontraktus szerint; a CSP nem helyettesíti a helyes DOM-kezelést, és nem jelent általános XSS-mentességet.

### Identity keys (R16)

New local/OAuth registrations and email changes store trimmed, `Locale.ROOT` lower-case email addresses. Login, password reset and repository identity reads use the matching case-insensitive, space-trimmed database key, including legacy stored addresses. Plus tags and dots are preserved; email equality never links OAuth accounts. Existing emails, token subjects, display names and friend codes are not rewritten.

`db/identity-uniqueness-v1.sql` adds `uk_r16_email_key` on `lower(btrim(email))` and `uk_r16_name_tag` on `(btrim(name), user_tag)` for accounts without a `DELETED` role or the legacy `password_hash=DELETED` anonymization marker. Display names remain case-sensitive. Both forms of anonymized accounts may share their display identity and are excluded from name/tag lookup. Inactive accounts with real credentials and OAuth accounts with a null password still reserve their name/tag. No new column is required. Startup checks for legacy conflicts under a transaction/table lock and refuses the upgrade with counts only; it never merges or deletes conflicting identities. Installed index definitions are verified without rescanning user data. Back up the database and stop older backend instances before the first upgrade; resolve any reported conflicts explicitly before retrying.

Enrollment and rename allocate tags/codes under a shared PostgreSQL transaction advisory lock (five-second query timeout); collisions regenerate up to 100 times. New friend codes use six random characters in `ABC-DEF` form. Existing friend codes remain valid. Database unique guards remain the final boundary for other concurrent writers; a uniqueness violation rolls back and returns the existing HTTP 409 conflict response.

### Challenge attempts and timing (R09)

A challenge fixes EASY/MEDIUM/HARD at creation. Only the challenger may start/submit during DRAFT, then only the opponent during PENDING. Starts, scoped answer checks and new submissions reject closed/expired challenges (the exact deadline is already expired), including after waiting for the challenge lock. Raw challenge exercise previews require a recorded start. Reopening resumes the same allocation and original start time; it does not create another competitive attempt. Browser-only unsent answers are not a server-side draft.

The first participant freezes the exercise IDs, prompts, solutions and media; the opponent receives that same snapshot even if curriculum/profile settings change. Challenge result duration is the server's elapsed wall time from first start to submission arrival, rounded up to seconds; pauses/offline time count. Client-supplied seconds do not affect challenge results or tie-breaking. Equal score and equal server seconds are a draw. Successful duplicate submissions return the stored response without new XP/results, including after closure/expiry; new work is rejected. Normal practice retains its intentional local answer-hash optimization.

`db/challenge-attempt-v1.sql` installs unique participant keys on challenge lesson attempts and results. Two boolean `challenge_guarded` columns (lesson_attempts/results) distinguish preserved legacy history from guarded new writes; snapshot media fields and response timing are additive. Existing rows remain false, while new ORM and SQL inserts use true. Startup runs a non-destructive duplicate preflight and verifies index definitions. Back up and stop older backends before upgrading; historical unguarded duplicates are preserved; guarded duplicates stop the upgrade, never trigger automatic deletion or merging. Ambiguous historical allocations/results reject new competitive work with a request to create a fresh challenge. Legacy pending challenges without a recorded challenger snapshot cannot issue a new opponent attempt; create a fresh challenge instead. Existing recorded allocations keep their original start time.

### Feedback and public practice material (R37)

Ordinary non-translation practice keeps local answer-hash feedback to avoid unnecessary `/check` calls. The exercise salt is a public compatibility value in browser assets. Candidate choices can be hashed offline, so this is a UX optimization; all final scores and XP come from server evaluation of the raw submitted answers and the server-owned allocation.

Challenge allocations omit the practice hash, and the lesson player always uses the allocated server check for challenges, even if an old/cached payload contains a hash. These are friendly practice challenges built from material participants may already have seen; their server-owned score and elapsed time are not a promise of confidential questions or supervised testing.

Assignment start/recovery transports detached prompt copies, without the correct-answer model or reserved solution/hash metadata (including nested option metadata). Assignments with feedback disabled also omit hint fields. Feedback-enabled assignments retain instructional hints and their allocated server check. The original curriculum and server solutions remain intact for grading; R32 publication and no-feedback oracle restrictions still apply. Previously studied material can remain familiar to students independently of transport filtering.

### PostgreSQL image build context

`database/Dockerfile` builds the PostgreSQL runtime used by Compose and the isolated database test runner. It pins the upstream PostgreSQL 15.19 Alpine image by digest, applies available Alpine package updates at build time, removes the unused root-only `gosu` helper, and runs directly as `postgres`. `database/.dockerignore` admits the build files and the two generic application-role bootstrap scripts. Database contents live in the Compose `postgres_data` volume; this directory contains no database dump, credentials or user records.

### Runtime boundaries and starting capacity budget (R27)

The base Compose file publishes HTTPS on 443 and an HTTP-to-HTTPS redirect on 80. PostgreSQL and the bootstrap service use the internal `data` network; only the backend also joins the frontend's `edge` network for proxy traffic and outbound integrations. Direct developer ports require the explicit `docker-compose.dev.yml` override and bind to IPv4 loopback. Do not use that override for a public deployment.

| Component | Memory / CPU / PID limit | Connection and work budget |
|---|---|---|
| PostgreSQL | 768 MiB / 1 CPU / 128 | 60 total connections; 128 MiB shared buffers |
| Backend | 1536 MiB / 2 CPU / 256 | Hikari 12, dedicated LISTEN 1, role cap 16; Tomcat 64 threads / 2048 sockets / 256 backlog |
| Frontend | 256 MiB / 0.5 CPU / 128 | Nginx bounded connections and SSE write timeouts |
| Role bootstrap (one-shot) | 64 MiB / 0.25 CPU / 32 | Must complete before backend startup |

The runtime role has no superuser, role/database creation, replication, RLS-bypass or inherited-role privileges. Bootstrap creates or updates it atomically and reassigns the application's existing database/public schema, tables, sequences and functions to it, excluding extension members. It refuses an existing privileged/inherited role. This retains the schema-owner permissions used by Flyway. Migration startup uses separate short-lived connections with these same credentials; ordinary request connections keep their configured pool bounds. Stop old backends and take a verified private backup before the first upgrade. Existing `DB_USER`/`DB_PASSWORD` remain administrator credentials; changing those environment values does not rotate an existing PostgreSQL volume's password. Never delete the data volume to apply this change.

The backend runs as UID/GID 10001 with a read-only root filesystem, dropped Linux capabilities and a bounded writable `/tmp`. Hikari acquisition times out after 2 seconds; PostgreSQL statements, lock waits and idle transactions after 10, 3 and 15 seconds respectively. Default Spring transactions have a 10-second timeout. The application gets 20 seconds for graceful shutdown inside Docker's 30-second stop window. Limits are a starting budget for one backend, not a universal capacity guarantee. Before adding replicas, sum every pool and dedicated connection, leave administrator/system headroom below PostgreSQL's 60-connection limit, and measure on the target host. A shared role's 16-connection cap applies across all replicas using it.

Container health checks use PostgreSQL readiness and backend `/actuator/health/readiness`. Readiness includes database availability; liveness checks application state independently so pool exhaustion does not imply process failure. The two backend probe URLs return status only and are blocked with 404 at Nginx. Other Actuator endpoints retain administrator authentication. Docker health alone does not restart a running unhealthy container; operator supervision must distinguish sustained failures from temporary overload.

Reproducible checks (Docker required, disposable databases only):

```powershell
python scripts/check_runtime_compose.py --output .quality-reports/runtime-compose.json
python scripts/database_runtime_check.py --output .quality-reports/runtime-role.json
python scripts/quality_gate.py integration
```

The R27 reference run used a Docker VM with about 8 GiB RAM: 1000 authenticated synthetic accounts each completed one HTTP request in waves of 32; the constrained backend image also completed 1000 real profile reads with the non-superuser role, read-only filesystem and the limits above. Pool exhaustion failed within its timeout and recovered; an overlong statement was cancelled and its connection reused. A separate HTTP/SSE test opened 1100 authenticated streams with eight writers and no orphan registrations. These are bounded workload checks, not a mixed production workload, long soak or proof of 1000 simultaneous active users. Public deployment capacity and SLOs require measurements with representative courses, exams, external service latency and the actual host.

### Personal-data inventory, export and deletion (R35)

The authenticated JSON export is an own-account snapshot with repeatable-read isolation, a ten-second transaction budget and limits of 10,000 source records and 10 MiB. The source-byte check is conservative (it includes stored snapshots); a final serialized-size check also applies. An oversized export returns HTTP 413 with instructions to request an operator-assisted export, never a silently truncated file. There is no automatic large-export job. Operators should use an isolated, access-controlled snapshot and the same ownership/publication rules for a larger export, never hand out a database dump. The existing per-account export rate limit applies. Downloaded files contain personal data and need private storage.

| Storage / data | Own export | Account deletion / current retention |
|---|---|---|
| `users` | Profile/preferences, course, activity and identity-provider subject; no password hash | Name/email/tag/friend code/avatar/provider subject removed or replaced; access disabled, role DELETED. Internal UUID and statistical history remain. |
| `student_vocabulary` | All courses, translations, source and SRS dates/state | Deleted |
| `lesson_attempts`, `dynamic_practice_attempts` | Own allocation IDs/input/result metadata; no stored solution snapshot | Deleted |
| `results`, `progress`, `user_achievements` | Own learning results/progress/award metadata | Retained against the deleted account UUID for shared history/statistics; no automatic retention expiry |
| `friendships` | Own incoming/outgoing relation IDs/status/dates; no other account's email/profile | Deleted in both directions |
| `challenges` | Own participation, timing and outcome IDs | History retained; DRAFT/PENDING becomes EXPIRED without awarding deletion-related XP |
| `classroom_members`, `assignment_accommodations` | Own membership and timing settings | Deleted |
| `classrooms`, `classroom_assignments`, `assignment_exercises` | Authored room/assignment metadata; no other learner's work, invite code or exercise solution snapshot | Owned classrooms archived. Shared teacher contributions and exercise references retained; no automatic expiry |
| `assignment_sessions` | Own draft, submitted input and timing. Scores, comment and full feedback only under the existing R32 publication rule, including archived assignments | Own draft, answer payload, allocation and teacher comment cleared; unfinished own session closed. Scores/history retained. Other learners' work retained |
| `oauth_identities`, `oauth_link_intents` | Own linked subject/provider/date and pending request dates, never confirmation/state/session hashes | Deleted |
| `refresh_tokens`, `verification_tokens`, `password_reset_tokens`, `email_change_tokens`, `account_deletion_tokens` | Request/session dates and own pending new email; never tokens, passwords, hashes or OTPs | Deleted atomically; old verification/reset links cannot reactivate the account. Normal expired-token cleanup remains applicable |
| `invitation_links` | Own invitation metadata, not usable link tokens | Revoked; metadata retained |
| `mail_outbox` | Own delivery metadata only, no encrypted payload or mail code | Purged; normal completed metadata retention is seven days |
| `admin_logs` | Own/targeted event type, IDs and date; free-text details excluded | Linked actor/target details and legacy details containing the old email are redacted; event/UUID retained |
| `request_budgets` | Not directly attributable: opaque quota keys only | Existing expiry cleanup; no raw account/email/IP values stored |
| Courses, topics, lessons, exercises, achievement definitions | Referenced by the learner's history; not a full curriculum/solution export | Shared reference material retained |
| Managed Cloudinary profile uploads / `media_deletion_tasks` | Current profile image URL, not a binary image archive or provider-account export | Current and newly replaced managed images queued for deletion; tasks retain only provider public ID and retry/lease metadata until acknowledgement |
| SMTP mailboxes, OAuth-provider avatars/accounts, Cloudinary backups/CDN, private DB backups and old downloaded exports | Outside the application's JSON snapshot | Not erased by a database transaction. Provider/operator retention and access rules apply; an already delivered email cannot be recalled |

This is a technical inventory, not a legal-compliance certification or a claim of irreversible anonymity: retained UUID relationships, shared teacher free text and independent backups can still allow correlation. Shared records currently have no automatic expiry; set an explicit deployment retention policy before public use. Existing private backups/exports are neither rewritten nor automatically deleted by account removal. Before restoring an older backup to service, retain the latest deleted-account UUID list separately and reapply those deletions in isolation; otherwise an old backup can restore removed identities. Keep backup encryption keys separate, restrict access, and apply the operator's retention schedule.

Cloudinary calls use a dedicated single worker per backend, outside DB transactions and the shared exam scheduler. Each pass claims at most ten tasks with `SKIP LOCKED`, a 60-second lease and an acknowledgement fence. Failures retry after one hour; process loss resumes after lease expiry. Tasks remain pending until confirmed, with no silent discard. The provider request has bounded timeouts, uses `invalidate=true`, and accepts `ok`/`not found` as successful idempotent cleanup. Only original `languageapp/profiles/...` image URLs from this deployment's configured Cloudinary cloud are eligible; external OAuth avatars, transformed/ambiguous legacy URLs and curriculum images are excluded. Unlinked/orphan assets require a private provider inventory and explicit operator review: this includes historical uploads, a lost provider upload response, or database unavailability between upload and adoption. Replacement tracking starts with this release and cannot make the provider upload and database commit atomic. CDN invalidation is asynchronous and provider backups may remain according to provider settings ([Cloudinary destroy reference](https://cloudinary.com/documentation/image_upload_api_reference#destroy)).

Administrators can monitor `app.media.cleanup.pending`, `.completed` and `.failures`; retry/scan logs contain no asset URL, account or provider response. Investigate sustained pending work/failures and review unknown legacy URLs rather than deleting an entire provider folder. `app.media.cleanup.enabled=false` disables only the worker; persisted tasks remain. No user-table column is added: the versioned V1 schema contains `media_deletion_tasks` (`public_id`, `created_at`, `next_attempt_at`, `attempts`, `lease_until`, `lease_token`) and its due index. Existing R24 installations already have these objects and their adoption is verified before migration. Upgrade with a verified backup and stop older backend instances first.

An idempotent legacy repair also applies this erasure to accounts already marked `role=DELETED` or `password_hash=DELETED` by earlier releases. It excludes administrators and never selects a normal/banned account merely because it is inactive. Startup and subsequent one-minute scans claim at most ten marked accounts within a two-second work budget, using per-account transactions and `FOR UPDATE SKIP LOCKED`. Already-clean accounts are skipped without rewriting their identifiers. The same atomic erasure removes residual vocabulary, private exam payloads and linked audit details; retained scores/UUID history remain. Failures roll back that account and retry later. `app.privacy.legacy-cleanup.enabled=false` disables automatic repair; tests invoke the bounded method explicitly. Verify active-account data separately when upgrading: the total vocabulary count may legitimately decrease as previously deleted accounts' residual words are erased. Back up before enabling repair and retain the private before/after evidence.

The versioned schema includes the four-value `users_role_check` with DELETED before any erasure runner starts. Existing R24 adoption verifies its exact supported semantics; unknown/custom incompatible checks stop startup for review. The earlier role/uniqueness/expiry/index installers now exist only as isolated test fixtures, and are excluded from the runtime JAR.


### Bounded list APIs (R24)

Admin users, classrooms and audit logs; admin curriculum topics/lessons/exercises; vocabulary hub; active/past challenges; and teacher/student assignment-session histories use `{ items, nextCursor, hasMore }`. `limit` defaults to 25 and accepts 1–100, `q` accepts up to 100 characters, `direction` is ASC/DESC. Search is case-insensitive and treats `%`, `_` and `!` literally. Invalid limits, directions, state filters or cursors return 400. The client keeps one page in memory, cancels outdated requests, resets pagination on search/order/account/course changes, and provides previous/next, retry, reload-current and refresh-from-start controls. Search requests are debounced by 200 ms.

Ordering uses an explicit domain key plus UUID: user/classroom/topic name; log timestamp; lesson order; exercise UUID; vocabulary next-practice instant; challenge expiry (legacy fallback to start/epoch); session start time. Vocabulary preserves ASC/DESC and ALL/LEARNING/MASTERED (mastery >=4). Admin status filters accept ALL/ACTIVE/INACTIVE; session publication filters accept ALL/GRADED/UNGRADED. Each request reapplies authorization and ownership/publication checks. Cursors are opaque query-bound positions, not credentials or authorization. Inserts before an already visited position do not shift following pages; use refresh-from-start to see new earlier rows. This is a live traversal, not a frozen database snapshot: editing a sort key or membership/filter state can move a record.

Curriculum list responses contain summaries without descendant collections or solutions. Load lessons via `/api/admin/curriculum/topic/{id}/lessons`, exercise summaries via `/api/admin/curriculum/lesson/{id}/exercises`, and the complete authorized preview via `/api/admin/curriculum/exercise/{id}`. Import target selectors use the same paged topic/lesson searches; keep a selected UUID when navigating another page. Session lists omit answer payloads entirely; `/api/assignments/sessions/{id}/published` returns one authorized finished attempt under the existing publication policy. `/api/assignments/{id}/submission-summary` calculates teacher totals, average and hardest question across all finished attempts, independent of the displayed page. Flashcards shuffle one 25-word batch and fetch the next batch after completing it. Compact known-word lookup state and small reference-definition lists retain their existing contracts.

Deployment adds ten non-unique `idx_r24_*` indexes, no columns or data rewrites. The indexes are part of the versioned V1 schema, with contract validation on existing R24 adoption. Back up the database, stop older backends, test the upgrade on a restored copy and deploy backend/frontend together because list response shapes changed. Existing indexes remain available to older images for rollback. Verify index presence, actual query plans and healthy containers after upgrade; page-size limits alone are not a capacity claim for arbitrary histories or searches.

The backend and Nginx runtime stages require `libexpat>=2.10.0-r0` and `zlib>=1.4-r0`; rebuild their OS upgrade layers when updating this security floor, rather than reusing a cached older `apk upgrade` layer. Runtime image audits remain the verification gate.


### Versioned schema and resumable bootstrap (R26)

The backend runs Flyway before JPA, then Hibernate `ddl-auto=validate`. V1 contains the complete application schema, including the previously installed business guards and expiry triggers. V2 aligns the reviewed legacy defaults/checks and email-change FK behavior and creates `bootstrap_seed_history`; Flyway creates its own `flyway_schema_history`. No existing user-data column is added. Existing rows are not rewritten by these migrations.

An empty database executes V1 and V2. An unversioned R24 database is first checked against `db/baseline/r24-v1-contract.json`: required columns/types/nullability/defaults, constraints, indexes, functions and triggers must match the reviewed contract or its explicit PostgreSQL dump/restore deparse variants. Known generated constraint names may differ; the required semantics and managed guard/index names must match. Extra legacy objects are preserved. A compatible database receives an explicit signed-description V1 baseline, then V2. Arbitrary nonempty databases and incompatible schemas are refused before a baseline is written. Older unversioned layouts must first be upgraded to the supported R24 layout through a reviewed upgrade path; never mark them current blindly.

`baseline-on-migrate` stays false, clean is disabled, out-of-order migration is refused, and unknown future migrations or checksum mismatches stop startup. The baseline signature covers immutable V1/adoption resources with canonical LF line endings. The current post-migration contract is kept separately in `db/schema/current-contract.json`, so future migrations can evolve the model without rewriting the historical adoption signature. Catalog comparison uses UTC and a fixed search path and restores the connection's prior settings. A bounded PostgreSQL session lock covers adoption and migration; Flyway also keeps its own history lock. Temporary migration connections use the existing configured credentials outside the request pool, and their physical database is checked against the application's datasource. Allow startup connection headroom; no extra privileged password is introduced.

Bootstrap v1 is declared by `data/bootstrap-v1.json`, with LF-normalized SHA-256 checksums for the shipped curriculum/achievement resources. The whole bundle is parsed and validated before any seed unit is registered. Courses exist before topic import. Each course, whole topic or achievement and its completion marker commit together under a shared transaction advisory lock; another replica rechecks the marker after acquiring that lock. A failed topic rolls back fully, completed topics stay committed, and the next startup continues missing units. Failures stop startup rather than reporting a successful incomplete import. Admin topic/achievement imports participate in the same lock protocol.

A pre-existing topic is adopted by course code and exact name as a whole, including inactive or teacher-edited contents. Existing achievements are adopted by exact name without overwriting criteria, descriptions or active state. Historic duplicate-name groups are kept intact and recorded as adopted without selecting an arbitrary UUID. Missing topic/award units are created; seeded content subsequently removed or edited by an operator is not automatically resurrected once its ledger entry exists. This preserves historical customization while recovering interruptions between the old atomic topic imports. Bootstrap history contains only technical seed keys/checksums, referenced catalog UUIDs, outcome and timestamp; it is not learner data.

Deploy with a verified private backup and all older backends stopped. Test both empty installation and an isolated full restore, build the backend, then replace only the backend service. Keep the existing database volume and previous image tag. Verify both migration records, the seed ledger, readiness and preservation of the pre-existing application records. No manual column-add SQL or normal frontend change is required. Restarts must not add duplicate seed content or rewrite completed ledger entries. The role remains schema owner for migration DDL; its existing R27 non-superuser/connection limits remain applicable.

Future schema changes need new `V<number>__description.sql` files and an updated current contract captured from an isolated migrated database using the shipped catalog query. Never edit applied migration files, immutable R24 adoption resources, recorded checksums or completed seed-v1 resources to bypass validation. Add an explicitly reviewed new seed version/manifest and loader entry for new bootstrap content. Do not call automatic repair/clean after a validation error; retain the backup, restore the reviewed files or prepare a forward migration, and repeat the isolated upgrade proof.


### Dinamikus kurzusok és tananyagimport

A kurzust UUID azonosítja; egy nyelvhez több, külön haladást és SRS-t vezető kurzus tartozhat. A magyar kezelőfelület magyar → idegen nyelvű, latin betűs tananyagokra készült. Az admin Kurzusok fülén állítható a cím, a célnyelv, a zászlókép, az alapértelmezés és az opcionális külső szótár. Új kurzus piszkozatként jön létre. Publikáláshoz aktív témakör/lecke és érvényes feladat kell; bekapcsolt szótárhoz sikeres próba is szükséges. Archiválás után a korábbi résztvevők folytathatják a tanulást; letiltás után új tanulás nem indulhat, de a megkezdett dolgozat befejezhető és az eredmények megmaradnak.

A Tananyag CMS célfüggő JSON-mintát ad. Az 1-es formátum `schemaVersion: 1`, `level` (`FULL_TOPIC`, `LESSON`, `EXERCISE`) és `items` mezőkből áll; a célkurzust/témakört/leckét az adminfelületen kell kiválasztani. A korábbi listafájlok továbbra is ellenőrizhetők. Az import hozzáad, a meglévő tananyagot nem írja felül. Előbb szerveroldali előnézet készül a célról, darabszámokról és feladatmintákról; a hibák indexelt JSON-útvonallal jelennek meg. Menteni csak a változatlan fájlhoz, célhoz és adminhoz kötött, 15 percig érvényes előnézetet lehet, egy alkalommal. Hiba esetén a teljes import visszagördül.

A használható szolgáltatói fordítások nyelvpár és normalizált szó/kifejezés szerint tartósan közösek, automatikus lejárat nélkül. A már eltárolt személyes vagy közös jelentés új külső kérés nélkül használható; sikertelen válaszból nem lesz használható találat. Rövid adatbázis-lease hangolja össze a párhuzamos példányokat; HTTP-hívás közben nincs nyitott adatbázis-tranzakció. A személyes SRS-kártyák továbbra is különállók. Az új automatikus kártyák rögzítik a közös fordítás azonosítóját és verzióját; a régi vagy saját jelentéseket nem emeljük át ellenőrizetlenül közös adatként. Az admin Szótár és SRS felületén a közös jelentések javíthatók és felülvizsgálatra jelölhetők; az új szótári lekérés külön elfogadást igénylő előnézetet ad.

A külső szótári fordításokat a Google Translate biztosítja a Cloud Translation Basic (v2) API-n keresztül. A beállítás menete:

1. Hozz létre külön Google Cloud-projektet a fordításhoz, rendelj hozzá számlázási fiókot, és engedélyezd a Cloud Translation API-t.
2. Hozz létre az adott projekthez egy API-kulcsot, korlátozd a Cloud Translation API-ra, és állítsd be a backend `GOOGLE_TRANSLATE_API_KEY` környezeti változóját. Compose használatakor a helyi, Gitből kizárt `.env` fájlba írd. Fix éles kimenő IP-nél IP-korlátozás is beállítható. [Google Cloud Translation](https://cloud.google.com/translate) · [API-kulcsok](https://docs.cloud.google.com/docs/authentication/api-keys-best-practices)
3. Építsd újra a backendet és a frontendet a használt Compose-konfigurációval. Próbálj ki egy, a közös szótárban még nem szereplő szót, majd nyisd meg újra a tárolt találatot. Kulcs hiányában vagy szolgáltatói hiba esetén a külső fordítás nem érhető el, az eltárolt jelentések továbbra is használhatók.

A backend a ténylegesen kiküldendő szavak és kifejezések Unicode-karaktereit a Google-hívás előtt lefoglalja, az adminos újralekéréseknél is. A PostgreSQL-ben megosztott keret kapacitása 14 000 karakter, és folyamatosan töltődik vissza napi 14 000 karakter ütemében. Egy teljes keretből induló 31 napos időszakban így legfeljebb 448 000 karakter küldhető. Az appkorlát a közös adatbázist használó példányokra vonatkozik. Az önálló teszt- és éles adatbázisok számlálói külön futnak, ezért használj hozzájuk külön Google-projektet, vagy összegezd a fogyasztást. A Google díjmentes számlázási jóváírása és az ugyanazon jóváírást terhelő más használat továbbra is számít. [Google-árazás](https://cloud.google.com/products/translate/pricing)

A régi MyMemory-jelentések az adminisztrációban egyenként javíthatók. Az új szótári javaslat lekérése Google-fordítást kér, és csak az admin elfogadása frissíti a fő jelentést a hozzá kapcsolt kártyákon.

A V3–V7 migrációkat és a jelenlegi sémaszerződést backend/frontend frissítéssel együtt kell használni. Az alkalmazásfrissítés előtt teljes privát mentés és izolált visszatöltési/migrációs próba szükséges, a korábbi adatbázis-volume megtartásával. A korábban alkalmazott V1/V2 és a rögzített seed-források változatlanok.

A HUB-ban kurzusonként kézzel is felvehető szó és magyar jelentés, eltárolt vagy kifejezetten kért külső szótári segítséggel. Az azonos normalizált szóhoz ugyanazon felhasználó és kurzus esetén egyetlen kártya tartozik. Későbbi tananyagbeli találkozáskor a meglévő kártya és SRS-haladás használható. A jelentés szerkesztése megőrzi az SRS-t; a kézzel felvett kártya megerősítéssel törölhető. A saját jelentés nem kerül a közös fordítástárba, és azt későbbi közös javítás sem írhatja felül.

A kézi eredet és a saját jelentés külön jelölés: változatlan, szerver által ellenőrzött közös jelentéssel a kézzel felvett szó is automatikus jutalmazású. Egyéb saját jelentéssel helyes dinamikus válaszonként 1 XP jár a szokásos 2 helyett. Hibátlan, saját jelentésű szót is tartalmazó sor bónusza 5 XP a szokásos 10 helyett. A saját válaszok és e sorbónuszok együttes kerete 50 XP/nap/fiók, a többi automatikus válasz jutalmától függetlenül; az SRS a keret elérése után is működik. A kiosztott kérdés besorolása rögzített; közben módosított vagy már másként gyakorolt kártyára nem jár újabb jutalom vagy SRS-frissítés.

Fiókonként összesen 1000 élő kézzel felvett kártya és napi 100 új felvétel engedélyezett, valamennyi kurzust együtt számolva. Változatlan közös jelentéssel kézzel felvett kártya is fogyaszt felvételi keretet. Törlés az élő keretben felszabadít helyet, az aznapi felvételi számlálót nem csökkenti. A tartós napi felvételi és XP-keret UTC éjfélkor áll vissza; az állapot és a helyi időre átszámított visszaállás a HUB-ban látható. A saját jelentésű szavak nem számítanak bele a szókincsgyűjtő és mesteri szókincs achievementek számlálójába; saját jelentésű szót tartalmazó dinamikus sor nem ad százalékos teljesítményhez kötött achievementet. A tényleges aktivitás és a megszerzett XP továbbra is érvényes.


Az admin közös javítása kizárólag a fordításhoz azonosítóval kapcsolt, közös jelentésű kártyákra terjed ki, minden kurzusban. Az SRS-szint és ismétlési időpont megmarad. Felülvizsgálat alatt a közös jelentés és kapcsolt kártyái nem használhatók gyakorlásra; az automatikus API-keresés nem írhatja felül az érvénytelenítést. Javítás után a kártyák újra gyakorolhatók. A szótár-felugró újranyitáskor friss szerveradatot kér a tartós fordítástárból, külső hívás nélkül, ha van használható tárolt jelentés. Az admin kifejezett újralekérése megkerüli a szolgáltatói kliens helyi cache-ét is, a meglévő hálózati és kérési limitek megtartásával; a 15 perces előnézet adminhoz, fordításhoz és verzióhoz kötött.

A célzott támogatási kártyakezelés konkrét felhasználó kiválasztása után, kötelező indoklással enged javítást és megerősített törlést. A javítás megőrzi a személyes besorolást és SRS-t, a közös fordítás kapcsolatát viszont leválasztja, így a későbbi közös módosítás nem írhatja felül. Az admin közvetlenül nem állíthat SRS-szintet vagy ismétlési időpontot. A műveletek verzióellenőrzöttek és auditáltak; a tanulói kártyaműveletek naplója célfelhasználóhoz kötött, így a fióktörlés a személyes naplórészleteket is eltávolítja.


A szóbankos feladatokban a pontozott fogantyú egérrel, érintéssel és tollal húzható: szót lehet a válasz adott helyére beszúrni, átrendezni vagy a választható szavak közé visszatenni. A válasz csak érvényes elengedéskor változik; külső területre ejtés vagy Escape megszakítja a mozgatást. Kattintásos alternatívaként a fogantyú aktiválása után a beszúrási hely gombja választható. A szavak hagyományos kattintásos/Enter/Szóköz hozzáadása és eltávolítása megmarad; a válaszban Alt+Bal/Jobb, illetve Alt+Home/End is használható. A módosítások képernyőolvasós visszajelzést és fókuszkövetést kapnak. Ellenőrzés, feladatváltás és külső válasz-visszaállítás érvényteleníti a folyamatban lévő mozgatást. Ez a közös komponens a leckékben, dolgozatokban, válaszjavításban és dinamikus gyakorlásban is működik; a szervernek átadott válasz továbbra is ugyanaz a szövegformátum, adatbázis-módosítás nélkül.

### Adminisztrációs audit és adatváltozások

Az `admin_logs` célzott üzleti eseményeket tárol: az admin azonosítóját, a műveletet, időpontját és a művelethez tartozó részleteket/célazonosítókat. A naplózott adminmódosítás és a hozzá tartozó esemény közös tranzakcióban történik; a négy kompatibilitási importvégpontnál (témakör, lecke, feladat, kitüntetés) is visszagördül a mentés, ha a naplózás meghiúsul. A CMS előnézetes importja emellett a felhasználási bizonylatot is ugyanebben a tranzakcióban kezeli.

Ez célzott eseménynapló, nem minden adatbázissor összes korábbi értékének története vagy megváltoztathatatlan naplótár. A fióktörlés az érintett személyes naplórészleteket is redaktálja. A Flyway a séma változásait követi; az operatív kérésnapló hibakeresésre szolgál. Általános entitásverziózás/Envers nincs bevezetve.
