# Hangos feladatok – importkontraktus v1

A hang kérdésforrás: az `audioUrl` a feladat felső szintjén szerepel, a `type` továbbra is `TRANSLATION`, `MULTIPLE_CHOICE`, `WORD_BANK` vagy `IMAGE_CHOICE`. Az adott típus meglévő követelményei (például options, kép, mintamegoldás) érvényesek. Az 1-es verziójú import és a korábbi listaformátum egyaránt fogadja az opcionális hangforrást; hang nélküli régi tananyag változatlanul használható.

```json
{
  "schemaVersion": 1,
  "level": "EXERCISE",
  "items": [{
    "type": "MULTIPLE_CHOICE",
    "difficulty": "EASY",
    "audioUrl": "https://res.cloudinary.com/SAJAT_FIOK/video/upload/HANGFAJL.mp3",
    "content": {
      "question": "Melyik gyümölcs nevét hallod?",
      "questionLang": "hu",
      "answerLang": "en",
      "options": ["apple", "pear"],
      "audioLang": "en",
      "audioTranscript": "Apple.",
      "audioAlternative": "Válaszd ki az alma angol megfelelőjét!",
      "audioAlternativeLang": "hu"
    },
    "correctAnswer": {"answer": "apple"}
  }]
}
```

A mintacím helyére saját, előzetesen feltöltött hangfájl címe szükséges. A CMS a célkurzushoz igazított hangos mintát is kínál; az előnézetben az admin lejátszhatja a hangot, ellenőrizheti a leiratot és az alternatívát. Feltöltéshez a Cloudinary saját kezelőfelülete használható, a LanguageApp nem továbbít tetszőleges fájlt vagy távoli URL-t a szolgáltatónak. A backend kizárólag szintaktikailag ellenőrzi a címet, nem tölti le a fájlt. Az elérhetőséget, a tényleges kodeket és a pedagógiai minőséget az admin ellenőrzi az előnézetben.

Engedélyezett: HTTPS `res.cloudinary.com`, illetve saját `/media/audio/` útvonal, `mp3`, `wav`, `ogg`, `m4a` kiterjesztéssel. Saját útvonalhoz a fájlt a statikus kiszolgálóban kell elhelyezni. Nincs tetszőleges host, HTTP, beágyazott jelszó, fragment, data/blob URL vagy backendoldali letöltés. A frontend URL-szűrő és az Nginx `media-src` is korlátozza a forrásokat. A kiterjesztés nem garantálja a böngésző kodektámogatását.

Hang mellett a mintában szereplő `audio*` tartalmi mezők kötelezőek. A leirat és az alternatíva 1–10000 karakteres. A hang nyelve a kurzus célnyelve, az alternatíva magyar vagy célnyelvi szöveg. Az alternatíva önálló, egyenértékű kérdés legyen, amelyből a tanuló maga juthat el a megoldáshoz. A tanár az előnézetben ellenőrizheti a feladatot. A régi importok `audioAlternativeInAssignments` mezőjét a rendszer figyelmen kívül hagyja.

## Lejátszás és hozzáférés

- Kézi indítás, natív böngészős vezérlők, korlátlan ismétlés. Feladatváltáskor a régi média leáll; másik lejátszó indításakor az előző szünetel.
- A leirat nem szerepel a kezdő/lecke-/dolgozat-/visszatöltési payloadban. A normál szöveges gyakorlók hash-optimalizálása megmarad; hangos feladat ellenőrzése szerveres, hogy az engedélyezett leiratot is visszaadhassa.
- Definitív helyes/hibás visszajelzés után a check-válasz `audioTranscript` mezője jelenhet meg. „Majdnem jó” esetén még nem adunk leiratot. Az ismétlési feladat újra rejtett leirattal indul.
- Visszajelzés nélküli dolgozatnál nincs check-hozzáférés. A leirat az eredménnyel együtt, a meglévő tanári közlési szabály szerint érhető el. Beadás előtti áttekintéskor rejtve marad.
- A leckében és a tantermi gyakorlóban a tanuló megnyithatja a leckéhez megadott alternatívát. Dolgozatban a tanár a „Megoldási segédletek engedélyezése” kapcsolóval engedélyezheti az alternatívát a szótárral és a tippekkel együtt. A szerver indításkor és visszatöltéskor is alkalmazza a dolgozathoz mentett beállítást, a visszajelzési módtól függetlenül.
- Hanghiba nem küld választ, nem pontoz és nem léptet tovább. Újratöltés és az engedélyezett alternatíva elérhető; a dolgozat időmérése nem áll meg.

## Tárolás és migráció

Az `exercises.audio_url` meglévő oszlop. A nyelv, leirat és alternatíva a meglévő `content` JSON-ban tárolódik. A lecke szerveroldali `AllocatedExercise` pillanatképe ezeket már megőrzi.

A V8 migráció az `assignment_sessions.allocated_audio_exercises` nullable text oszlopot adja hozzá. Új kiosztáskor a hangos feladatok teljes szerveroldali pillanatképe mentődik (a megoldással együtt), és ezt használja a visszatöltés, ellenőrzés és végső értékelés. A nem hangos feladatok korábbi ID-alapú működése megmarad. Régi session első használatakor a még elérhető akkori hangos tartalmat rögzítjük; korábbi, el nem mentett állapotot nem állítunk vissza. Történeti beadások `rawAnswers` tartalma változatlan. A privát kiosztási mezőt nem serializáljuk a kliensnek.

A pillanatkép a média URL-jét tárolja, nem a hangfájl bájtjait. Használj verziózott Cloudinary-címet, és a kiosztott fájlt ne írd felül vagy töröld; a külső szolgáltatón megváltoztatott fájlt az alkalmazás nem tudja helyreállítani.

Telepítés előtt a szokásos adatbázismentés és izolált frissítési próba szükséges. A forrásmódosítás önmagában nem frissíti a futó Docker-alkalmazást.
