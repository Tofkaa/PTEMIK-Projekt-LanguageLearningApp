# Jutalompontok és profilbolt

A jutalompont a profilbolt költőegysége. Az XP a meglévő tanulási haladást és a ranglistát kezeli.

## Tanulási jóváírás

A lecke és a dinamikus Szótár HUB leadása a tanuló meglévő adatbáziszárával együtt fut. A fizethető források egyedi kulcsa a fiók, a jutalom típusa és a forrás azonosítója. A napi jutalomnál a forrás a budapesti naptári nap. Az egyszeri jutalomnál ez a lecke vagy a kurzus azonosítója, illetve a mérföldkő kódja. A jóváírás és a tanulás mentése ugyanabban a tranzakcióban történik. A kezdeti pontértékek a V15 által létrehozott `reward_economy` táblában vannak.

A HUB szabálya a jelenleg publikált, aktív tananyaghoz kötött kártyát fogad el. A jelentés igazolása lehet feladatban megadott szópár, nyelvi jelölésekkel ellátott kétnyelvű súgó vagy az adminisztrátor által jóváhagyott, az aktuális közös fordításverzióhoz kötött jelentés. Utóbbi esetben a szó a kurzus valamelyik aktív feladatának célnyelvi anyagában is szerepel. Az önmagában szótárszolgáltatótól kapott fordítás nem jóváhagyás. A tartós azonosító a nyelv és a normalizált tananyagi szó. Egy szó így több kurzusban vagy újrafelvett kártyán is ugyanaz marad. A pontot érő következő ismétlés legkorábbi idejét a szerver ezen az azonosítón őrzi meg.

A kihívás és az osztálytermi leadás közvetlen pontértéke nulla. A kihívás nehézségi teljesítése a meglévő mastery-be beszámíthat. A mastery-jutalmat sikeres önálló próbálkozás válthatja ki. Az önálló lecke-, kurzus- és achievement-mérföldkövekhez külön ellenőrzött előzmény tartozik. A meglévő achievementek és a napi streak kijelzése a saját szabályaikat követik.

## Kitüntetések RP-bónusza

A megszerzett kitüntetés külön, egyszeri RP-bónuszt ad. A jóváírás a kitüntetés mentésével egy tranzakcióban történik, és fiók plusz kitüntetés-azonosító alapján egyedi. A már kiosztott kitüntetésekhez nincs visszamenőleges jóváírás. A profil lekérése során a régi mastery-eredményekből pótolt jelvények állapotát a régi szabály kezeli, ez a lekérés nem ír pontot az egyenleghez.

| Kitüntetés | RP |
| --- | ---: |
| Első lépések | 5 |
| Szorgalmas Diák I. / Tudás Szivacsa II. / Nyelvmester III. | 10 / 25 / 40 |
| Tökéletes Teszt | 10 |
| Tapasztalat Gyűjtő I. / Haladó Kalandor II. / Legenda III. | 10 / 20 / 40 |
| Közösségi Motor / Kihívó | 5 / 5 |
| Hetes Széria | 10 |
| Szófaló I. / Poliglott II. / Élő Szótár III. | 5 / 15 / 25 |
| Tökéletes Memória | 30 |
| Sokoldalú tanuló / Témakör mestere / Mesterek útján | 10 / 15 / 20 |

A bónusz a kitüntetés meglévő feltételei szerint jár és hozzáadódik a többi RP-jutalomhoz. Például a Hetes Széria az általános streakhez ad egyszeri 10 RP-t, a hét jogosult tanulási nap külön mérföldköve 20 RP-t ér. A párbaj teljesítésének közvetlen jutalma továbbra is 0 RP, az ott megszerzett kitüntetés bónuszt adhat. Az újonnan felvett kitüntetések pontértékét a szerver a feltétel típusa és a küszöb alapján számítja.

A navbar a bejelentkezett fiók egyenlegét a profiladatból és az értesítési összesítőből tölti. A link a Profilboltot nyitja meg, a témaváltó csukott állapotban ikont mutat, a gomb felolvasható neve a kiválasztott témát is tartalmazza.

## V15 és aktiválás

A migráció az igazolható korábbi önálló eredményeket, a már elért lecke-mastery-t és a jogosult, már elsajátított szavakat rögzíti a küszöbök számításához. Az igazolható önálló eredmény sikeres, nem kihívásként és nem dolgozatként jelölt kurzuseredmény. A régi mastery pillanatfelvételében szereplő leckék ismétlése nem ad mastery-pontot. A régi tanulási napokra nem keletkezik jóváírás. A migráció a meglévő felhasználókat és XP-jüket nem módosítja. Minden egyenleg 0-ról indul, a pontot adó napok az aktiválástól gyűlnek.

A kiadás előtt álljon le a korábbi backend, hogy a V15 pillanatfelvétele és az új jóváírások között ne érkezzen olyan beadás, amelyet a régi backend dolgoz fel. Az új szerver indulása előtt a Flyway lefuttatja a migrációt.

## Árak és kínálat

| Típus | Induló elemek és árak |
| --- | --- |
| Avatarkeret | Kék kör 30 RP, Levélkoszorú 90 RP, Csillagkép 180 RP |
| Profilháttér | Mélykék 35 RP, Zsályazöld 50 RP, Papírtextúra 75 RP, Lágy hullámok 120 RP, Csillagos ég 220 RP |
| Feloldás | Bemutatkozás 60 RP |

A 30 RP-s első dísz három gyakorlónap vagy két, új leckével teljesített nap után érhető el. A gyűjtemény összesen 860 RP. Aki csak a napi jutalmat és a 7/30 napos mérföldköveket szerzi, 78 egymást követő napon éri el ezt az összeget. A lecke-, mastery-, kurzus- és a többi mérföldkőjutalom rövidíti ezt az időt. Az árakat az admin a használati tapasztalatok alapján módosíthatja.

Az adminpanel megjelenése két ellenőrzött hexadecimális színre és az elem típusához támogatott mintákra épül. Új színváltozatok és a meglévő minták kombinációi kiadás nélkül felvehetők. Új mintákhoz a komponensstílus bővítése szükséges. A felfüggesztés az új vásárlásokat érinti. Az ár vagy állapot kiszolgálóoldali módosítása és a vásárlás ugyanazt a katalógussort zárolja. A vásárló az általa jóváhagyott áron fizethet. Eltérésnél a válasz tartalmazza az új árat, a vásárlás új megerősítést igényel.

A privát állapotot a `/api/rewards/shop` adja ki a bejelentkezett tulajdonosnak. A saját és más felhasználói profil válasza a megjelenítéshez szükséges mezőket használja, a bemutatkozás láthatóságát a szerver szűri. A listák a látható avatárok keretét legfeljebb 100 azonosítós kötegben kérik le. A katalógus adminműveletei az [Auditesemények](audit.md) nézetben a `REWARD_ITEM` objektumtípusra szűrhetők.
