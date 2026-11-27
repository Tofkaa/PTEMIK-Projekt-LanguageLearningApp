# Kiadási telepítés privát HTTPS proxy mögé

Az alap Compose és a `docker-compose.release.yml` együtt indítja a Linux-konténereket. A publikus HTTPS-t a külső proxy kezeli. A PostgreSQL és a Spring Boot külön Docker-hálózatokon érhetők el, a proxy kizárólag a frontendhez csatlakozik. A kiadási szolgáltatásoknak nincs hostportra kötése.

## Indítás

Docker Compose 2.24.4 vagy újabb szükséges. Hozz létre külön `.env.release` fájlt a gyökér `.env.example` alapján. A projekt nevét tartsd állandóan, mert a PostgreSQL-volume ehhez a névhez tartozik. [Compose-fájlok összevonása](https://docs.docker.com/reference/compose-file/merge/)

- `FRONTEND_URL` legyen a tényleges publikus HTTPS-origin, záró perjel nélkül. A kiadási Compose ebből állítja be az e-mailes linkek és az OAuth-visszahívások eredetét.
- `RELEASE_INGRESS_NETWORK` legyen az előre létrehozott, dedikált Docker bridge hálózat neve. Ha a proxy telepítője még nem hozta létre, a `docker network create <hálózatnév>` paranccsal hozd létre. Ehhez csatlakozzon az azonnali proxy és a frontend.
- `RELEASE_TRUSTED_PROXY_ADDRESS` legyen a proxy stabil IP-címe ezen a hálózaton. A proxy a bejövő `X-Forwarded-For` értéket írja felül, vagy utolsó címként adja hozzá az általa ellenőrzött klienscímet. Köztes proxy esetén a publikus proxy és a közvetlen proxy közötti bizalmat is konfigurálni kell.
- Állíts be új, egymástól független adatbázisjelszavakat és kulcsokat, valamint az SMTP, Google és Discord OAuth, Cloudinary és Google Translate éles hozzáféréseit. Az `SMTP_FROM_ADDRESS` a hitelesített feladói cím, az SMTP-hez STARTTLS szükséges. A `VITE_` változók a böngészőbe kerülnek.

A külső proxy irányítsa a HTTP-kéréseket HTTPS-re, őrizze meg a publikus hostot, és HTTPS-ről továbbítson a kiadási `languageapp-release-frontend:80` címre. Ettől eltérő Compose projektnév esetén az alias `<projektnév>-frontend`. A belső Nginx az azonnali proxy IP-címét ellenőrzi. Az API-, belépési és SSE-útvonalakat hagyd ki az edge cache-ből, az SSE-válaszok pufferelését kapcsold ki. A HSTS a publikus proxyn állítható be a működő HTTPS ellenőrzése után.

```sh
docker compose -p languageapp-release --env-file .env.release -f docker-compose.yml -f docker-compose.release.yml config --quiet
docker compose -p languageapp-release --env-file .env.release -f docker-compose.yml -f docker-compose.release.yml build
docker compose -p languageapp-release --env-file .env.release -f docker-compose.yml -f docker-compose.release.yml up -d --no-build --wait --wait-timeout 180
docker compose -p languageapp-release --env-file .env.release -f docker-compose.yml -f docker-compose.release.yml ps -a
```

Indításkor az adatbázis előkészítője létrehozza az elkülönített alkalmazásszerepkört. A Flyway a backend indulásakor fut. Frissítéskor a backenddel együtt alkosd újra a frontendet, hogy az Nginx feloldja az új upstream címet. A böngészőből ellenőrizd a bejelentkezést, egy teljes leckét, a szótárat és az értesítéseket. A két OAuth-szolgáltatónál a callback a publikus origin alatt a `/login/oauth2/code/google`, illetve a `/login/oauth2/code/discord`.

A 12 témás angol, német és spanyol kezdő tananyaghoz kövesd a [v2 seed útmutatóját](curriculum/beginner-v2.md). A seed verzióját az első indítás előtt válaszd ki. A v2-höz szükséges kép- és hangfájlok útvonalát és tartalmát külön lista rögzíti.

## Első admin és audit

Védett előéles környezetben regisztrálj egy saját üzemeltetői fiókot, és igazold az e-mail-címét. Az adatbázis-admin egy ellenőrzött tranzakcióban adjon `ADMIN` szerepet a fiók pontos `user_id` értéke alapján. A frissítés feltétele legyen az aktív és igazolt állapot, a tranzakció lezárása előtt pedig ellenőrizze, hogy csak a kiválasztott fiók változott. Dokumentáld a közvetlen adatbázis-műveletet, majd az első admin jelentkezzen be újra és kapcsolja be a 2FA-t. A tananyagot a CMS-ből importáld, előnézet és ellenőrzés után tedd közzé.

Az `APP_AUDIT_EXPORT_USER_IDS` csak azoknak az adminoknak az UUID-ját tartalmazza, akiknek exportjog kell. Üres listánál az export kikapcsolva marad. A naplók megőrzését és archiválását a telepítésnél külön kell meghatározni. [Auditbeállítások](audit.md)

## Mentés és visszaállítás

A kiadás előtt és rendszeresen készíts egyedi formátumú `pg_dump -Fc` mentést a bootstrap adatbázis-adminnal. Tárold titkosítva, a szervertől független helyen. A levélsor és a 2FA visszaállításához szükséges kulcsokat elkülönítve őrizd meg.

A visszaállítást először friss, elkülönített adatbázison próbáld. Az alkalmazásszerepkört hozd létre a bootstrap lépéssel, add neki a céladatbázist és a `public` sémát, majd futtasd a `pg_restore --no-owner --role=<alkalmazásszerepkör> --exit-on-error` parancsot az új célra. Ellenőrizd a Flyway-történetet, a tananyagot és egy használható tesztfiókot, mielőtt a publikus forgalmat átirányítod. Régebbi image-re váltás előtt ellenőrizd, hogy az kompatibilis-e az adatbázis sémájával.
