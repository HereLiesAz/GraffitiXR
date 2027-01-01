# A GraffitiXR adatvédelmi irányelvei

**Utolsó frissítés:** 2026-12-30

**Hatályos:** 2026-12-30

A GraffitiXR-t HereLiesAZ készítette. Ingyenes, és a forráskódja megtekinthető (source-available). Ez az oldal azt írja le, mit tesz az alkalmazás az adataiddal.

## Röviden

*   Nincs fiók, nincs hirdetés, nincs saját analitika és nincs saját szerver.
*   Nem kapjuk meg a képeidet, projektjeidet vagy helyzetedet, hacsak magad el nem küldöd nekünk.
*   Néhány funkció adatot küld a Google-nek, a GitHubnak, a Hugging Face-nek, egy másik telefonnak vagy az általad választott alkalmazásnak. Mind szerepel alább.

## Ami a telefonodon marad

A projektek és beállítások az alkalmazás saját tárhelyén vannak. Képet az Android fotó- vagy fájlválasztójával, vagy az alkalmazásba megosztva adhatsz hozzá; a választó csak a kiválasztottat adja át. A mintaként vagy háttérként használt kép új képként mentődik, az eredeti fájl rejtett adatai (például GPS) nélkül. A háttér eltávolítása a telefonodon fut, az alkalmazás részét képező modellel. A nagy terv teljes méretben is megmarad, hogy a részletek látszódjanak, amikor a telefon mozdulatlan; ebből is eltávolítjuk a rejtett adatokat.

## Engedélyek

*   **Kamera:** az AR és rávetítés nézethez, a fal rögzítéséhez és a Link-kód beolvasásához.
*   **Helyadat (nem kötelező):** lásd alább.
*   **Tárhely:** csak Android 9-en és régebbin, akkor kéri, amikor képet vagy időzített felvételt mentesz a galériába.
*   **Internet és hálózati állapot:** az alábbi, hálózatot használó funkciókhoz.

## Helyadat és irány

Az alkalmazás akkor kér helyadatot, amikor AR-ben elkezded rögzíteni a Doodle-t. Nélküle is működik. Ha engedélyezed, a projekt elmenti, hol készült a rögzítés (szélesség, hosszúság, magasság és pontosság). Az Android ezt a Google Play-szolgáltatásokon keresztül adja.

A projekt azt is elmenti, hogyan tartottad a telefont, az iránytű irányát is beleértve.

A **Projekt megosztása** és a Link minden helyadatot eltávolít az elküldött másolatból. Az iránytű iránya és a telefon szögei benne maradnak.

## Google Play-szolgáltatások AR-hoz (ARCore)

Ez az alkalmazás a [Google Play-szolgáltatások AR-hoz (ARCore)](https://play.google.com/store/apps/details?id=com.google.ar.core) szolgáltatással működik, amelyet a Google LLC nyújt, és a [Google Adatvédelmi irányelvei](https://policies.google.com/privacy) vonatkoznak rá.

Az AR mód a támogatott telefonokon az ARCore-t használja. Az ARCore a kameraképeket és a mozgásérzékelők adatait dolgozza fel a telefon követéséhez. A Google szerint ezen kívül gyűjti:

*   a Google-fiókod azonosítóját, ha be vagy jelentkezve, különben egy eszközazonosítót;
*   az alkalmazásra, az ARCore-ra és a telefonra vonatkozó teljesítmény- és diagnosztikai adatokat;
*   hogy az alkalmazás mely ARCore-funkciókat használja.

A Google szerint ezeket a használat és a teljesítmény mérésére és az AR javítására használja, harmadik féllel nem osztja meg, és titkosítva továbbítja. Lásd: [mit gyűjt az ARCore](https://developers.google.com/ar/develop/play-safety-label) és [hogyan kezeli a Google](https://support.google.com/ar?p=how-google-play-services-for-ar-handles-your-data).

## Cloud Anchors (csak ha engedélyezed)

A Cloud Anchors egy későbbi látogatáskor visszahelyezi a fal éleit. Az alkalmazás az első falszél-jelöléskor kérdez rá. Amíg nem engedélyezed, ehhez semmit nem küld.

A munkamenet működtetéséhez a Google érzékelőadatokat dolgoz fel (pl. kamera és helyadatok). [További információ](https://support.google.com/ar?p=how-google-play-services-for-ar-handles-your-data).

*   **Mi kerül elküldésre:** a fal képi adatai a kamerából, a telefon ahhoz viszonyított helyzetével, a horgony létrehozásakor és újra, amikor az alkalmazás keresi.
*   **Meddig:** a Google szerint a horgony létrehozásához feltöltött képi adatokat 24 órán belül törli. A belőlük épített horgonyt megtartja. Az alkalmazás 1 napot kér.
*   **A horgony azonosítója** a projektben mentődik, és a megosztott másolatokkal együtt megy.
*   **Kikapcsolás:** Beállítások → Adatvédelem → Cloud Anchors. Ez leállítja a további használatot. A már létrehozott horgonyokat nem törli, a projekt törlése sem; az alkalmazásban nincs erre gomb.
*   **Kültéren:** ha a pontos helyadatot is engedélyezted, és a telefon támogatja, az alkalmazás bekapcsolja az ARCore Geospatial szolgáltatását és az épületgeometriát. A Google feldolgozza a pontos helyzetedet és a kamera képét, hogy meghatározza, hol áll a fal a Földön, és közlése szerint a helyadatot névtelenítve megőrizheti a szolgáltatásai fejlesztéséhez. Ez a pozíció a projektbe mentődik; a megosztott vagy Linken küldött másolatok nem tartalmazzák. A Cloud Anchors kikapcsolása ezt is kikapcsolja.

## Link (két telefon)

A Link két telefont közvetlenül köt össze ugyanazon a Wi-Fi-n vagy hotspoton. A kapcsolat titkosított, semmi nem megy szerveren át. A házigazda QR-kódot mutat; aki beolvassa, csatlakozhat, ezért csak megbízható embereknek mutasd.

*   A házigazda elküldi a projektet (helyadat nélkül), a Doodle-t és a változásokat, valamint a kameraképét, ha a másik telefon látni kéri.
*   A másik telefon elküldi a változásait. Kameraképkockákat is küld, hogy a házigazda jobban kövessen; ez alapból be van kapcsolva. Azon a telefonon a Beállításokban kapcsolhatod ki (**Link: ennek a telefonnak a kameráját is használd**).
*   A másik telefon megtarthatja a projekt másolatát.

## Megosztás és más alkalmazások

Ezek csak akkor történnek meg, ha te indítod.

*   A **Projekt megosztása** fájlt készít a képekkel, a Doodle-lel, a beállításokkal, az iránytű irányával és az esetleges horgonyazonosítóval, helyadat nélkül. Te választod ki, hova kerüljön.
*   Az exportált képek és időzített videók a galériába mentődnek, ahol más, általad engedélyezett alkalmazások is látják őket.
*   A **Sablon** eszköz elküldheti a mintát a külön Stencil Artist alkalmazásnak. A Stencil Artist és a Graffux képet vagy projektet küldhet vissza. Ezeknek az alkalmazásoknak saját adatvédelmi feltételeik vannak.
*   A hivatkozások (például a kiadások oldala vagy egy áruházoldal) a böngészőben vagy az áruház alkalmazásában nyílnak meg.

## Összeomlási jelentések

A kiadott alkalmazás soha nem tölt fel összeomlási jelentést. Összeomlás után a következő megnyitáskor felajánlja a **Jelentés megosztása** lehetőséget. Ha nem használod, semmi nem megy el, és te választod ki a címzettet. A jelentésben a dátum, a telefon típusa, az Android- és az alkalmazásverzió, a hiba és az alkalmazás saját naplójának legfeljebb 1000 sora van, amely fájlneveket és projektadatokat is tartalmazhat. Az alkalmazás nem írja a helyzetedet a naplóba.

Csak a fejlesztői (debug) változatok tölthetnek fel jelentést, ha a fejlesztő bekapcsolja és GitHub-tokent ad meg. Ezek **nyilvános** GitHub-hibajegyek lesznek.

## Diagnosztika

Ha bekapcsolod a **Diagnosztika és automatikus képernyőképek** lehetőséget, az alkalmazás a telefonon képernyőképeket (amelyeken a kamerakép is látszhat) és követési méréseket ment. Az ottani **Copy + share report** a vágólapra másolja a szöveges jelentést, és a fájlokkal együtt elküldheted. Tartalmazza a telefon típusát és az Android verzióját, helyadatot nem.

## Frissítések és letöltések

*   **Frissítéskeresés:** az alkalmazás minden indításkor újabb verziót keres. Ez nem kapcsolható ki. A Google Playről telepített a Google Playt, a többi a GitHubot kérdezi. A projektjeidről semmit nem küld. A szerver, mint minden webes kérésnél, látja az IP-címedet. Semmi nem települ, amíg nem választod.
*   **Vonalrajz:** ha bekapcsolod a Vonalakat (az ezt tartalmazó verziókban), az alkalmazás rákérdez, mielőtt a huggingface.co-ról letölt egy kb. 34 MB-os modellt. A kérés semmit nem tartalmaz rólad vagy a projektjeidről; a szerver látja az IP-címedet. A rajzolás ezután a telefonodon történik.

## Biztonsági mentés és új telefon

Az alkalmazás adatai kimaradnak a Google felhőmentéséből. Ha az Android eszközök közötti átvitelével váltasz telefont (Android 12-től), a projektek a helyadataikkal és a beállítások átmásolódnak.

## Megőrzés és törlés

Ami a telefonodon van, addig marad, amíg törlöd a projektet, az alkalmazás adatait, vagy eltávolítod az alkalmazást. Ez nem törli a galériába exportált fájlokat, a megosztott másolatokat és az összekapcsolt telefonon lévőket. Nálunk nincs törölnivaló, kivéve amit te küldesz nekünk, például egy GitHubon közzétett jelentést.

## Biztonság

Az adatok tárolásának vagy küldésének egyetlen módja sem teljesen biztonságos, ezt nem tudjuk garantálni.

## Gyermekek

Az alkalmazás nem 13 év alattiaknak szól, és tudatosan nem gyűjtünk tőlük személyes adatot. Ha szülő vagy gondviselő vagy, és úgy gondolod, gyermeked személyes adatot küldött nekünk, írj, és töröljük, ami nálunk van.

## Változások

Ezt az irányelvet frissíthetjük. A változások ezen az oldalon, új dátummal jelennek meg.

## Kapcsolat

Kérdés vagy javaslat: https://github.com/HereLiesAz/GraffitiXR/issues
