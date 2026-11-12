# Fejlesztői útmutató

Ez az útmutató a forrásban megvalósított működést írja le. A telepítés és a
környezeti változók a [projekt README-jében](../README.md) szerepelnek.

## Hol érdemes kezdeni?

| Kérdés | Leírás |
| --- | --- |
| Hogyan lehet az API-t használni? | [Hitelesítés, adatformátumok, hibák és folyamatok](api.md) |
| Hogyan importálható hangos feladat? | [Hangforrás, leirat és alternatíva](audio-exercises.md) |
| Hogyan működik a kétfaktoros belépés és a helyreállítás? | [TOTP beállítása és üzemeltetése](totp.md) |
| Mely műveletek auditálhatók, és hogyan ellenőrizhető a napló? | [Auditesemények és export](audit.md), [integritás-ellenőrzés](audit-integrity.md) |
| Melyik végpont mit vár? | [Generált végpontjegyzék](endpoints.md) |
| Hol található egy működés felelőse? | [Felépítés és fejlesztési szabályok](architecture.md) |

Az API-jegyzék minden controllerdeklarációt tartalmaz, de nem helyettesíti a
DTO-k és az üzleti validáció olvasását. A Swagger UI és a `/v3/api-docs` nincs
bevezetve; az útmutatóhoz nincs új runtime-függőség vagy nyilvános dokumentációs
végpont. A Markdown-fájlok a repóval együtt olvashatók.

## A dokumentáció frissítése

Új végpontnál módosítsd az adott controller/DTO szerződését, az API-leírás érintett
folyamatát, majd generáld újra a jegyzéket a projekt gyökeréből:

```powershell
python scripts/generate_api_reference.py
python scripts/generate_api_reference.py --check
git diff --check
```

A generátor kizárólag helyi Java-forrásokat olvas. Nem indít szervert, nem kér
hitelesítési adatot, és nem olvas adatbázist vagy `.env` fájlt. Nem támogatott
útvonal-kifejezésnél hibával megáll; nem hagyja ki csendben a végpontot.

A CI backendjobja is futtatja a `--check` ellenőrzést.

A kézzel írt leírás a generátortól függetlenül karbantartandó, különösen új
jogosultsági szabály, hibaválasz, verziómező vagy több lépéses folyamat esetén.

## Ellenőrzések

A forrás megváltoztatása után a megfelelő ellenőrzést a projekt gyökeréből indítsd:

```powershell
# Java 21 szükséges. Az integrációs kapu saját Docker PostgreSQL-t indít.
python scripts/quality_gate.py unit
python scripts/quality_gate.py integration

# Frontend: a frontend mappából.
npm --prefix frontend run lint
npm --prefix frontend run test -- --run
npm --prefix frontend run build
```

Az egységteszt-kapu az adatbázist igénylő próbákat szándékosan kihagyja. Teljes
backendellenőrzéshez az integrációs kapu szükséges; ez a kihagyásokat és a friss
teszteredmények meglétét is ellenőrzi. Az aktuális tesztosztályok és az izolált
adatbázisok nyilvántartása a [futtatóban](../scripts/quality_gate.py) és a
[database-tests.json](../scripts/database-tests.json) manifestben található. Tesztet ne a valódi alkalmazás-adatbázisra
irányíts.

Dokumentációs vagy kizárólag kommentes módosítás nem igényel alkalmazásaktiválást.
Funkcionális módosításnál a célzott tesztet a változással együtt tartsd, majd a
csomag végén futtasd az érintett rétegek teljes ellenőrzését. Az automatikus
ellenőrzés nem igazol kézi képernyőolvasós vagy valódi OAuth-belépési próbát.

## A repóba szánt és a helyi anyagok

A `developer/` az átadható fejlesztői dokumentáció. A `.gitignore` szerinti
`docs/` és `.quality-reports/` helyi munkajegyzeteket, terveket és ellenőrzési
bizonyítékokat tartalmazhat; ezekre a nyilvános útmutató nem épít.

Ne publikálj `.env` fájlt, titkot, tokent, tanúsítványkulcsot, személyes adatot,
adatbázismentést vagy privát munkadokumentumot. Példákban kizárólag helykitöltő
azonosítót használj. A konténerindítás és az új image aktiválása külön művelet:
egy sikeres build nem jelenti a futó rendszer frissítését.
