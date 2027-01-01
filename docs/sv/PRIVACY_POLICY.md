# Integritetspolicy för GraffitiXR

**Senast uppdaterad:** 2026-12-30

**Gäller från:** 2026-12-30

HereLiesAZ har byggt GraffitiXR. Appen är gratis och källkoden går att läsa (source-available). Den här sidan berättar vad appen gör med dina uppgifter.

## I korthet

*   Inget konto, inga annonser, ingen egen analys och ingen egen server.
*   Vi får varken dina bilder, projekt eller din plats, om du inte själv skickar dem till oss.
*   Vissa funktioner skickar data till Google, GitHub, Hugging Face, en annan telefon eller en app du väljer. Alla listas nedan.

## Det som stannar på telefonen

Projekt och inställningar sparas i appens privata lagring. Du lägger till bilder med Androids bild- eller filväljare, eller genom att dela dem till appen; väljaren ger appen bara det du väljer. En bild som används som motiv eller bakgrund sparas som en ny bild, utan originalfilens dolda uppgifter (som GPS). Bakgrundsborttagningen körs på telefonen med en modell som ingår i appen. Ett stort motiv sparas också i full storlek, för att visa detaljer när telefonen hålls stilla; även där tas de dolda uppgifterna bort.

## Behörigheter

*   **Kamera:** för AR- och överlagringsvyn, för att fånga väggen och skanna en Link-kod.
*   **Plats (valfritt):** se nedan.
*   **Lagring:** bara på Android 9 och äldre, efterfrågas när du sparar en bild eller timelapse i galleriet.
*   **Internet och nätverksstatus:** för funktionerna nedan som använder nätverk.

## Plats och riktning

Appen ber om plats när du börjar fånga din Doodle i AR. Den fungerar utan. Tillåter du det sparar projektet var upptagningen gjordes (latitud, longitud, höjd och noggrannhet). Android hämtar det via Google Play-tjänster.

Projektet sparar också hur telefonen hölls, inklusive kompassriktningen.

**Dela projekt** och Link tar bort all plats ur kopian som skickas. Kompassriktningen och telefonens vinklar finns kvar.

## Google Play-tjänster för AR (ARCore)

Den här appen körs med [Google Play-tjänster för AR (ARCore)](https://play.google.com/store/apps/details?id=com.google.ar.core), som tillhandahålls av Google LLC och regleras av [Googles integritetspolicy](https://policies.google.com/privacy).

AR-läget använder ARCore på telefoner som stöder det. ARCore bearbetar kamerabilder och data från rörelsesensorer för att följa telefonen. Google uppger att det också samlar in:

*   identifieraren för ditt Google-konto om du är inloggad, annars en enhetsidentifierare;
*   prestanda- och diagnostikdata om appen, ARCore och telefonen;
*   vilka ARCore-funktioner appen använder.

Google uppger att uppgifterna används för att mäta användning och prestanda och förbättra AR, inte delas med tredje part och krypteras vid överföring. Se [vad ARCore samlar in](https://developers.google.com/ar/develop/play-safety-label) och [hur Google hanterar det](https://support.google.com/ar?p=how-google-play-services-for-ar-handles-your-data).

## Cloud Anchors (bara om du tillåter det)

Cloud Anchors lägger tillbaka väggens kanter på plats vid ett senare besök. Appen frågar första gången du markerar väggkanter. Innan du tillåter det skickas inget för detta.

För att möjliggöra den här sessionen behandlar Google sensordata (t.ex. kamera och plats). [Läs mer](https://support.google.com/ar?p=how-google-play-services-for-ar-handles-your-data).

*   **Vad som skickas:** bilddata av väggen från kameran, med telefonens läge i förhållande till den, när ankaret skapas och igen när appen letar efter det.
*   **Hur länge:** Google uppger att bilddata som laddas upp för att skapa ett ankare raderas inom 24 timmar. Google behåller ankaret som byggs av dem. Appen begär 1 dag.
*   **Ankarets ID** sparas i projektet och följer med kopior du delar.
*   **Stänga av:** Inställningar → Integritet → Cloud Anchors. Det stoppar fortsatt användning. Redan skapade ankare raderas inte, inte heller om du raderar ett projekt; appen har ingen knapp för det.
*   **Utomhus:** om du även har tillåtit exakt plats och telefonen stöder det slår appen på ARCores Geospatial-tjänst och byggnadsgeometri. Google behandlar din exakta plats och det kameran ser för att avgöra var väggen står på jorden, och uppger att platsen kan sparas i anonymiserad form för att förbättra tjänsterna. Positionen sparas i projektet; kopior som du delar eller skickar via Link innehåller den inte. Stänger du av Cloud Anchors stängs även detta av.

## Link (två telefoner)

Link kopplar ihop två telefoner direkt över samma wifi eller internetdelning. Anslutningen är krypterad och inget går via en server. Värden visar en QR-kod; den som skannar den kan gå med, så visa den bara för personer du litar på.

*   Värden skickar projektet (utan plats), sin Doodle och ändringar, och bilder från sin kamera om den andra telefonen vill se dem.
*   Den andra telefonen skickar sina ändringar. Den skickar också kamerabilder så att värden kan följa väggen bättre; det är på som standard. Stäng av det på den telefonen i Inställningar (**Link: använd även den här telefonens kamera**).
*   Den andra telefonen kan behålla en kopia av projektet.

## Delning och andra appar

Inget av detta sker utan att du gör det.

*   **Dela projekt** skapar en fil med bilder, Doodle, inställningar, kompassriktning och eventuellt ankar-ID, utan plats. Du väljer vart den går.
*   Exporterade bilder och timelapsevideor sparas i galleriet, där andra appar du tillåter kan se dem.
*   Verktyget **Stencil** kan skicka ditt motiv till den separata appen Stencil Artist. Stencil Artist och Graffux kan skicka tillbaka bilder eller projekt. De apparna har egna integritetsvillkor.
*   Länkar (som versionssidan eller en butikssida) öppnas i webbläsaren eller butiksappen.

## Kraschrapporter

Den utgivna appen laddar aldrig upp en kraschrapport. Efter en krasch erbjuder den **Dela rapport** nästa gång du öppnar den. Inget skickas om du inte använder den, och du väljer vart den går. Rapporten innehåller datum, telefonmodell, Android-version, appversion, felet och upp till 1 000 rader av appens egen logg, som kan innehålla filnamn och projektuppgifter. Appen skriver inte din plats i loggen.

Bara utvecklarversioner (debug) kan ladda upp rapporter, om utvecklaren slår på det och anger en GitHub-token. De blir **offentliga** ärenden på GitHub.

## Diagnostik

Slår du på **Diagnostik och automatiska skärmbilder** sparar appen skärmbilder (som kan visa kameravyn) och spårningsmätningar på telefonen. **Copy + share report** där kopierar textrapporten till urklipp och låter dig skicka den med filerna. Den innehåller telefonmodell och Android-version, och ingen plats.

## Uppdateringar och nedladdningar

*   **Uppdateringskontroll:** varje gång appen startar letar den efter en nyare version. Det går inte att stänga av. En installation från Google Play frågar Google Play, andra frågar GitHub. Inget om dina projekt skickas. Servern ser din IP-adress, som vid alla webbförfrågningar. Inget installeras om du inte väljer det.
*   **Linjeteckning:** slår du på Linjer (i versioner som har det) frågar appen innan den laddar ner en modell på cirka 34 MB från huggingface.co. Begäran innehåller inget om dig eller dina projekt; servern ser din IP-adress. Teckningen görs sedan på telefonen.

## Säkerhetskopior och ny telefon

Appens data utelämnas från Googles molnsäkerhetskopia. Byter du telefon med Androids överföring från enhet till enhet (Android 12 och senare) kopieras projekten, med sina platser, och inställningarna.

## Lagring och radering

Det som finns på telefonen ligger kvar tills du raderar projektet, rensar appens data eller avinstallerar appen. Exporterade filer i galleriet, delade kopior och kopior på en ihopkopplad telefon tas inte bort av det. Vi har inget att radera, utöver det du skickar till oss, till exempel en rapport på GitHub.

## Säkerhet

Inget sätt att lagra eller skicka data är helt säkert, och vi kan inte garantera det.

## Barn

Appen riktar sig inte till barn under 13 år och vi samlar inte medvetet in personuppgifter från dem. Är du förälder eller vårdnadshavare och tror att ditt barn har skickat personuppgifter till oss, kontakta oss så raderar vi det vi har.

## Ändringar

Vi kan uppdatera den här policyn. Ändringar publiceras på den här sidan med nytt datum.

## Kontakt

Frågor eller förslag: https://github.com/HereLiesAz/GraffitiXR/issues
