# LanguageApp hozzáférési és mentési leltár

Ez a lista csak a beállítások helyét tartalmazza. Értéket ne írj ide. A fejlesztői fájl a gyökérben lévő `.env`. A kiadás saját, Gitből kizárt, **titkosítatlan** `.env.release` fájlt használ. A fájlhoz hozzáférő személy az összes benne szereplő titkot elolvashatja. Ellenőrzéskor a projekt gyökeréből futtasd a `python scripts/check_release.py` parancsot. A beállítások teljességét és formátumát ellenőrzi, a szolgáltatói elfogadást külön kell tesztelni.

## Mi kerüljön a mentésbe?

Az alkalmazás jelenlegi titkainak hordozható mentéséhez a gyökérben lévő `.env` és `.env.release` fájlt két külön bejegyzésként, a pontos fájlnévvel mentsd titkosított tárolóba. A `frontend/.env` csak nyilvános kliensbeállításokra való. A helyi fejlesztői TLS-kulcsokat ne használd a szerveren. A lent leírt Windows-script csak a `.env.release` tartalmát menti. Új kulcs, szolgáltató vagy kulcscsere után készíts új példányt. A PostgreSQL állapota és a Cloudinary médiatartalma külön mentendő.

| Terület | Mezők a kiadási fájlban | Megjegyzés |
|---|---|---|
| Adatbázis | `DB_NAME`, `DB_USER`, `DB_PASSWORD` | Klaszteradmin. Inicializáláshoz és helyreállításhoz. |
| Migráció | `MIGRATION_DB_USER`, `MIGRATION_DB_PASSWORD` | A séma tulajdonosa. A külön migrációs folyamat használja. |
| Backend | `APP_DB_USER`, `APP_DB_PASSWORD`, `APP_DB_CONNECTION_LIMIT`, `APP_DB_POOL_MAX` | A webalkalmazás csak ezt az adatbázis-fiókot kapja meg. |
| Bejelentkezés | `JWT_SECRET`, `JWT_ACCESS_TOKEN_TTL_MS` | Kulcscsere után a korábbi aláírások ellenőrzése változik. |
| Kétlépcsős azonosítás | `APP_TOTP_KEY` | Különösen fontos. A korábban eltárolt TOTP-titkok visszaolvasásához kell. |
| Levélsor | `MAIL_OUTBOX_KEY`, `MAIL_OUTBOX_PREVIOUS_KEY` | Az előző kulcs csak kulcscserénél szükséges. Őrizd meg a mentéshez tartozó kulcsverziókat. |
| Levélküldés | `SMTP_HOST`, `SMTP_PORT`, `SMTP_USERNAME`, `SMTP_PASSWORD`, `SMTP_FROM_ADDRESS` | A megjelenített név LanguageApp. A feladócímet a szolgáltatónál hitelesíteni kell. |
| OAuth | `GOOGLE_CLIENT_ID`, `GOOGLE_CLIENT_SECRET`, `DISCORD_CLIENT_ID`, `DISCORD_CLIENT_SECRET` | Az engedélyezett visszahívásokat is jegyezd fel. |
| Külső API-k | `CLOUDINARY_URL`, `GOOGLE_TRANSLATE_API_KEY` | A teljes Cloudinary kapcsolat titkos. A médiatartalomhoz külön másolat kell. |
| Forgalom | `FRONTEND_URL`, `RELEASE_INGRESS_NETWORK`, `RELEASE_TRUSTED_PROXY_ADDRESS` | Az OAuth báziscímét a release Compose a frontend URL-ből állítja be. |
| Alkalmazás | `APP_BOOTSTRAP_SEED_VERSION`, `APP_AUDIT_EXPORT_USER_IDS`, `SUPPORT_CONTACT_EMAIL`, `VITE_APP_SECURITY_EXERCISE_SALT` | A Vite beállítása nyilvános, ne használj hozzá másik titkot. |

Az alkalmazáson kívül külön jelszókezelő-bejegyzést kapjon a regisztrátor, a VPS, az SSH-kulcs és jelmondata, a Cloudflare-fiók és a tunnel tokenje, a Dokploy, a GitHub, az SMTP, a Google, a Discord, a Cloudinary, az első admin és a mentési tárhely. Jegyezd fel a belépési címet, felhasználónevet, helyreállító e-mailt, második faktort és a vészkódok helyét. Ezekből csak a ténylegesen létrehozott fiókoknak van értékük. A szerver kezelői hitelesítői ne kerüljenek az alkalmazás környezetébe.

## Titkosított helyi másolat Windows alatt

PowerShell 7.3 vagy újabb verzióban a projekt gyökeréből minden változtatás után futtasd a mentést.

```powershell
./scripts/backup-release-env.ps1
```

A script a teljes fájlt a Windows DPAPI-val titkosítja, visszaolvassa és bájtonként ellenőrzi. Az eredmény a `%LOCALAPPDATA%\LanguageApp\PrivateBackups` könyvtárban lesz. A script kizárólag új fájlt hoz létre. Visszaállításkor ugyanabban a Windows-profilban, a meglévő fájl biztonságba helyezése után, hiányzó `.env.release` esetén futtasd a következőt.

```powershell
./scripts/backup-release-env.ps1 -Restore "$env:LOCALAPPDATA\LanguageApp\PrivateBackups\<kiválasztott-fájlnév>.dpapi"
python scripts/check_release.py
```

Ez a másolat a Windows-profilhoz kötött. A gép elvesztésére készíts külön, másik gépen is visszaolvasható, titkosított offline másolatot például egy jelszókezelő titkosított adatbázisában, külön adathordozón. Ellenőrizd a visszaolvasást. A PostgreSQL-mentést és a hozzá tartozó kulcsokat elkülönítve tárold. A mentés mellé rögzítsd a dátumot, a Git-verziót és a kulcsverziót. A lemezen, szerveren vagy szolgáltatói felületen történt módosításokat egyeztesd a privát példánnyal. A Compose azonos nevű shell-változói felülírhatják a fájlt.

Papírra a helyreállítási sorrend, a mentés helye és a vészkódok kerüljenek, zárt helyre. A hosszú Base64-kulcsokat pontosan, digitális formában őrizd meg. Ne használj képernyőképet, felhőben szinkronizált szövegfájlt vagy nyilvános hibajegyet.

## Nyilvános indulás előtt

1. A [kiadási útmutató](deployment.md) szerint futtasd a konfiguráció és a PostgreSQL-jogok ellenőrzését. A `data` hálózaton csak a db, a bootstrap, a migráció és a backend lehet. Ne legyen adatbázis-port publikálva IPv4-en vagy IPv6-on.
2. A [Cloudflare Tunnel](release-tunnel.md) külön hálózaton csak a frontendhez kapcsolódjon. Ne hozz létre adatbázis-útvonalat vagy privát hálózati átjárót a klaszterhez. Teszteld a valós kliens IP-jét és a korlátozást a teljes útvonalon.
3. Ellenőrizd a VPS és a szolgáltató tűzfalát, a Docker portkötéseit, a menedzsmentfelületek elérését és az SSH-kulcsos belépést. A meglévő adminisztrációs elérést csak a tartalék elérés kipróbálása után zárd le. A Docker feletti vezérlés hozzáférést adhat a konténerek titkaihoz is.
4. Ellenőrizd a publikus URL-en az OAuth-belépést, a levélküldést, az admin 2FA-t, a jogosultságokat, az eseményfolyamot és a mentések visszaállítását. A tunnel önmagában nem korlátozza az alkalmazás engedélyezett műveleteit.
