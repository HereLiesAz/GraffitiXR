# Adatvédelmi Irányelvek a GraffitiXR-hez

**Utolsó frissítés:** 2026-12-25

A HereLiesAZ a GraffitiXR alkalmazást forráskód-elérhető alkalmazásként készítette (lásd a tároló LICENSE és docs/LICENSING.md fájljait a feltételekért). Ezt a SZOLGÁLTATÁST a HereLiesAZ ingyenesen nyújtja, és "ahogy van" (as is) használatra szánták.

Ez az oldal arra szolgál, hogy tájékoztassa a látogatókat a Személyes Adatok gyűjtésével, használatával és közzétételével kapcsolatos irányelveinkről, ha valaki úgy dönt, hogy használja a Szolgáltatásunkat.

Ha úgy döntesz, hogy használod a Szolgáltatásunkat, akkor beleegyezel az információk gyűjtésébe és használatába ezen irányelvekkel kapcsolatban. Az általunk gyűjtött Személyes Adatokat a Szolgáltatás nyújtására és javítására használjuk. Adataidat senkivel nem használjuk fel és nem osztjuk meg, kivéve az ebben az Adatvédelmi Irányelvben leírtak szerint.

## Információgyűjtés és Használat

A jobb élmény érdekében a Szolgáltatásunk használata során megkövetelhetjük, hogy adj meg nekünk bizonyos személyazonosításra alkalmas információkat, beleértve, de nem kizárólagosan:

*   **Kamera Adatok:** Az alkalmazásnak hozzá kell férnie az eszközöd kamerájához a Kiterjesztett Valóság (AR) nézet, a Rétegzés mód megjelenítéséhez, és a projekt célpontjaihoz szükséges képek rögzítéséhez. A kamera adatai helyileg, az eszközödön kerülnek feldolgozásra, és nem továbbítódnak a szervereinkre, hacsak nem döntesz kifejezetten egy projektfájl megosztása mellett. AR módban két esetben a Google is érintett: az ARCore a kamera adatait dolgozza fel az eszköz követéséhez, a Cloud Anchors pedig a falad vizuális jellemzőadatait küldi el a Google-nek (lásd lent a „Cloud Anchors” részt).
*   **Tárhely / Fotók:** Az alkalmazás semmilyen tárhely-engedélyt nem kér. A hozzáadott képek az Android rendszer fotó- vagy fájlválasztóján keresztül érkeznek, amelyek csak az általad kiválasztott fájlhoz adnak hozzáférést. A projektek az alkalmazás privát tárhelyére, az exportált képek pedig az eszközöd fotógalériájába kerülnek.
*   **Helyadatok (Opcionális):** Az alkalmazás csak akkor kér helymeghatározási engedélyt, amikor elkezdesz egy AR-célpontot rögzíteni. Ha megadod, a célpont rögzítési adatai eltárolják, hol készült (szélesség, hosszúság, magasság és pontosság). Ez helyileg, a projektfájlban kerül mentésre, és csak akkor hagyja el az eszközödet, ha te magad osztod meg vagy exportálod a projektfájlt. A Link (munkamenet megosztása egy második eszközzel) soha nem küldi el: a másik eszköz minden helyadat nélkül kapja meg a projektet.

## Hibajelentések

A kiadott alkalmazás soha nem tölt fel hibajelentést. Ha összeomlik, vagy kilábal egy belső hibából, egy jelentés íródik egy ideiglenes fájlba az eszközödön, és a következő megnyitáskor egy párbeszédablak felajánlja a **Jelentés megosztása** lehetőséget. Semmi nem kerül elküldésre, amíg ezt nem használod, és te választod meg, hova menjen (e-mail, csevegés stb.).

A jelentés tartalma:

*   hogy az összeomlás végzetes volt-e (az alkalmazást leállították) vagy helyreállt (elkapva, és az alkalmazás tovább futott);
*   az összeomlás dátumát és időpontját;
*   az eszközöd gyártóját és típusát, valamint az Android verziódat;
*   az alkalmazás verziónevét;
*   a kivétel (exception) stack trace-ét; és
*   az alkalmazás saját logcat-kimenetének utolsó legfeljebb 1000 sorát (csak erre az alkalmazásra korlátozva — nem a rendszerszintű naplókra).

Csak a fejlesztői (debug) buildekben van ezen felül egy bekapcsolható feltöltés a **Beállítások > Összeomlási jelentések** alatt (alapértelmezetten kikapcsolva, és saját magad által megadott GitHub-token kell hozzá). Bekapcsolva a jelentés **nyilvános issue-ként** kerül a github.com/HereLiesAz/GraffitiXR oldalra, ahol bárki láthatja.

## Szolgáltatók

Az alábbi okokból alkalmazhatunk harmadik fél cégeket és magánszemélyeket:

*   A Szolgáltatásunk megkönnyítése érdekében;
*   A Szolgáltatás nyújtása a nevünkben;
*   A Szolgáltatáshoz kapcsolódó szolgáltatások elvégzése; vagy
*   Annak elemzése, hogy hogyan használják a Szolgáltatásunkat.

Az alany kiemelése (háttér eltávolítása) a **U²-Net** nevű, az alkalmazásba épített modellt futtatja, teljesen az eszközödön. Ehhez semmi sem töltődik le, és egyetlen kép sem hagyja el az eszközt.

A rajzolt **Vonalak** két további modellt használnak (Informative Drawings, együtt kb. 34 MB), amelyek nincsenek benne az alkalmazásban. A Vonalak első bekapcsolásakor, vagy amikor festés közben először nyitod meg a tanulást, az alkalmazás rákérdez; ha beleegyezel, a huggingface.co-ról töltődnek le. A kérések semmit nem tartalmaznak rólad vagy a projektjeidről; mint minden webes kérésnél, a szerver látja az IP-címedet. Ezután teljesen az eszközödön futnak, offline.

A támogatott eszközökön az AR mód a **Google Play-szolgáltatások AR-hez (ARCore)** segítségével fut, amelyet a Google LLC biztosít, és a [Google adatvédelmi irányelvei](https://policies.google.com/privacy) szabályoznak. Az ARCore a kamera képkockáit és a mozgásérzékelők adatait dolgozza fel az eszköz követéséhez; hogy mit gyűjt, azt a Google [ARCore adatvédelmi követelményei](https://developers.google.com/ar/develop/privacy-requirements) írják le. ARCore nélküli eszközökön az alkalmazás saját követést használ, és az ARCore sosem vesz részt.

## Cloud Anchors

Azokon az eszközökön, ahol az ARCore támogatja a Cloud Anchors funkciót, miután megjelölted a falad széleit (**Felületi körvonal**), és az AR megbízható horgonnyal rendelkezik, az alkalmazás egy ARCore **Cloud Anchort** tárol a felhőben, hogy egy későbbi látogatáskor a szélek ugyanoda kerüljenek vissza. A tárolás a fal kameraképből nyert vizuális jellemzőadatait elküldi a Google-nek. Ha újra megnyitsz egy tárolt horgonnyal rendelkező projektet, az alkalmazás az ARCore-ral oldatja fel, ami ismét vizuális kameraadatokat küld a Google-nek.

Mindebből semmi sem történik, amíg nem engedélyezed. Az alkalmazás az első falszél-jelöléskor rákérdez, és a **Beállítások → Adatvédelem → Cloud Anchors** alatt bármikor kikapcsolhatod. Az alkalmazás a horgony 1 napig, ARCore API-kulcsot tartalmazó buildeknél 365 napig való megőrzését kéri, és a horgony azonosítóját a projektfájlban tárolja. Lásd a Google [ARCore adatvédelmi követelményeit](https://developers.google.com/ar/develop/privacy-requirements) és [adatvédelmi irányelveit](https://policies.google.com/privacy).

## Frissítések

Az alkalmazás indításkor ellenőrzi, van-e újabb verzió, és ezt semmilyen beállítás nem kapcsolja ki. A Google Playből telepített példány a Google Play alkalmazáson belüli frissítési API-ján keresztül kérdezi le. Minden más telepítés a projekt nyilvános kiadáslistáját kéri le a GitHubról (api.github.com). A kérés semmit nem tartalmaz a projektjeidről; mint minden webes kérésnél, a szerver látja az IP-címedet. Ha van újabb verzió, az alkalmazás párbeszédablakot mutat, és semmi nem töltődik le vagy települ, amíg te magad oda nem lépsz.

A Beállítások képernyőn található a **Kiadások oldalának megnyitása** bejegyzés is, amely a böngészőben megnyitja a github.com/HereLiesAz/GraffitiXR/releases oldalt.

## Biztonság

Értékeljük a Személyes Adataid megadásával belénk vetett bizalmadat, ezért arra törekszünk, hogy kereskedelmileg elfogadható eszközöket használjunk azok védelmére. De ne feledd, hogy az interneten keresztüli továbbítás egyetlen módszere, illetve az elektronikus tárolás egyetlen módszere sem 100%-ig biztonságos és megbízható, és nem tudjuk garantálni az abszolút biztonságát.

## Hivatkozások Más Oldalakra

Ez a Szolgáltatás hivatkozásokat tartalmazhat más oldalakra. Ha egy harmadik fél linkjére kattintasz, arra az oldalra leszel irányítva. Ne feledd, hogy ezeket a külső oldalakat nem mi üzemeltetjük. Ezért nyomatékosan javasoljuk, hogy tekintsd át ezen weboldalak Adatvédelmi Irányelveit. Nincs befolyásunk, és nem vállalunk felelősséget semmilyen harmadik fél webhelyének vagy szolgáltatásának tartalmáért, adatvédelmi irányelveiért vagy gyakorlatáért.

## Gyermekek Adatvédelme

Ezek a Szolgáltatások nem céloznak meg 13 év alatti személyeket. Tudatosan nem gyűjtünk személyazonosításra alkalmas információkat 13 év alatti gyermekektől. Abban az esetben, ha felfedezzük, hogy egy 13 év alatti gyermek személyes adatokat adott meg nekünk, azonnal töröljük azokat a szervereinkről. Ha szülő vagy gyám vagy, és tudomásod van arról, hogy a gyermeked személyes adatokat adott meg nekünk, kérjük, lépj kapcsolatba velünk, hogy megtehessük a szükséges intézkedéseket.

## Változások Ebben az Adatvédelmi Irányelvben

Időről időre frissíthetjük az Adatvédelmi Irányelveinket. Ezért javasoljuk, hogy rendszeresen tekintsd át ezt az oldalt az esetleges változások miatt. Bármilyen változásról értesítünk az új Adatvédelmi Irányelv ezen az oldalon történő közzétételével.

Ez az irányelv 2024-01-01-től érvényes.

## Lépj Kapcsolatba Velünk

Ha bármilyen kérdésed vagy javaslatod van az Adatvédelmi Irányelveinkkel kapcsolatban, ne habozz kapcsolatba lépni velünk itt: https://github.com/HereLiesAz/GraffitiXR/issues.

---
*A dokumentációt 2026-09-04-én frissítettük: kijavítottuk a Naplóadatok szakaszt, amely úgy írta le az összeomlási adatokat, mintha azokat automatikusan és beleegyezés nélkül gyűjtenénk — valójában az alkalmazás kifejezett opt-in hozzájárulást igényel (Beállítások > Hibajelentések, alapértelmezetten kikapcsolva), mielőtt bármilyen hibajelentés elhagyná az eszközt, és a jelentés nyilvános GitHub issue-ként kerül benyújtásra, nem "a szervereinkre" küldve. Hozzáadtuk a GitHub API frissítés-ellenőrzés közzétételét, amely hiányzott ebből a dokumentumból, pedig az alkalmazás már küldött ilyen kéréseket (felhasználó által indítva, a Beállítások "Frissítések ellenőrzése" gombjával). Korábbi frissítés: 2026-03-17, a weboldal újratervezése és a Sablon Mód integrációs szakasza során.*

*A dokumentációt 2026-12-25-én frissítettük: feltüntettük az ARCore Cloud Anchors tárolását és feloldását; kijavítottuk a Frissítések (az alkalmazás indításkor ellenőriz) és a Hibajelentések (a kiadott verziók soha nem töltenek fel) részt.*

*Frissítve 2026-12-29-én: a Cloud Anchors ki van kapcsolva, amíg nem engedélyezed.*
