# Sekretesspolicy för GraffitiXR

**Senast uppdaterad:** 2026-12-25
HereLiesAZ byggde GraffitiXR-appen som en källkodstillgänglig (source-available) app (se repots LICENSE-fil och docs/LICENSING.md för villkoren). Denna TJÄNST tillhandahålls av HereLiesAZ utan kostnad och är avsedd att användas som den är.
Denna sida används för att informera besökare om vår policy med insamling, användning och avslöjande av personlig information om någon bestämt sig för att använda vår tjänst.
Om du väljer att använda vår tjänst, samtycker du till insamling och användning av information i samband med denna policy. Personuppgifterna som vi samlar in används för att tillhandahålla och förbättra Tjänsten. Vi kommer inte att använda eller dela din information med någon förutom enligt beskrivningen i denna integritetspolicy.
## Informationsinsamling och användning

För en bättre upplevelse när vi använder vår tjänst kan vi kräva att du förser oss med viss personligt identifierbar information, inklusive men inte begränsat till:
* **Kameradata:** Appen kräver åtkomst till enhetens kamera för att visa Augmented Reality (AR)-vyn, överlagringsläge och för att ta bilder för projektmål. Kameradata bearbetas lokalt på din enhet och överförs inte till våra servrar om du inte uttryckligen väljer att dela en projektfil. I AR-läget är Google inblandat på två sätt: ARCore bearbetar kameradata för att spåra enheten, och Cloud Anchors skickar visuella kännetecken från din vägg till Google (se ”Cloud Anchors” nedan).
* **Lagring/foton:** Appen begär ingen lagringsbehörighet. Bilder du lägger till kommer via Android-systemets bild- eller filväljare, som bara ger appen åtkomst till filen du väljer. Projekt sparas i appens privata lagring och exporterade bilder i enhetens fotogalleri.
* **Platsdata (valfritt):** Appen ber om platsbehörighet bara när du börjar fånga ett AR-mål. Om du ger den sparar målets fångstpost var det togs (latitud, longitud, höjd och noggrannhet). Den sparas lokalt i projektfilen och lämnar enheten bara om du själv delar eller exporterar projektfilen. Link (dela en session med en andra enhet) skickar den aldrig: den andra enheten får projektet utan någon plats.
## Kraschrapporter

Den publicerade appen laddar aldrig upp en kraschrapport. Om den kraschar eller återhämtar sig från ett internt fel skrivs en rapport till en tillfällig fil på din enhet, och nästa gång du öppnar appen erbjuder en dialog **Dela rapport**. Inget skickas om du inte använder den, och du väljer vart den går (e-post, chatt osv.).

Rapporten innehåller:

*   om kraschen var ödesdiger (appen dödades) eller återhämtad (fångad och appen fortsatte köras);
*   datum och tid för kraschen;
*   din enhets tillverkare och modell, samt din Android-version;
*   appens versionsnamn;
*   undantagets stackspårning; och
*   upp till de senaste 1 000 raderna av appens egen logcat-utdata (begränsat till den här appens process — inte systemomfattande loggar).

Endast utvecklarbyggen (debug) har dessutom en valbar uppladdning under **Inställningar > Kraschrapporter** (avstängd som standard och kräver en GitHub-token som du själv anger). När den är på skickas rapporten in som ett **offentligt ärende** på github.com/HereLiesAz/GraffitiXR, synligt för alla.

## Tjänsteleverantörer

Vi kan anställa tredjepartsföretag och individer av följande skäl:
* För att underlätta vår tjänst;
* För att tillhandahålla tjänsten för vår räkning;
* Att utföra tjänsterelaterade tjänster; eller
* För att hjälpa oss att analysera hur vår tjänst används.
Motivisolering (bakgrundsborttagning) använder **U²-Net**, en modell som är inbyggd i appen, helt på din enhet. Inget laddas ned för det och inga bilder lämnar enheten.

Ritade **linjer** använder ytterligare två modeller (Informative Drawings, cirka 34 MB tillsammans) som inte finns i appen. Första gången du slår på linjer, eller öppnar inlärningsläget medan du målar, frågar appen; om du godkänner laddas de ner från huggingface.co. Begärandena innehåller inget om dig eller dina projekt; som vid alla webbförfrågningar ser servern din IP-adress. Därefter körs de helt på din enhet, offline.

På enheter som stöder det körs AR-läget på **Google Play-tjänster för AR (ARCore)**, som tillhandahålls av Google LLC och omfattas av [Googles integritetspolicy](https://policies.google.com/privacy). ARCore bearbetar kamerabilder och data från rörelsesensorerna för att spåra enheten; se Googles [integritetskrav för ARCore](https://developers.google.com/ar/develop/privacy-requirements) för vad det samlar in. På enheter utan ARCore använder appen sin egen spårning och ARCore är aldrig inblandat.
## Cloud Anchors

På enheter där ARCore stöder Cloud Anchors lagrar appen ett ARCore-**Cloud Anchor** i molnet när du har markerat väggens kanter (**Ytkontur**) och AR har ett tillförlitligt ankare, så att kanterna hamnar på samma plats vid ett senare besök. Lagringen skickar visuella kännetecken från väggen, hämtade från kamerabilden, till Google. När du öppnar ett projekt med ett lagrat ankare igen ber appen ARCore att lösa upp det, vilket åter skickar visuella kameradata till Google.

Inget av detta sker förrän du tillåter det. Appen frågar första gången du markerar väggkanter, och under **Inställningar → Integritet → Cloud Anchors** kan du stänga av det när som helst. Appen begär att ankaret sparas i 1 dag, eller 365 dagar i byggen med en ARCore API-nyckel, och sparar ankarets ID i projektfilen. Se Googles [integritetskrav för ARCore](https://developers.google.com/ar/develop/privacy-requirements) och [integritetspolicy](https://policies.google.com/privacy).

## Uppdateringar

Appen söker efter en nyare version när den startar, och ingen inställning stänger av det. En installation från Google Play frågar Google Play via dess API för uppdateringar i appen. Alla andra installationer hämtar projektets offentliga versionslista från GitHub (api.github.com). Begäran innehåller inget om dina projekt; som vid alla webbförfrågningar ser servern din IP-adress. Finns det en nyare version visar appen en dialog, och inget laddas ned eller installeras om du inte själv väljer att gå dit.

Inställningsskärmen har också valet **Öppna versionssidan**, som öppnar github.com/HereLiesAz/GraffitiXR/releases i webbläsaren.

## Säkerhet

Vi värdesätter ditt förtroende för att tillhandahålla oss din personliga information, därför strävar vi efter att använda kommersiellt acceptabla metoder för att skydda den. Men kom ihåg att ingen metod för överföring över internet, eller metod för elektronisk lagring är 100% säker och pålitlig, och vi kan inte garantera dess absoluta säkerhet.
## Länkar till andra webbplatser

Denna tjänst kan innehålla länkar till andra webbplatser. Om du klickar på en tredje parts länk kommer du att dirigeras till den webbplatsen. Observera att dessa externa webbplatser inte drivs av oss. Därför rekommenderar vi starkt att du läser sekretesspolicyn för dessa webbplatser. Vi har ingen kontroll över och tar inget ansvar för innehållet, integritetspolicyn eller praxis på tredje parts webbplatser eller tjänster.
## Barns integritet

Dessa tjänster vänder sig inte till någon under 13 år. Vi samlar inte medvetet in personligt identifierbar information från barn under 13. Om vi ​​upptäcker att ett barn under 13 år har försett oss med personlig information, tar vi omedelbart bort denna från våra servrar. Om du är förälder eller vårdnadshavare och är medveten om att ditt barn har gett oss personlig information, vänligen kontakta oss så att vi kan göra nödvändiga åtgärder.
## Ändringar av denna integritetspolicy

Vi kan uppdatera vår integritetspolicy då och då. Därför rekommenderas du att granska denna sida med jämna mellanrum för eventuella ändringar. Vi kommer att meddela dig om eventuella ändringar genom att publicera den nya integritetspolicyn på denna sida.
Denna policy gäller från och med 2024-01-01
## Kontakta oss

Om du har några frågor eller förslag om vår integritetspolicy, tveka inte att kontakta oss på https://github.com/HereLiesAz/GraffitiXR/issues.

---
*Dokumentationen uppdaterades 2026-09-04: rättade avsnittet om kraschrapporter, som tidigare beskrev automatisk insamling utan samtycke — appen kräver i själva verket ett explicit opt-in (Inställningar > Kraschrapporter, avstängt som standard) innan någon kraschrapport lämnar enheten, och rapporten skickas in som ett offentligt GitHub-ärende, inte till "våra servrar". Gav den befintliga GitHub API-uppdateringskontrollen ett eget avsnitt och förtydligade att den är användarinitierad (knappen "Sök efter uppdateringar" i Inställningar), inte automatisk. Fyllde i kontaktplatshållaren. Tidigare uppdatering: 2026-03-17, under webbsidans omdesign och integrationsfasen för stencilläge.*

*Dokumentationen uppdaterades 2026-12-25: lagring och upplösning av ARCore Cloud Anchors redovisas; avsnitten om uppdateringar (appen söker vid start) och kraschrapporter (publicerade versioner laddar aldrig upp) har rättats.*

*Uppdaterad 2026-12-29: Cloud Anchors är avstängt tills du tillåter det.*
