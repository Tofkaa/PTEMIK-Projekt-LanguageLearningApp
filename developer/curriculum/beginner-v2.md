# Kezdő tananyag v2

Mindhárom kurzus 12 témakört, 108 leckét és 3240 feladatot tartalmaz. Egy lecke mindhárom nehézségen tíz feladatot ad. A Bemutatkozás mellett minden témakör öt tematikus és négy ismétlő leckét tartalmaz. A szópárosítók 4, 8, 12, 16 és 20 párból állnak.

A témakörök a bemutatkozást, családot, számokat és időt, napi rutint, otthont, ételt és italt, vásárlást, közlekedést, iskolát és munkát, szabadidőt, egészséget és utazást fedik le.

## Média

A [médiaforráslistán](beginner-v2-media.md) 44 közös kép és 66 nyelvenkénti hangfelvétel szerepel. A képfeladat négy egyértelműen elkülöníthető képet vár. A hangfeladatnál a megadott szöveg egyben az írott alternatíva. A fájlok helyi útvonala `/media/images/beginner-v2/…` és `/media/audio/beginner-v2/…`. Saját kiszolgálás esetén az útvonalnak megfelelő fájlok a `frontend/public/media/` alá kerülhetnek az image építése előtt. Végleges külső eléréseknél a seedben szereplő útvonalakat az első telepítés előtt kell ellenőrizni és rögzíteni.

## Indítás és ellenőrzés

Ha a média már elérhető, az új telepítés **friss adatbázisának** első indítása előtt állítsd az `APP_BOOTSTRAP_SEED_VERSION` értékét `2`-re. Újraindításkor tartsd ezt az értéket. A már seedelt adatbázisban a váltást a bootstrap elutasítja. A meglévő tanulói előzményeket érintő frissítéshez külön, előre kipróbált tartalomátállítás szükséges.

A szerkeszthető szókincsforrás a [négy nyelvi oszlopot tartalmazó fájlban](beginner-v2-vocabulary.txt) van. A repó gyökeréből a `python scripts/build_beginner_seed.py --check` ellenőrzi, hogy a változat és a forráslista egyezik-e a generált állománnyal. Az első telepítés előtti módosításhoz futtasd ugyanezt a parancsot `--check` nélkül. Kiadás után a manifesthez és az erőforrásokhoz új seedverziót használj, mert a bootstrap összeveti az ellenőrzőösszegeket az alkalmazott változattal.
