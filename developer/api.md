# API használata

A teljes útvonal-, paraméter- és választípusjegyzék az
[endpoints.md](endpoints.md) fájlban található. A jelen leírás a közös szabályokat
és az egymásra épülő hívásokat magyarázza. A példák az adatformátumot mutatják;
a helykitöltő UUID-ket saját, jogosultan elérhető rekordokra kell cserélni.

## Alapcím és adattípusok

A böngésző a frontend eredetén, `/api` prefixszel hívja a szervert. A helyi
HTTPS-konfigurációban ez `https://localhost/api`. A fejlesztői backend közvetlen
portja és az OAuth-kezdőcím ettől eltérhet; az aktuális konfigurációt használd,
ne következtesd ki a kurzus vagy a nyelv kódjából.

- JSON-törzs: `Content-Type: application/json`.
- Azonosítók: UUID-szöveg, kivéve ahol a szignatúra más típust ad meg.
- Időpillanat: ISO 8601, például `2030-01-01T10:00:00Z` vagy explicit offset.
- Felsorolásérték: a szerver enumjának pontos írásmódja, például `PUBLISHED`.
- Profilkép: multipart `file` mező, a végpont eltérő tartalomtípust vár.
- Értesítésfolyam: `text/event-stream`, nem egyszeri JSON-válasz.

A válasz lehet DTO, lista, kurzoros oldal, szöveg vagy üres törzs. A
`ResponseEntity<Void>` önmagában nem jelenti, hogy minden ilyen végpont 204-et
ad: ezt a controller határozza meg. Például a saját kártya törlése 204-es,
számos más sikeres üres válasz 200-as.

## Hitelesítés és hozzáférés

| Végpont / terület | Belépési követelmény |
| --- | --- |
| `/api/auth/**` | A filterlánc szerint nyilvános; a művelet saját token-/cookie-/Origin-ellenőrzése továbbra is érvényes. |
| `GET /api/courses` | Nyilvános publikált katalógus; `includeEnrolled=true` esetén a bejelentkezett felhasználó korábbi kurzusai is megjelenhetnek. |
| Egyéb `/api/**` | Érvényes Bearer-token; a refresh cookie önmagában nem API-hitelesítés. |
| `/api/admin/**` | Adminszerepkör a megfelelő controller-/útvonalszabállyal, valamint megerősített fiók. |
| Tanári osztály-/dolgozatmutációk | A kijelölt végpontokon `TEACHER` szerepkör, ezen túl a szolgáltatás szerinti tulajdonosi jog. Az adminszerepkörből ne feltételezz automatikus tanári hozzáférést. |
| Közösség, osztály, dolgozat, meghívó, admin, közvetlen feladatellenőrzés | Az AccountVerificationFilter szerint megerősített e-mail is szükséges. Kihívásos leckeútvonalakra ugyancsak vonatkozik. |
| Saját profil, normál lecke-/szótárgyakorlás | A megerősítési filter ezeket nem tiltja le általánosan; az adott üzleti ellenőrzés továbbra is érvényes. |

A hitelesített hívás fejléce:

```http
Authorization: Bearer <access-token>
```

A szerepkör nem helyettesíti a rekord jogosultsági ellenőrzését. Például egy
tanár másik tanár osztályát nem kezelheti, egy diák másik diák kártyáját vagy
próbálkozását nem módosíthatja. Az elutasítás pontos kódját az adott szolgáltatás
és a globális hibakezelés adja meg; nem minden üzleti elutasítás 403-as.

Forrás: [SecurityConfiguration](../backend/src/main/java/com/languageapp/backend/security/SecurityConfiguration.java),
[AccountVerificationFilter](../backend/src/main/java/com/languageapp/backend/security/AccountVerificationFilter.java).

### Jelszavas munkamenet

1. `POST /api/auth/login`: `LoginRequest`, például az alábbi törzzsel.
2. Ha a válaszban `totpChallenge` érkezik, küldd a `POST /api/auth/totp` végpontra a
   `challenge`, `code` és `rememberDevice` mezőkkel. Az OAuth kódcseréje
   ugyanilyen választ ad, ha második faktor szükséges. Sikeres hitelesítés
   után a JSON-válasz `accessToken` mezőjét használd a védett API-hívásokhoz.
3. A refresh token HttpOnly, Secure, SameSite=Lax cookie-ban érkezik; nincs a
   JSON-válaszban. A kliens cookie-küldése legyen engedélyezve.
4. `POST /api/auth/refresh` a cookie alapján új access tokent ad.
5. `POST /api/auth/logout` visszavonja a cookie-val azonosított munkamenetet és
   megjegyzett eszközt. A kliens a saját access tokenjét is eltávolítja.

```json
{
  "email": "learner@example.test",
  "password": "<a-felhasznalo-jelszava>",
  "rememberMe": false
}
```

A cookie-t kiadó vagy ellenőrző `/api/auth`, `/api/oauth-links` és TOTP-műveletek módosító
metódusai egyetlen, a konfigurált frontenddel egyező `Origin` fejlécet igényelnek.
A `Sec-Fetch-Site`, ha jelen van, csak `same-origin` vagy `same-site` lehet.
Ez parancssoros kliensre is vonatkozik. A hiányzó/hibás eredet 403-at okoz;
a CORS önmagában nem oldja fel ezt. Forrás:
[BrowserOriginFilter](../backend/src/main/java/com/languageapp/backend/security/BrowserOriginFilter.java).

Regisztrációkor a `RegisterRequest` kötelező mezői és az alkalmazás
jelszóházirendje érvényes. A nyilvános regisztráció nem adminfiók-létrehozás.
A jelszó és a visszaállítás szabályaihoz lásd a
[PasswordPolicy](../backend/src/main/java/com/languageapp/backend/security/PasswordPolicy.java) és
[AuthenticationService](../backend/src/main/java/com/languageapp/backend/security/AuthenticationService.java) forrását.

### OAuth-belépés és összekapcsolás

A `/oauth2/authorization/{registrationId}` és `/login/oauth2/code/{registrationId}`
Spring Security-végpontok, nem saját controller metódusai. A frontend az
OAuth-kezdőcímet konfigurációból veszi; a helyi backendportot ne cseréld le
automatikusan a frontend eredetére.

A szolgáltatói callback után a rövid életű egyszeri kódot
`POST /api/auth/oauth/exchange` váltja access tokenre, `{"code":"<egyszeri-kod>"}`
törzzsel. Az exchange a cookie- és Origin-szabályokat is követi. Egy meglévő
fiókhoz tartozó szolgáltatói azonosság hozzáadása külön `/api/oauth-links`
folyamat: kérés → kódellenőrzés → szolgáltatói visszatérés → előnézet → külön
megerősítés. Az azonos e-mail nem helyettesíti a tulajdonosi bizonyítást.

## Hibák és kérésismétlés

A backend API-hibái közös szerkezetűek:

```json
{
  "timestamp": "2030-01-01T10:00:00Z",
  "status": 409,
  "error": "Conflict",
  "message": "Az adatok időközben megváltoztak. Frissíts, majd próbáld újra.",
  "path": "/api/vocabulary/cards/00000000-0000-4000-8000-000000000001",
  "requestId": "<szerver-altal-adott-azonosito>"
}
```

A szerver `X-Request-ID` fejlécet is ad. Hibajegyhez ezt őrizd meg, ne tokent,
jelszót vagy nyers személyes bemenetet. A proxy saját elutasítása eltérő törzsű
lehet; a kliens a HTTP-státuszt és a tartalomtípust is ellenőrizze.

| Kód | Tipikus ok / kliensoldali teendő |
| --- | --- |
| 400 | Hiányzó vagy hibás mező, állapot vagy token; a bemenetet javítani kell. |
| 401 | Sikertelen hitelesítés; az író műveletet ne ismételd meg feltétel nélkül. |
| 403 | Jogosultság, megerősített fiók vagy böngészős eredet követelménye nem teljesül. |
| 404 | Hiányzó végpont vagy erőforrás. |
| 405 / 415 | Hibás HTTP-metódus / tartalomtípus. |
| 409 | Elavult verzió, egyediség, zárolás vagy más állapotütközés; olvasd újra az állapotot. |
| 413 | Túl nagy feltöltés, válaszpayload vagy export. |
| 429 | Kéréskvóta; kövesd a `Retry-After` fejlécet. |
| 503 | Ideiglenes kapacitás-/adatbázis-/szótárhiba; ha adott, kövesd a `Retry-After` fejlécet. |
| 500 | Váratlan szerverhiba; a hibajelentéshez kérésazonosító szükséges. |

A frontend közös API-kliensének automatikus 401 utáni ismétlése GET/HEAD/OPTIONS
kérésnél, illetve a JWT-filter `X-Auth-Rejection: before-handler` jelzése mellett
engedett. Ez a fejléc azt bizonyítja, hogy a handler nem futott le. Általános
üzleti 401 után az író kérés újraküldése duplázhatna egy már elvégzett műveletet.
A tokenfrissítés egyetlen közös folyamat, az újraküldés legfeljebb egyszer történik.

Forrás: [GlobalExceptionHandler](../backend/src/main/java/com/languageapp/backend/exception/GlobalExceptionHandler.java),
[ApiErrors](../backend/src/main/java/com/languageapp/backend/observability/ApiErrors.java),
[frontend API-kliens](../frontend/src/services/api.jsx).

## Kurzoros listázás

```http
GET /api/vocabulary/hub?courseId=<uuid>&limit=25&direction=ASC&state=ALL&q=alma
```

```json
{
  "items": [],
  "nextCursor": null,
  "hasMore": false
}
```

| Paraméter | Jelentés |
| --- | --- |
| `limit` | 1–100, alapérték 25. |
| `q` | Legfeljebb 100 karakter; kis-/nagybetűtől független részkeresés, `%`, `_`, `!` literális. |
| `direction` | `ASC` vagy `DESC`; az alapérték a végponttól függ. |
| `state` | Végpontspecifikus szűrő; a nem támogatott érték hibás. |
| `cursor` | Az előző oldal átlátszatlan `nextCursor` értéke, legfeljebb 2048 karakter. |

Az új oldalra ugyanazokat a szűrőket/scope-ot küldd, a kurzort ne szerkeszd.
Szűrés, fiók-, kurzus- vagy rendezésváltáskor indulj az első oldalról.
Az oldal nem tartalmaz teljes találatszámot, és párhuzamos változtatások mellett
nem garantál adatbázis-pillanatképet a több kérésen át tartó böngészéshez.

A hub további paraméterei és a különböző listák szűrői a
[ListReadService](../backend/src/main/java/com/languageapp/backend/service/ListReadService.java)
és [VocabularyController](../backend/src/main/java/com/languageapp/backend/controller/VocabularyController.java)
forrásában találhatók. A frontend csak akkor keres helyben, ha az első szűretlen
oldal kifejezetten teljes (`hasMore=false`, nincs következő kurzor), és az adott
lista ezt támogatja. Részleges listából nem következtethet hiányzó találatra.

## Kitüntetésimport

A `POST /api/admin/achievements/import/preview` és a `POST /api/admin/achievements/import` ugyanazt a kitüntetéslistát fogadja. Egy elem mezői a `name`, `description`, `iconUrl`, `criteria` és az opcionális `active`, amely alapértelmezésben igaz. A `criteria.type` a core ismert feltételeinek egyike. A küszöbös feltételekhez pozitív egész `target` szükséges. A régi fájlok számszövegként megadott küszöbét a szerver számmá alakítja. Az azonosítót a core osztja ki. A validáció mezőhöz köthető hibákat ad, például `$[1].criteria.target`.

Az `iconUrl` mezőben a korábbi emojiértékek és a beépített SVG-ikonok azonosítói használhatók. A támogatott azonosítók `svg:trophy`, `svg:medal`, `svg:star`, `svg:book`, `svg:target`, `svg:flame`, `svg:sprout`, `svg:people` és `svg:diamond`.

A `PUT /api/admin/achievements/{id}` a meglévő kitüntetés nevét, leírását és ikonját frissíti. A kérés `expected` és `value` objektuma ezt a három mezőt tartalmazza. A korábbi értékektől eltérő aktuális állapot ütközést jelez. A megszerzési feltétel és az aktív állapot külön kezelhető, az új feltételhez a felületen másolat készíthető.

Az előnézet a megjelenítendő definíciókat és a jutalomszabályból számolt `rewardPoints` értéket adja vissza. Az adminfelület külön jóváhagyás után küldi mentésre az ellenőrzött listát. A mentés végpontja újra ellenőrzi a listát, és az új kitüntetéseket a naplózással közös tranzakcióban rögzíti. Azonos név a csomagon belül 400-as hibát, a meglévő katalógussal ütköző név 409-es hibát ad. A meglévő katalógus ellenőrzése mentéskor ugyanazt az adatbáziszárat használja, mint a bootstrap.

## Kurzuskezelés és tananyagimport

A Tananyag CMS kurzusazonosító alapján szűri a témaköröket a `GET /api/admin/curriculum/topics?courseId=…` kérésben. A kurzuson belüli létrehozás a meglévő `FULL_TOPIC`, `LESSON` és `EXERCISE` formátumot használja. Verziózott, leckeszintű importnál az üres sorszám a témakör végére illeszti a leckét.

A `GET /api/admin/curriculum/course/{id}/export` az aktív tananyagot és a beállításokat hordozható `COURSE` csomagként adja vissza. A csomag mezői a `schemaVersion: 1`, `level: "COURSE"`, a kurzusbeállításokat tartalmazó `course` és a v1 témaköröket tartalmazó `topics`. Beállítások önálló importjához `topics: []` használható. A `POST /api/admin/curriculum/course/import/preview` ellenőriz és megszámolja az elemeket. A `POST /api/admin/curriculum/course/import` egy tranzakcióban hoz létre új piszkozatot és hozzá tartozó tananyagot.

A Bemutatkozás mintacsomagjai a Tananyag CMS-ben kurzuscsomagként importálhatók. A három fájl külön-külön importálható. [Angol](curriculum/en-introductions-pilot.json) · [Német](curriculum/de-introductions-pilot.json) · [Spanyol](curriculum/es-introductions-pilot.json)

Minden előnézet egy témakört, kilenc leckét és 270 feladatot jelez. Az import új kurzuspiszkozatot hoz létre, amelyet a kurzuskezelésből lehet közzétenni. A csomagok bekapcsolt külső szótárt kérnek a nyelvhez illő `hello`, `hallo` vagy `hola` próbaszóval. A közzétételhez elérhető fordító vagy tárolt közös találat kell. Az elkülönített integrációs próba nyelvenként mind a kilenc leckét végigjátssza mindhárom nehézségen, és ellenőrzi az alternatív válaszokat, a 2700 XP-t és a témakörmasteryt.

A `GET /api/admin/curriculum/editor/{level}/{id}` a vizuális űrlaphoz célnyelvet, verziót és v1 dokumentumot ad. A feladatnál a `referenced` jelzi, hogy kiosztás vagy próba hivatkozik-e rá. A `PUT` a `version`, `item` és opcionális `replace` mezőket fogadja. A témakör, a lecke, a nehézségváltás és a még nem hivatkozott feladat szerkesztése megtartja az azonosítót. Hivatkozott feladat tartalmi módosításakor a `replace: true` a kifejezetten kért új verziót menti, és ugyanabban a tranzakcióban felfüggeszti a korábbit.

A `POST /api/admin/curriculum/exercise/{id}/transfer` a `version`, `sourceLessonId`, `targetLessonId` és `mode` mezőket fogadja. A céllecke ugyanahhoz a kurzushoz tartozik. A `COPY` új azonosítójú feladatot hoz létre, a `MOVE` megtartja az azonosítót és a forrásleckében kiosztáshoz vagy próbához kötött feladatnál ütközést jelez. A mentés a művelet saját auditeseményével együtt fut.

1. `POST /api/admin/courses`: `CourseSettingsRequest`; a kurzus piszkozatként jön létre.
2. Tananyaghoz a `/api/admin/curriculum/import/template`, `/preview`, `/commit`
   végpontokat használd, a megfelelő célazonosítóval.
3. Szükség esetén `POST /api/admin/courses/{id}/dictionary-probe`.
4. `PUT /api/admin/courses/{id}/status`: `{"version":0,"status":"PUBLISHED"}`,
   az aktuálisan visszakapott verzióval.

A kurzusbeállítás mezői: `version`, `title`, `languageCode`, `languageName`,
`flagUrl`, `dictionaryEnabled`, `dictionaryLanguageCode`, `dictionaryProbeWord`.
A frissítés, státuszváltás, alapértelmezés és próba verzióellenőrzött.
Publikáláshoz használható aktív témakör/lecke/feladat szükséges; bekapcsolt külső
szótárnál sikeres feloldás is kell. Archivált kurzust a korábbi résztvevők
folytathatnak, letiltott kurzusban új tanulás nem indulhat. Megkezdett dolgozat
befejezése és korábbi eredmények olvasása külön szabályt követ.

Teljes témakör importjának előnézeti kérése:

```json
{
  "level": "FULL_TOPIC",
  "courseId": "00000000-0000-4000-8000-000000000001",
  "topicId": null,
  "lessonId": null,
  "document": {
    "schemaVersion": 1,
    "level": "FULL_TOPIC",
    "items": [
      {
        "topicName": "Gyümölcsök",
        "lessons": [
          {
            "title": "Alapok",
            "language": "it",
            "orderIndex": 1,
            "exercises": [
              {
                "type": "TRANSLATION",
                "difficulty": "EASY",
                "content": {
                  "question": "Fordítsd le: alma",
                  "questionLang": "hu",
                  "answerLang": "it"
                },
                "correctAnswer": { "answer": "mela", "acceptedAnswers": ["la mela"] }
              }
            ]
          }
        ]
      }
    ]
  }
}
```

A célkurzusnak ebben a példában olasz célnyelvűnek kell lennie. `LESSON`
szinthez `topicId`, `EXERCISE` szinthez `lessonId` szükséges; a fájl szintje
egyezzen a kéréssel. A támogatott feladattípusok: `TRANSLATION`,
`MULTIPLE_CHOICE`, `WORD_BANK`, `IMAGE_CHOICE`, `IMAGE_SELECT`, `WORD_MATCHING`.
Fordítási feladathoz legfeljebb 10, a fő megoldástól és egymástól különböző
`acceptedAnswers` adható meg. A lista feladathoz kötött, szerző által
jóváhagyott változatokat tartalmaz; más feladattípusnál nem használható.
Az `IMAGE_CHOICE` egy képhez szöveges válaszokat ad. Az `IMAGE_SELECT` fordított
feladat: szöveges kérdéshez pontosan négy képkártya tartozik. A
`content.imageOptions` elemei `id`, `url` és nem üres `alt` mezőt kapnak;
az azonosítók `"1"`–`"4"`, és a `correctAnswer.answer` a helyes kép
azonosítója. A négy URL-nek különböznie kell, és a frontend által támogatott
helyi vagy HTTPS-képforrásra kell mutatnia. A képleírás a képernyőolvasó számára
is értelmezhetővé teszi a választást; a kérdés ne a kártya sorszámára hivatkozzon.
A `WORD_MATCHING` feladatnál a `correctAnswer.pairs` lista 4–20
`{"word":"apple","meaning":"alma"}` alakú elemet tartalmaz. A két oszlop
feliratainak az adott oszlopon belül egyedinek kell lenniük. A `content` mezőbe
kerül a kérdés és annak nyelvjelölése, például
`{"question":"Párosítsd a szavakat!","questionLang":"hu","answerLang":"hu"}`.
A célnyelv a kurzusból jön. A szerver osztja ki a kártyaazonosítókat és
összekeveri az oszlopokat.

Az alábbi `EXERCISE` szintű csomag egy angol leckébe importálható.

```json
{
  "schemaVersion": 1,
  "level": "EXERCISE",
  "items": [
    {
      "type": "WORD_MATCHING",
      "difficulty": "EASY",
      "content": {
        "question": "Párosítsd az angol szavakat a magyar jelentésükkel!",
        "questionLang": "hu",
        "answerLang": "hu"
      },
      "correctAnswer": {
        "pairs": [
          { "word": "apple", "meaning": "alma" },
          { "word": "pear", "meaning": "körte" },
          { "word": "peach", "meaning": "barack" },
          { "word": "plum", "meaning": "szilva" }
        ]
      }
    }
  ]
}
```

A következő példa a fordított képkiválasztós feladat minimális importformátuma.
Az `/images/...` URL-eket importálás előtt ténylegesen kiszolgált képekre cseréld:

```json
{
  "type": "IMAGE_SELECT",
  "difficulty": "EASY",
  "content": {
    "question": "Melyik képen van alma?",
    "questionLang": "hu",
    "imageOptions": [
      {"id": "1", "url": "/images/apple.png", "alt": "Alma"},
      {"id": "2", "url": "/images/pear.png", "alt": "Körte"},
      {"id": "3", "url": "/images/peach.png", "alt": "Barack"},
      {"id": "4", "url": "/images/plum.png", "alt": "Szilva"}
    ]
  },
  "correctAnswer": {"answer": "1"}
}
```

A commit törzse `{"request": <az-eredeti-keres>, "previewToken": "<token>"}`.
A token 15 perces, adminhoz, célhoz és tartalomhoz kötött; egyszer használható.
Az import hozzáad, nem cseréli le a meglévő tananyagot. Az adat, a bizonylat és
az audit közös tranzakcióban készül. A korábbi közvetlen listás végpontok
kompatibilitásból megmaradtak, de nem ezek adják az előnézetes folyamatot.

## Leckék és osztálytermi dolgozatok

Normál leckénél `POST /api/lessons/{id}/attempts` osztja ki a próbálkozást.
A válasz `attemptId`, `exercises`, nehézség-, kurzus- és időadatokat tartalmaz.
Feladatonként a próbához tartozó `/attempts/{attemptId}/exercises/{exerciseId}/check`
útvonalat használd; a teljes beadás `/api/lessons/{id}/submit`.
A `LessonSubmitRequest` mezői `attemptId`, `timeTakenSeconds`, `answers`.
A `timeTakenSeconds` régi kompatibilitási mező; az eredménybe mentett normál
leckeidőt a szerver a kiosztott próba kezdete és a beadás ideje alapján számolja.
A nyers válaszokat a szerver értékeli, nem kliens által küldött pontszámot.

Normál lecke szópárosításánál az ellenőrzés útvonala
`/api/lessons/{id}/attempts/{attemptId}/exercises/{exerciseId}/match`.
A kérés mezői `revision`, `wordId`, `meaningId`. A szerver a következő
revíziót, a rögzített párokat, az aktív szó hibakeretét és a lezárás állapotát
adja vissza. Elavult revíziónál a már rögzített állapotot adja vissza.
Kihívásban a szópárosítás egyben, a lecke beadásakor kerül kiértékelésre.

Dolgozatnál a folyamat: kiírás → `/{id}/start` → session helyreállítása/mentése
→ sessionhöz kötött ellenőrzés, ha engedélyezett → `sessions/{sessionId}/submit`.
A session `draft` végpontja a `revision`, `queue`, `answers`, `currentIndex`,
`currentAnswer`, `reviewing` mezőket kezeli. A végső beadás `answers` és
kötelező `revision` mezőt vár. Elavult revíziót ne javíts automatikusan a legfrissebbre:
előbb töltsd újra és egyeztesd a szerver állapotát.

Az `ExerciseSubmission` elemei `exerciseId`, `answer`, `isRetry`, `retried`;
a támogatott answer-alakot és méretet az adott feladattípus és szervervalidáció
határozza meg. A dolgozat aktuális határidejét a `/timing` adja, benne a szerver
idejével. Egyéni hosszabbítás a megkezdett sessiont is érintheti. A tanári
értékelés és eredményközlés külön hozzáférési határ: egy feladatellenőrző végpont
nem általános mintamegoldás-lekérdezés.

DTO-k: [request](../backend/src/main/java/com/languageapp/backend/dto/request),
[response](../backend/src/main/java/com/languageapp/backend/dto/response).

## Személyes szótár és dinamikus gyakorlás

`POST /api/vocabulary/cards`, majd frissítéskor `PUT /cards/{id}`:

```json
{
  "courseId": "00000000-0000-4000-8000-000000000001",
  "word": "mela",
  "translation": "alma",
  "version": null
}
```

Létrehozásnál a verzió lehet null, frissítésnél az olvasott verzió szükséges.
A válasz `vocabularyId`, `word`, `translation`, `manuallyAdded`, `personalMeaning`,
`version`, `existing` mezőket tartalmaz. Meglévő normalizált szó visszaadásakor
`existing=true`; ez nem hoz létre duplikált kártyát és nem írja felül a jelentést.
A szó legfeljebb 100, a jelentés legfeljebb 200 karakteres, nem üres szöveg.
Automatikus kártyán a jelentés módosítható; a szó átnevezése és a tanulói törlés
kézzel felvett kártyára korlátozott.

A kézi eredet (`manuallyAdded`) és a személyes jelentés (`personalMeaning`)
külön tulajdonság. Új kártya a már tárolt közös jelentés változatlan elfogadásával
közös jelentésű maradhat; más jelentés személyes. Saját módosítás nem kerül a
közös szótárba. A jelentésjavítás megőrzi az SRS-t; közben megváltozott kártyával
megkezdett dinamikus gyakorlásnál újraindítás válhat szükségessé.

`POST /api/vocabulary/suggest`: `courseId`, `word`, `external`. Cache-találatot
külső kérés nélkül ad; hiánynál `external=false` üres objektumot eredményezhet.
`external=true` esetén a kurzusnak engedélyeznie kell a külső szótárt. Először a saját, azonos kurzushoz tartozó meglévő kártyát keresi (régi, közös cache-hez nem kapcsolt kártyát is), majd a közös tárat. Saját jelentést másik felhasználó vagy kurzus számára nem használ fel. A válasz opcionális `source` mezője `OWN_CARD` vagy `SHARED`; a szó a kurzus idegen nyelvű célszava, nem a magyar jelentés.

`GET /api/vocabulary/limits` visszaadja az élő kártyaszámot, napi felvételeket,
személyes XP-t és visszaállási időt. A jelenlegi accountszintű keretek 1000 élő
kézi kártya, 100 napi felvétel, 50 napi személyes XP; ezek tartósak, minden
kurzusra közösek. Törlés nem téríti vissza a napi felvételi keretet.

Dinamikus kör indítása: `POST /api/vocabulary/practice/start`, `{"courseId":"<uuid>"}`.
A válasz `attemptId` és `exercises`; üres készletnél nincs kiosztott próbálkozás.
A kör legfeljebb tíz esedékes kártyát használ. Négy egyértelműen párosítható
kártyából egy szópárosító feladat készül. Ennek ellenőrzési útvonala
`/api/vocabulary/practice/{attemptId}/exercises/{exerciseId}/match`,
a kérés és a válasz alakja a leckében használt páronkénti ellenőrzéssel egyezik.
A többi feladat ellenőrzése: `/practice/check`, `attemptId`,
`exerciseId`, `answer`. Beadás: `/practice/submit`, `attemptId`, `results`
(`exerciseId`, `answer` elemek) és `timeTakenSeconds`. Utóbbi tájékoztató adat,
nem pontozási bemenet. A szerver a mentett próbából számolja a jutalmat, a
befejezett próbára nem oszt újra XP-t. A személyes jelentésű szó alacsonyabb,
napi keretes XP-t ad; nem a kézi eredet önmagában dönti el a jutalmat. Az új körök eredményének `rewards` mezője az `automaticXp`, `personalXp`, `personalXpToday`, `dailyPersonalXpLimit` értékeket tartalmazza, a kör lezárásakor érvényes adatokkal; a jóváírt összegek az esetleges bónuszt is tartalmazzák. Régi tárolt körnél a bontás hiányozhat (`null`); az eredeti pontszám és egyszeri jóváírás megmarad.

## Adminszótár

A `/api/admin/dictionary` lista, majd `/{id}` részlet közös fordításokat kezel.
Javítás és érvénytelenítés törzse `version`, `translation`, `reason`;
az érvénytelenítésnek nem kell új jelentést megadni. Az indoklás kötelező.
A közös javítás csak a ténylegesen kapcsolt, nem személyes jelentésű kártyákra
terjed ki, változatlan SRS-szinttel és időponttal.

Az érvénytelen közös jelentéshez kötött kártyák gyakorlása javításig felfüggesztett;
az önálló személyes jelentések használhatók maradnak. Új szolgáltatói eredményt a
`/{id}/preview` kér le, de még nem cseréli a jelentést. A `/{id}/accept` törzse
`previewToken`, `reason`; a rövid életű token adminhoz, rekordhoz és verzióhoz kötött.

A `/users/{owner}/cards` célzott támogatási lista. Egy kártya javítása/törlése
`Support` törzzsel (`version`, `translation`, `reason`) történik. A támogatási
javítás a közös kapcsolatról leválasztja a kártyát, de megtartja a személyes
besorolást és SRS-t. Az admin nem adhat meg közvetlenül új SRS-szintet vagy
gyakorlási időt. Az író műveletek auditáltak és külön kéréskvótát használnak.

## További folyamatok

| Terület | Szerződés és fontos határ |
| --- | --- |
| Profil / aktív kurzus | `UserController`; aktívkurzus-váltásnál `expectedRevision` és `intentId` is kell. A profil frissítése nem új bejelentkezés. |
| Barátkérés | `POST /api/friendships/request` törzse `{"targetIdentifier":"<azonosito>"}`; elfogadás/elutasítás a címzett joga. |
| Meghívó | `/api/invitations/preview`, majd `/confirm`; megtekintés nem jelent automatikus csatlakozást. Linkkezelés a megfelelő tulajdonosi ellenőrzéssel. |
| Kitüntetés | `/api/achievements/pending`, majd `/acknowledge`; `awardIds` és `read` mezők. A visszajelzés nyugtázása nem új kitüntetésosztás. |
| Adattörlés | `/api/users/me/deletion/request`, `/preview`, `/confirm`; token és külön megerősítés. Ne váltsd ki egy helyi profilállapot törlésével. |
| Export | `GET /api/users/me/export`; saját adatok explicit vetülete, érzékeny hitelesítési mezők nélkül, méretkorláttal. |
| Értesítések | `/api/notifications/summary`, `/stream`; az SSE streamhez Bearer-header kell, token ne kerüljön URL-be. |
| Actuator | GET liveness/readiness nyilvános egészségpróba; a többi `/actuator/**` adminjogosultságú, a konfiguráció szerint engedélyezett endpointokkal. |

A pontos DTO-kat, kötelező querymezőket és válaszokat a
[végpontjegyzékből](endpoints.md) elérhető controllerforrások adják meg.
Az összes JSON-alak nem következtethető ki egy Java `Object` vagy `Map` típusból;
ilyen esetben az ott meghívott szolgáltatás rekordja/vetülete a mérvadó.

## Felhasználói bejelentések

- `GET /api/reports/contact` – nyilvánosan megjeleníthető kapcsolattartó e-mail-cím, ha konfigurálták.
- `POST /api/reports` – aktív diák vagy tanár ügyet küld be (`category`, `title`, `description`, `emailExpected`); a szerver adja az azonosítót, dátumot és induló állapotot. Felhasználónként két beküldés között legalább 30 másodperc.
- `GET /api/reports`, `GET /api/reports/{id}` – csak a saját ügyek, legújabb előre és kurzoros lapozással.
- `GET /api/admin/reports`, `GET /api/admin/reports/open-count`, `GET /api/admin/reports/{id}` – adminlista állapot-, kategória- és azonosítószűréssel, illetve részletek.
- `PUT /api/admin/reports/{id}` – admin állapot- és igazolt e-mail-beérkezés-váltás (`version`, `status`, `emailReceived`); ütköző verzióra 409, sikeres változás auditesemény.

Az e-mail tárgya `LanguageApp bejelentés [LA-<teljes UUID>]`. A `mailto:` megnyitása nem jelenti a levél elküldését vagy beérkezését. A kapcsolattartó címet a `SUPPORT_CONTACT_EMAIL` üzemeltetési változó állítja be.
