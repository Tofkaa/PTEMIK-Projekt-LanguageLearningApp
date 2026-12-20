# LanguageApp kiadás Cloudflare Tunnellel

Ez az opcionális Compose-réteg közvetlenül a frontend Nginxhez csatlakozik. A Dokploy használható a telepítés kezelésére, de ehhez az útvonalhoz ne állíts be külön publikus Traefik-domaint vagy portkötést. A VPS adminisztrációját külön védd. A konfiguráció helyben ellenőrizhető, az éles útvonalat az indulás előtt külön tesztelni kell.

## Előkészítés a VPS-en

A `tunnel/Dockerfile` a hivatalos, digest alapján rögzített Cloudflare-képből csak a csatlakozó programját veszi át. A futtatóképet helyben építjük Alpine és a CA-tanúsítványok használatával. A hivatalos bináris és az alapkép frissítését külön kell követni. Verzióváltáskor ismételd meg a buildet, a képfájl vizsgálatát és a valós kapcsolat ellenőrzését.

1. A Docker-hálózatok és a VPS útvonalainak ellenőrzése után válassz szabad alhálózatot. A következő példa csak akkor használható, ha nincs átfedés. A dinamikus tartományon kívül foglald le a csatlakozó címét. A hídon szükség van kimenő kapcsolatra.
2. A privát kiadási fájlban a példához `RELEASE_INGRESS_NETWORK=languageapp-release-ingress` és `RELEASE_TRUSTED_PROXY_ADDRESS=172.30.94.2` tartozik. A cím a csatlakozó konténer címe. Az Nginx kizárólag ettől a közvetlen szomszédtól fogadja el a klienscím fejlécét.

```sh
docker network create --driver bridge --subnet 172.30.94.0/27 --ip-range 172.30.94.16/28 languageapp-release-ingress
```

3. Hozz létre egy [távolról kezelt Cloudflare Tunnelt](https://developers.cloudflare.com/cloudflare-one/networks/connectors/cloudflare-tunnel/). A nyilvános címet csak az ellenőrzések után engedélyezd. A csatlakozó [tokenfájlja](https://developers.cloudflare.com/cloudflare-one/networks/connectors/cloudflare-tunnel/configure-tunnels/run-parameters/) a szerveren `/etc/languageapp/cloudflared.token`. Csak a token legyen benne, a konténer 65532-es felhasználója tudja olvasni. Linuxon a szülőmappa legyen root tulajdonú, 0700 jogú, a fájl például 65532 tulajdonú és 0400 jogú. Adatot ne írj parancselőzménybe vagy Gitbe. A token a szolgáltatónál cserélhető, külön titkosított tárolóban kezeld.
4. Először a [privát kiadást](deployment.md) ellenőrizd. Az alábbi Bash-függvényt a projekt gyökeréből használd, azonos projektnévvel. A kiadási ellenőrzés és a Compose-ellenőrzés hibájánál állj meg.

```sh
languageapp_tunnel() {
  docker compose -p languageapp-release --env-file .env.release \
    -f docker-compose.yml -f docker-compose.release.yml -f docker-compose.tunnel.yml \
    --profile tunnel "$@"
}
python3 scripts/check_release.py && languageapp_tunnel config --quiet && languageapp_tunnel build cloudflared
```

5. Egészséges frontend mellett a csatlakozó külön indítható a `languageapp_tunnel up -d --no-deps cloudflared` paranccsal. A végleges állapot ellenőrzéséhez használd a `languageapp_tunnel ps -a` parancsot. A hálózati és tokenbeállítás hibáját a csatlakozó naplója és a Cloudflare felülete jelzi. A publikus kapcsolat leállítása a `languageapp_tunnel stop cloudflared` paranccsal lehetséges, ha ez az egyetlen csatlakozó és a VPS nem ad más elérést.
6. A Cloudflare felületén az egyetlen alkalmazásútvonal a `kalmarlanguageapp.hu` névről a `http://languageapp-release-frontend:80` címre mutasson. Maradjon meg az eredeti Host fejléc. Ellenőrizd a HTTPS-átirányítást, a belépést és a levelezést. Az API-t, az OAuth-útvonalakat és az SSE-t hagyd ki a gyorsítótárazásból. Az adatbázist, a backendet és a kezelőfelületeket ne publikáld.

## Mentési és költségellenőrzés

A fordítási karakterkeret a PostgreSQL-ben van, azonos adatbázisú példányok között megosztva. A kezdeti 14 000 karakterhez 24 óránként további 14 000 töltődik vissza folyamatosan. 31 teljes nap alatt így legfeljebb 448 000 karakter foglalható egyetlen folyamatosan működő keretből. Másik adatbázis, korábbi mentés visszatöltése, másik projekt vagy közvetlen API-hívás eltérítheti a számlázott összeget. Visszaállításkor először tiltsd le a fordítást, ellenőrizd a tényleges fogyasztást és az aktuális [Google Cloud díjazást](https://cloud.google.com/translate/pricing). A fejlesztői és az éles használat keretét együtt ellenőrizd, ha a számlázásuk közös.
