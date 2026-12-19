# Kiadási telepítés privát HTTPS proxy mögé

Az alap Compose és a `docker-compose.release.yml` együtt indítja a Linux-konténereket. A publikus HTTPS-t a külső proxy kezeli. A PostgreSQL és a Spring Boot külön Docker-hálózatokon érhetők el, a proxy kizárólag a frontendhez csatlakozik. A kiadási szolgáltatásoknak nincs hostportra kötése.

## Első kiadás és indítás

Friss, önálló PostgreSQL-klaszterhez válassz három külön, egyedi szerepnevet (`DB_USER`, `MIGRATION_DB_USER`, `APP_DB_USER`). Használj kisbetűt, számot és aláhúzást, kezdőbetűvel, legfeljebb 63 karakterrel. A kiadási ellenőrzés elutasítja a fejlesztői mintaneveket. Meglévő adatbázis esetén a fájl átírása önmagában nem nevezi át a szerepeket. A régi, alkalmazás által birtokolt adatbázisra ez az eljárás közvetlenül nem használható. A kiadási bootstrap a klaszter alapértelmezett adatbázisain is korlátozza a kapcsolódást.

Nyilvános megnyitás előtt ellenőrizd a belépésre képes szerepeket és a tulajdonjogokat a privát adatbázisban.

```sql
SELECT rolname, rolsuper, rolcreatedb, rolcreaterole, rolreplication, rolbypassrls
FROM pg_roles WHERE rolcanlogin ORDER BY rolname;
SELECT datname, pg_get_userbyid(datdba) FROM pg_database WHERE datname = current_database();
SELECT schemaname, tableowner, count(*) FROM pg_tables
WHERE schemaname = 'public' GROUP BY schemaname, tableowner;
```

A kiadásban az admin birtokolja az adatbázist, a migrációs fiók a public sémát és a táblákat. A backend olvashatja a Flyway előzményeit, az alkalmazástáblákon SELECT, INSERT, UPDATE és DELETE joga van. A fejlesztői indítás változatlan. A naplóba ne kerüljön teljes Compose-konfiguráció vagy környezeti változólista. [Hozzáférések és helyreállítás](release-access.md)

Docker Compose 2.24.4 vagy újabb szükséges. Hozz létre külön `.env.release` fájlt a gyökér `.env.example` alapján. A projekt nevét tartsd állandóan, mert a PostgreSQL-volume ehhez a névhez tartozik. [Compose-fájlok összevonása](https://docs.docker.com/reference/compose-file/merge/)

- `FRONTEND_URL` legyen a tényleges publikus HTTPS-origin, záró perjel nélkül. A kiadási Compose ebből állítja be az e-mailes linkek és az OAuth-visszahívások eredetét.
- `RELEASE_INGRESS_NETWORK` legyen az előre létrehozott, dedikált Docker bridge hálózat neve. Ha a proxy telepítője még nem hozta létre, a `docker network create <hálózatnév>` paranccsal hozd létre. Ehhez csatlakozzon az azonnali proxy és a frontend.
- `RELEASE_TRUSTED_PROXY_ADDRESS` legyen a proxy stabil IP-címe ezen a hálózaton. A proxy a bejövő `X-Forwarded-For` értéket írja felül, vagy utolsó címként adja hozzá az általa ellenőrzött klienscímet. Köztes proxy esetén a publikus proxy és a közvetlen proxy közötti bizalmat is konfigurálni kell.
- A `DB_PASSWORD`, `MIGRATION_DB_PASSWORD` és `APP_DB_PASSWORD` három külön, legalább 32 karakteres véletlen jelszó. A `JWT_SECRET` értékéhez 64, a `MAIL_OUTBOX_KEY` és az `APP_TOTP_KEY` értékéhez külön-külön 32 véletlen bájtot kódolj Base64 formátumban. Az outbox és a TOTP kulcsait a mentéstől elkülönítve is őrizd meg. Linuxon a konfiguráció csak a telepítő fióknak legyen olvasható (`chmod 600 .env.release`). A shell azonos nevű változói felülírhatják az env fájlt.
- Friss éles volume-on **az első indítás előtt** állítsd be az `APP_BOOTSTRAP_SEED_VERSION=2` értéket. Tartsd meg újraindításkor is. A korábban v1-gyel feltöltött adatbázis átállítása külön tartalommigrációt igényel.
- Töltsd ki az SMTP, Google és Discord OAuth, Cloudinary és Google Translate éles hozzáféréseit. Az `SMTP_FROM_ADDRESS` a hitelesített feladói cím, az SMTP-hez STARTTLS szükséges. A `VITE_` változók a böngészőbe kerülnek.

A külső proxy irányítsa a HTTP-kéréseket HTTPS-re, őrizze meg a publikus hostot, és HTTPS-ről továbbítson a kiadási `languageapp-release-frontend:80` címre. Ettől eltérő Compose projektnév esetén az alias `<projektnév>-frontend`. A belső Nginx az azonnali proxy IP-címét ellenőrzi. Az API-, belépési és SSE-útvonalakat hagyd ki az edge cache-ből, az SSE-válaszok pufferelését kapcsold ki. A HSTS a publikus proxyn állítható be a működő HTTPS ellenőrzése után.

Az ellenőrző script a v2-es kiadáshoz készült. A hiányzó vagy hibás mezők nevét írja ki. A szolgáltatói belépéseket a védett telepítésen próbáld ki. A következő parancsokat a repó gyökeréből, hibánál megállva futtasd.

```sh
set -e
python3 scripts/check_release.py
docker compose -p languageapp-release --env-file .env.release -f docker-compose.yml -f docker-compose.release.yml config --quiet
docker compose -p languageapp-release --env-file .env.release -f docker-compose.yml -f docker-compose.release.yml build
docker compose -p languageapp-release --env-file .env.release -f docker-compose.yml -f docker-compose.release.yml up -d --no-build --wait --wait-timeout 180
docker compose -p languageapp-release --env-file .env.release -f docker-compose.yml -f docker-compose.release.yml ps -a
docker compose -p languageapp-release --env-file .env.release -f docker-compose.yml -f docker-compose.release.yml \
  exec -T db sh -c 'psql -X -U "$POSTGRES_USER" -d "$POSTGRES_DB"' < database/verify-release.sql
```

Az előkészítés után a `migrate` egyszer lefuttatja a Flyway-t a backend képfájljával. A webalkalmazás csak sikeres migráció után indul, és ellenőrzi a jogosultságokat, az előzményeket és a sémát. Frissítéskor a backenddel együtt alkosd újra a frontendet, hogy az Nginx feloldja az új upstream címet. A böngészőből ellenőrizd a bejelentkezést, egy teljes leckét, a szótárat és az értesítéseket. A két OAuth-szolgáltatónál a callback a publikus origin alatt a `/login/oauth2/code/google`, illetve a `/login/oauth2/code/discord`.

A 12 témás angol, német és spanyol kezdő tananyaghoz kövesd a [v2 seed útmutatóját](curriculum/beginner-v2.md). A seed verzióját az első indítás előtt válaszd ki. A v2-höz szükséges kép- és hangfájlok útvonalát és tartalmát külön lista rögzíti.

## Első admin és audit

Az első indítás után ellenőrizd a három aktív kurzust, a 36 témát, a 324 leckét, a 9720 feladatot, a 18 kitüntetést és az üres felhasználói táblát. A kezdő tananyagot a seed már betöltötte.

Védett környezetben regisztrálj saját üzemeltetői fiókot, igazold az e-mail-címét, majd jelentkezz ki. Az adatbázisban ellenőrizd együtt a címet és a pontos UUID-t. Az alábbi Bash-parancsban cseréld ki a mintát erre az UUID-ra. A művelet kizárólag az első admin kijelölésére szolgál. Az aktív, igazolt tanuló szerepkörét módosítja, érvényteleníti a korábbi munkameneteket és a megbízható eszközöket. Meglévő admin esetén leáll.

```sh
admin_id='<ellenőrzött UUID>'
docker compose -p languageapp-release --env-file .env.release -f docker-compose.yml -f docker-compose.release.yml \
  exec -T db sh -c 'exec psql -X -U "$POSTGRES_USER" -d "$POSTGRES_DB" -v user_id="$1"' admin "$admin_id" \
  < database/first-admin.sql
```

Rögzítsd az üzemeltetési naplóban az időpontot, a végrehajtót és az érintett UUID-t. Jelentkezz be újra, kapcsold be a 2FA-t, mentsd el a helyreállító kódokat, és ellenőrizd az adminfelületet.

Az `APP_AUDIT_EXPORT_USER_IDS` csak azoknak az adminoknak az UUID-ját tartalmazza, akiknek exportjog kell. Üres listánál az export kikapcsolva marad. A naplók megőrzését és archiválását a telepítésnél külön kell meghatározni. [Auditbeállítások](audit.md)

## Mentés és visszaállítás

A kiadás előtt és rendszeresen készíts egyedi formátumú `pg_dump -Fc` mentést a bootstrap adatbázis-adminnal. Tárold titkosítva, a szervertől független helyen. A levélsor és a 2FA visszaállításához szükséges kulcsokat elkülönítve őrizd meg.

A következő példa egy előre csatolt, titkosított külső tárhelyet feltételez. A script a fájlt a tartalomjegyzék ellenőrzése után teszi véglegessé. A dump titkosítását a tárhely biztosítja. A visszatöltési próba megbízható saját mentésből új `languageapp_restore_…` adatbázist készít ugyanabban a klaszterben. Ellenőrzés után távolítsd el az így létrejött érzékeny másolatot a kiírt pontos név alapján.

```sh
python3 scripts/release_backup.py backup /mnt/languageapp-backup
python3 scripts/release_backup.py restore-check '/mnt/languageapp-backup/<mentés>.dump'
```

Példa napi ütemezéshez Linuxon, a telepítés könyvtárának és a csatolási pontnak a véglegesítése után. A cron felhasználó kapjon hibajelzést sikertelen mentésről. Állíts be megőrzési időt a tárhelyen.

```cron
15 2 * * * cd /srv/languageapp && mountpoint -q /mnt/languageapp-backup && /usr/bin/python3 scripts/release_backup.py backup /mnt/languageapp-backup || echo 'LanguageApp backup failed' >&2
```

A tényleges visszaállításhoz friss, elkülönített klaszteren először csak a db és db-bootstrap induljon. Az üres adatbázisba az adminnal, a migrációs szerep nevében töltsd vissza a saját, megbízható dumpot (`pg_restore --no-owner --no-acl --role=<migrációs_szerep> --single-transaction --exit-on-error`). Ezután a migrate osztja ki újra a táblajogokat. Futtasd a fenti ellenőrzéseket, ellenőrizd a tananyagot és a belépést, mielőtt a publikus forgalmat átirányítod. Régebbi image-re váltás előtt ellenőrizd, hogy az kompatibilis-e az adatbázis sémájával.
