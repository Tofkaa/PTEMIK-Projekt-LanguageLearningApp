# Felépítés és fejlesztési szabályok

## Rétegek és belépési pontok

```text
React oldal / komponens
    → frontend/src/services (HTTP, session, kurzusscope)
    → Spring Security filterek
    → controller (HTTP és DTO)
    → service / store (üzleti szabály, tranzakció, zárolás)
    → repository / JdbcTemplate
    → PostgreSQL
```

A controllerben lévő szerepkör-ellenőrzés csak az egyik hozzáférési határ.
A szolgáltatás ellenőrzi például a tulajdonost, az elfogadott osztálytagságot,
a próbálkozás állapotát és a kurzushoz való hozzáférést is.

| Terület | Elsődleges forrás |
| --- | --- |
| HTTP-auth, CORS, method security | [SecurityConfiguration](../backend/src/main/java/com/languageapp/backend/security/SecurityConfiguration.java) |
| Böngészős cookie-műveletek eredete | [BrowserOriginFilter](../backend/src/main/java/com/languageapp/backend/security/BrowserOriginFilter.java) |
| Ellenőrzött e-mail és kvóták | [AccountVerificationFilter](../backend/src/main/java/com/languageapp/backend/security/AccountVerificationFilter.java), [RequestOperation](../backend/src/main/java/com/languageapp/backend/security/RequestOperation.java) |
| Kurzuséletciklus | [CourseAccess](../backend/src/main/java/com/languageapp/backend/service/CourseAccess.java), [CourseAdminService](../backend/src/main/java/com/languageapp/backend/service/CourseAdminService.java), [CourseAdminStore](../backend/src/main/java/com/languageapp/backend/service/CourseAdminStore.java) |
| Előnézetes import | [CurriculumImportService](../backend/src/main/java/com/languageapp/backend/service/CurriculumImportService.java), [CurriculumRules](../backend/src/main/java/com/languageapp/backend/validation/CurriculumRules.java) |
| Lecke kiosztása és értékelése | [LessonService](../backend/src/main/java/com/languageapp/backend/service/LessonService.java), [EvaluationService](../backend/src/main/java/com/languageapp/backend/service/EvaluationService.java) |
| Dolgozat és időzítés | [AssignmentService](../backend/src/main/java/com/languageapp/backend/service/AssignmentService.java), [AssignmentTiming](../backend/src/main/java/com/languageapp/backend/service/AssignmentTiming.java) |
| Szótári feloldás és tárolás | [SharedDictionaryService](../backend/src/main/java/com/languageapp/backend/service/SharedDictionaryService.java), [SharedDictionaryStore](../backend/src/main/java/com/languageapp/backend/service/SharedDictionaryStore.java), [VocabularyLookupStore](../backend/src/main/java/com/languageapp/backend/service/VocabularyLookupStore.java) |
| Személyes kártyák és tartós keretek | [PersonalVocabularyService](../backend/src/main/java/com/languageapp/backend/service/PersonalVocabularyService.java), [VocabularyBudgets](../backend/src/main/java/com/languageapp/backend/service/VocabularyBudgets.java) |
| SRS és dinamikus gyakorlás | [VocabularyService](../backend/src/main/java/com/languageapp/backend/service/VocabularyService.java), [DynamicPracticeService](../backend/src/main/java/com/languageapp/backend/service/DynamicPracticeService.java) |
| Adminszótár és támogatás | [AdminDictionaryService](../backend/src/main/java/com/languageapp/backend/service/AdminDictionaryService.java), [AdminDictionaryStore](../backend/src/main/java/com/languageapp/backend/service/AdminDictionaryStore.java) |
| Személyes export és törlés | [PersonalDataLifecycle](../backend/src/main/java/com/languageapp/backend/service/PersonalDataLifecycle.java) |
| Kurzoros listák | [ListReadService](../backend/src/main/java/com/languageapp/backend/service/ListReadService.java), [ListQuery](../backend/src/main/java/com/languageapp/backend/dto/request/ListQuery.java) |

## Tranzakciók és külső hívások

A külső fordítószolgáltatóra várás ne tartson adatbázis-kapcsolatot vagy nyitott
tranzakciót. A szótár- és kurzusadmin-koordinátor `Propagation.NEVER` határa
szándékos: rövid store-tranzakciók olvassák/írják az állapotot a HTTP-hívás előtt
és után. A mentéskor a verziót, lease-t vagy aktuális kurzusállapotot újra kell
ellenőrizni; egy korábbi sikeres próba nem jogosít fel elavult adat felülírására.

Az összetartozó adatváltoztatás és audit azonos tranzakcióhoz tartozzon.
Az előnézetes importnál az egyszeri felhasználást jelző bizonylat is ebben a
tranzakcióban készül. A kompatibilitási importok közös belépési pontja az
[AdminImportService](../backend/src/main/java/com/languageapp/backend/service/AdminImportService.java).
Ezeket a tranzakciós határokat ne helyezd át a controllerbe.

A közös fordítások terítése közvetlen JDBC-frissítés is lehet. JPA-entitáson
végzett ellenőrzés vagy életciklusesemény önmagában nem bizonyítja a tömeges
SQL-módosítások lefedését. A meglévő audit célzott eseménynapló; általános
entitásverziózás nincs megvalósítva.

## Kurzus és nyelv

A `courseId` UUID az üzleti azonosság; a nyelvi kód nem helyettesíti.
Azonos nyelvű kurzusokhoz külön haladás és SRS tartozhat, miközben a közös
szótár kulcsa a nyelvpár és a normalizált szó. A magyar felület és a magyar →
idegen nyelvű tananyag külön fogalom. Az első támogatott tartalmi kör latin betűs;
ebből nem következik teljes támogatás más írásrendszerekre.

Új kurzus kódmódosítás nélkül kezelhető a meglévő feladattípusokkal és érvényes
importformátummal. Új feladattípus viszont szervervalidációt, értékelést,
megjelenítőt, akadálymentes alternatívát és teszteket is igényel.

## Próbálkozások, idő és jutalmazás

A szerver által kiosztott feladatokat és próbálkozásazonosítókat használd.
Pontszám, helyesség és XP nem fogadható el kliensállításként. A leckepróba
feladatpillanatképe és a dolgozat feladatazonosító-/sorrendkiosztása eltérő
garanciát ad; ne tekintsd őket mindenben azonos történeti másolatnak.

A dolgozat szerveroldali piszkozata revíziózott. A kliens mentést és végső
beadást sorosít; 409 esetén az elavult tab nem írhatja felül az elfogadott
állapotot. Az időzítést a szerver órája határozza meg, a böngészőben futó
visszaszámlálás megjelenítés. A folyamatban lévő próbálkozás egyéni időkeretét
a tanár hosszabbíthatja, de nem rövidítheti.

Az időpillanatok UTC-alapúak. Az API `Instant` értékei ISO 8601 szerint `Z` vagy
kifejezett offset formában érkezzenek. A napi sajátkártya-/XP-keret UTC-napot
használ; a streak Budapest szerinti naptári naphoz kötött. Ne cseréld fel őket.

## Frontend: aszinkron állapotok

| Határ | Miért szükséges? |
| --- | --- |
| [authSession](../frontend/src/services/authSession.js) epoch | Korábbi belépés/frissítés válasza nem írhatja felül egy új fiók munkamenetét. A cookie-módosító műveletek sorosak. |
| [API-kliens](../frontend/src/services/api.jsx) | Közös Bearer-header, egyetlen párhuzamos refresh, korlátozott kérésismétlés és hibajelzés. |
| [useScopedData](../frontend/src/hooks/useScopedData.js) | Kurzus-/fiókváltáskor az előző scope adata azonnal rejtett, késői válasz nem kerülhet az új nézetbe. |
| [useCursorList](../frontend/src/hooks/useCursorList.js) | Kurzor, keresés, lapváltás és fókusz együtt kezelve; helyi keresés csak bizonyítottan teljes első találathalmazból. |
| [useAssignmentDraft](../frontend/src/hooks/useAssignmentDraft.js) | Revíziós piszkozatmentés, soros írások, konfliktus utáni leállás. |
| [WordBankExercise](../frontend/src/components/exercises/WordBankExercise.jsx) | Szóazonosítók, sorrend és alternatív beviteli módok közös állapota; ne a szöveg legyen az egyetlen elemkulcs. |

Az `AbortController` mellett a késői válasz elfogadását is ellenőrizni kell.
Egy már lezárult hálózati kérés megszakítása nem vonja vissza annak callbackjét.
Mutáció után a megfelelő scope adatait frissítsd; ne jelentkeztesd be újra a
felhasználót pusztán a profil újratöltéséhez.

## Kód olvashatósága és commitok

Új kódnál külön sorba kerüljenek a logikai lépések, az elágazások és a több
mezős adatszerkezetek. A komment a nem nyilvánvaló szabályt vagy invariánst
magyarázza; ne ismételje meg a következő utasítást. A hosszabb függvényekben a
validáció, az állapotváltozás és a válasz összeállítása legyen követhető.

Általános formázást külön, működési változtatástól mentes commitban végezz,
amikor a funkcionális csomagok már elkülönültek. Ne takard el formázási diffel
egy hibajavítás lényegét. A funkció, migráció és kapcsolódó teszt együtt kerüljön
commitba; a köztes commitoknak is fordulniuk és ellenőrizhetőnek kell lenniük.
