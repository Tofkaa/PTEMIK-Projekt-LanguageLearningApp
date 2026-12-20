# Auditesemények

Az Adminisztrációs Központ **Auditesemények** nézete a V11 migráció után keletkező eseményeket jeleníti meg. A **Rendszernapló** a korábbi adminisztrációs bejegyzéseket is megőrzi.

| Terület | Műveletek | Rögzített állapot |
| --- | --- | --- |
| Fiók és jogosultság | Regisztráció, e-mail-megerősítés és -csere, fióktörlés, szerepkör- és státuszváltás | Fiókazonosító, szerepkör, aktív és megerősített állapot a művelet szerint |
| Hitelesítés | Jelszócsere és -visszaállítás, bejelentkezés, kijelentkezés, OAuth-kapcsolás, TOTP és eszközkezelés | Hitelesítési mód, eredmény, szolgáltató vagy engedélyezési állapot. Elutasított bejelentkezésnél azonosítatlan szereplő is lehetséges. |
| Kurzus és tananyag | Kurzus létrehozása, módosítása, állapot- és alapértelmezettváltás, CMS-importok és státuszváltások | Kurzusbeállítások, importált témakörök, leckék és feladatok kiválasztott tartalmi mezői, korábbi és új státusz |
| Dolgozat | Létrehozás és archiválás, egyéni időbeállítás, értékelés publikálása, határidős automatikus lezárás | Beállítások, időkeret, korábbi és új pontszám és értékelési verzió. A pontszám módosításához strukturált indok szükséges. |
| Adminisztratív szótár | Közös fordítás javítása és érvénytelenítése, személyes kártya adminisztratív javítása és törlése | Közös fordításnál jelentés és verzió. Személyes kártyánál a változás technikai adatai. |
| Profilbolt | Katalóguselem létrehozása, szerkesztése, felfüggesztése és visszaállítása | Elem azonosítója, konfiguráció, korábbi és új ár és állapot, beleértve a bemutatkozás feloldási árát. |
| Export | Sikeres auditexport | Exportáló, alkalmazott szűrők, találatszám |

Az import létrehozási állapotot rögzít. A meglévő tananyag státuszváltásánál az előző és az új státusz jelenik meg. A V11 előtti tartalomhoz nincs visszamenőleg létrehozott verzió. A tartalom visszaállítása külön funkció.

A sikeres üzleti változás és a hozzá tartozó auditesemény ugyanabban az adatbázis-tranzakcióban mentődik. Az elutasított bejelentkezéseket külön tranzakció rögzíti. Auditírási hibánál az alkalmazás hibaszintű üzenetet küld, és növeli az `app.audit.write.failures` számlálót. A számláló növekedésekor a mintavevő aktiválja az `AUDIT_WRITE_FAILURE` jelzést, amelyre és az ellenőrzőpont hibájára az üzemeltető állíthat be külső riasztást.

## Hozzáférés és átadás

Az auditeseményeket aktív, megerősített adminisztrátor olvashatja. Az alkalmazás auditfelülete és API-ja csak olvasást és exportot kínál. Az exporthoz az adminisztrátor fiókazonosítóját az `APP_AUDIT_EXPORT_USER_IDS` vesszővel elválasztott listájára is fel kell venni. Üres listával az export inaktív.

Az `/api/admin/audit/events` kurzorral lapozható. A `from` és `until` UTC-időpont mellett `actorId`, `actorSystem`, `action`, `objectType` és `objectId` szűrhető. A teljes eseményt az `/api/admin/audit/events/{id}` adja. A műveletkód, az objektumtípus és a rendszerfolyamat kis- és nagybetűtől függetlenül részletre is kereshető. Az azonosítóhoz teljes UUID szükséges. Az export a `POST /api/admin/audit/export` útvonalon ugyanazokat a szűrőket fogadja.

Az export előtt alkalmazd az időszakot és a vizsgálathoz szükséges szűrőket. A felső időhatár kizáró. Egy export legfeljebb 500 eseményt és 8 MiB eseményadatot tartalmazhat. Nagyobb tartományt oszd kisebb, egymást nem átfedő időszakokra. Az eredmény verziózott JSON. Átadás előtt ellenőrizd az időszakot, a címzett jogosultságát és azt, hogy a csomag tartalma szükséges-e a vizsgálathoz. Az alkalmazás az állományt az exportáló adminisztrátor böngészőjében adja át.

## Megőrzés, fióktörlés és mentés

Az új auditmezők technikai azonosítókat, kiválasztott üzleti mezőket és strukturált indokokat tárolnak. A kód hitelesítési titkokat, tokeneket, tanulói válaszokat és tanári szöveges visszajelzéseket kihagy a vetületekből. A meglévő szabad szöveges helyreállítási és szótárindokok a régi naplóban kezelhetők. Éles oktatási tartalomba és indoklásba csak a művelethez szükséges adat kerüljön.

Fióktörléskor a meglévő adateltávolítás és naplórészlet-tisztítás lefut. Az új eseményekben megőrzött fiókazonosító álnevesített adatként kezelendő. A sajátadat-export az érintett események alapadatait tartalmazza. A műveleti részletekhez az adminisztrátori hozzáférési szabályok tartoznak.

Az induló megőrzési javaslat 365 nap az eseménytől számítva. Éles használat előtt az üzemeltető rögzíti a napló, a mentések és az átadott exportok konkrét megőrzési idejét, továbbá a hozzáférő szerepköröket. Az alkalmazásban nincs automatikus törlési feladat. Az időszaki eltávolítást külön ellenőrzött üzemeltetési műveletként kell bevezetni. A jelenlegi ellenőrzőpont a teljes lefedett előtaghoz kötődik, ezért eltávolítás előtt ellenőrizni kell a mentést és a meglévő ellenőrzőpontot, az eltávolítás után pedig dokumentált új ellenőrzőpontot kell kezdeni.

Az adatbázismentésnek az audittáblát és az identitásszekvenciát is tartalmaznia kell. Az ellenőrzőpontokat külön kezelt tárhelyen őrizd. Visszaállítási próbán ellenőrizd az eseményeket és az adott mentéshez tartozó külső ellenőrzőpontot. A parancsok és a bizalmi határ leírása az [integritás-ellenőrzés üzemeltetési útmutatójában](audit-integrity.md) található.

## Telepítés

1. Készíts teljes mentést, próbáld ki a V11 migrációt elkülönített visszaállításon, és ellenőrizd a meglévő adatok megőrzését. A migráció előtt állítsd le a régi backendpéldányokat. A V10-es backend visszaindításához a migráció előtti adatbázisállapot szükséges.
2. Telepítésenként jelöld ki az exportálásra jogosult adminokat, és állítsd be a fiókazonosítóikat a helyi konfigurációban. Próbáld ki az exportot kijelölt és exportjog nélküli adminnal.
3. Hozd létre az első ellenőrzőpontot a független tárhelyen. Állítsd be a napi ellenőrzőpontot az előző ellenőrzésével, és próbáld ki a hibajelzést a kijelölt üzemeltetővel.
4. Rögzítsd az események, mentések és átadott exportok megőrzési idejét. Az első időszaki törlés előtt próbáld ki az archiválást, az archívum visszaállítását és az új ellenőrzőpont indítását elkülönített adatokkal.

## Ellenőrzés

- A `DynamicCourseWorkflowPersistenceTest` az import és napló közös visszagörgetését, a szótár régi és új értékeit, a tananyagmezők vetületét, az auditszűrőket, az esemény részleteit és az exportjogot vizsgálja.
- Az `AdminServiceTest`, a `TotpPersistenceTest` és a `TeacherGradingTest` ellenőrzi az érzékeny műveletek indoklását és a kritikus eseményadatokat.
- Az `AuditEvents.test.jsx` ellenőrzi a szűrés, a változások megtekintése és a jogosultsághoz kötött letöltés útvonalát.
- Az integritási próba elkülönített PostgreSQL-ben ellenőrzi a módosítás, a törlés és a korábbi sorszámú beszúrás észlelését, továbbá a szabályos hozzáfűzés elfogadását.
