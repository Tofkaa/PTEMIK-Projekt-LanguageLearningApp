# Opcionális kétfaktoros hitelesítés

A megerősített fiókok a **Beállítások → Biztonság** lapon kapcsolhatják be. Az authenticator beállítható QR-kóddal vagy kézi kulccsal. A védelem az első sikeres kódellenőrzéssel lép életbe. A meglévő hitelesítő cseréje közben az előző faktor az új kód megerősítéséig érvényes marad. A tíz mentőkód egyszer jelenik meg, és egyenként egy belépéshez használható.

A jelszó, a Google és a Discord az első hitelesítési lépés. A második lépésre az alkalmazás öt percet és legfeljebb öt próbát ad. A munkamenet és az access token a második faktor sikeres ellenőrzése után jön létre. A beállítás vagy a belépés során elfogadott authenticator kód következő művelethez már felhasználtnak számít. Ilyenkor meg kell várni a következő kódot.

A megjegyzett eszköz 30 napig érvényes ugyanahhoz a fiókhoz. Kijelentkezéskor vagy a Biztonság lapon végzett visszavonáskor megszűnik. Mentőkódos belépéskor az eszköz nem jegyezhető meg. Faktorváltás, kikapcsolás és új mentőkódok létrehozása lecseréli az aktuális munkamenetet, visszavonja a többit, és érvényteleníti a megjegyzett eszközöket.

A V10 migráció a megjegyzett eszközökhöz megjelenítési címkét ad. Az új bejegyzésnél a böngésző fejlécéből felismerhető operációs rendszer és böngésző neve kerül a címkébe, például Windows – Chrome. A korábbi bejegyzések címke nélkül is érvényesek. A címke az eszközlistában és az adatexportban látható.

Aktív 2FA mellett a bejelentkezett jelszóváltás, az e-mail-cím módosításának indítása és az OAuth-kapcsolás végleges megerősítése friss authenticator kódot vagy még fel nem használt mentőkódot kér a meglévő ellenőrzések mellett. Az API az opcionális `secondFactorCode` mezőben fogadja az igazolást. A szerver az elfogadott kódot a művelettel együtt használja fel. A megjegyzett eszköz csak a belépést könnyíti meg. Az új e-mail-cím tulajdonjogát továbbra is a címre küldött külön kód igazolja. Az elfelejtett jelszó visszaállítása után az aktív 2FA megmarad és az új belépésnél érvényesül.

## Helyi konfiguráció

Az `APP_TOTP_KEY` értéke egy független, kriptográfiai véletlennel előállított 32 bájtos kulcs standard Base64 kódolásban. A kulcs az alkalmazás titokkonfigurációjába és az ahhoz tartozó védett mentésbe kerül. A titkosított authenticator beállítások visszaállításához ugyanaz a kulcs szükséges. A kulcs nélküli új telepítésen a bekapcsolás nem érhető el. Egy már aktív faktor beállításai a kulcs elhagyásával továbbra is aktívak maradnak.

A V9 migráció létrehozza a faktorok, a függő beállítások, a rövid életű belépési jóváhagyások, a mentőkódok és a megjegyzett eszközök tábláit. Az adatbázisban a kulcs AES-GCM titkosítással, a véletlen mentőkódok és az eszközazonosítók hashként tárolódnak. A QR-kódot a böngésző helyben állítja elő. Az authenticator a [RFC 6238](https://www.rfc-editor.org/rfc/rfc6238) szerinti 30 másodperces, hat számjegyű kódot használ.

## Helyreállítás

Elveszett authenticator esetén a felhasználó egy mentőkóddal be tud lépni, majd egy másik mentőkóddal és az első faktor igazolásával új hitelesítőt állíthat be. Ha mindkét lehetőség elfogyott, adminisztrátori segítséget kérhet.

1. Az adminisztrátor az adott fiókhoz már korábban ismert csatornán ellenőrzi a személyazonosságot. Az ellenőrzést a korábban megállapított elérhetőségen ő kezdeményezi.
2. Az **Admin → Felhasználók** lapon kiválasztja a fiókot, megnyitja a **Kétfaktoros helyreállítás** műveletet, megadja a saját hitelesítő adatait, és röviden rögzíti az ellenőrzés módját.
3. A rendszer a faktort és az összes korábbi munkamenetet visszavonja. A művelet az adminnaplóba kerül, a felhasználó biztonsági e-mailt kap, majd újra beállíthatja a védelmet.

Ha az egyetlen aktív, megerősített adminisztrátor elvesztette a hozzáférését, a szerver üzemeltetője jár el. Az üzemeltető ellenőrzi a személyazonosságot az ismert csatornán, rögzíti a visszaállítási ügy hivatkozását, majd helyi, jogosult PostgreSQL kapcsolaton futtatja a tranzakciót. A helyőrzőket az ellenőrzött adatbázisra és fiókra kell cserélni.

```bash
psql --dbname=APP_DATABASE -v target_user_id=ADMIN_UUID \
  -v 'recovery_reason=INCIDENT_ID, ellenőrzés módja' -f developer/recover-last-admin-totp.sql
```

A szkript ellenőrzi, hogy a megadott fiók az utolsó használható adminfiók. Visszavonja az összes faktorhoz tartozó hitelesítő adatot és munkamenetet. A rendszernapló a DB szerepkört és az ügy indoklását is rögzíti. Az üzemeltető a sikeres tranzakció után a már ismert csatornán értesíti az admint, aki belép és újra beállítja a kétfaktoros védelmet.
