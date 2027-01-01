# Personvernerklæring for GraffitiXR

**Sist oppdatert:** 2026-12-30

**Gjelder fra:** 2026-12-30

HereLiesAZ har laget GraffitiXR. Appen er gratis, og kildekoden er tilgjengelig for innsyn (source-available). Denne siden forteller hva appen gjør med opplysningene dine.

## Kort fortalt

*   Ingen konto, ingen annonser, ingen egen analyse og ingen egen server.
*   Vi mottar verken bildene, prosjektene eller posisjonen din, med mindre du selv sender dem til oss.
*   Noen funksjoner sender data til Google, GitHub, Hugging Face, en annen telefon eller en app du velger. Alle står nedenfor.

## Det som blir på telefonen

Prosjekter og innstillinger lagres i appens private lagring. Du legger til bilder med Androids bilde- eller filvelger, eller ved å dele dem til appen; velgeren gir appen bare det du velger. Et bilde som brukes som motiv eller bakgrunn, lagres som et nytt bilde uten de skjulte opplysningene (som GPS) fra originalfilen. Bakgrunnsfjerning skjer på telefonen, med en modell som følger med appen. Et stort motiv beholdes også i full størrelse, for å vise detaljer når telefonen holdes i ro; skjulte detaljer fjernes også fra det.

## Tillatelser

*   **Kamera:** til AR- og overleggsvisning, opptak av veggen og skanning av en Link-kode.
*   **Posisjon (valgfritt):** se nedenfor.
*   **Lagring:** bare på Android 9 og eldre, spurt om når du lagrer et bilde eller en timelapse i galleriet.
*   **Internett og nettverksstatus:** til funksjonene nedenfor som bruker nettverk.

## Posisjon og retning

Appen ber om posisjon når du begynner å fange Doodle-en din i AR. Den virker uten. Tillater du det, lagrer prosjektet hvor opptaket ble gjort (breddegrad, lengdegrad, høyde og nøyaktighet). Android henter dette via Google Play-tjenester.

Prosjektet lagrer også hvordan telefonen ble holdt, inkludert kompassretningen.

**Del prosjekt** og Link fjerner all posisjon fra kopien som sendes. Kompassretning og telefonvinkler blir med.

## Google Play-tjenester for AR (ARCore)

Denne appen kjører på [Google Play-tjenester for AR (ARCore)](https://play.google.com/store/apps/details?id=com.google.ar.core), som leveres av Google LLC og er underlagt [Googles personvernregler](https://policies.google.com/privacy).

AR-modus bruker ARCore på telefoner som støtter det. ARCore behandler kamerabilder og data fra bevegelsessensorene for å følge telefonen. Google opplyser at det også samler inn:

*   identifikatoren for Google-kontoen din hvis du er logget på, ellers en enhetsidentifikator;
*   ytelses- og diagnosedata om appen, ARCore og telefonen;
*   hvilke ARCore-funksjoner appen bruker.

Google opplyser at dataene brukes til å måle bruk og ytelse og forbedre AR, ikke deles med tredjeparter og krypteres under overføring. Se [hva ARCore samler inn](https://developers.google.com/ar/develop/play-safety-label) og [hvordan Google behandler det](https://support.google.com/ar?p=how-google-play-services-for-ar-handles-your-data).

## Cloud Anchors (bare hvis du tillater det)

Cloud Anchors setter veggkantene tilbake på plass ved et senere besøk. Appen spør første gang du markerer veggkanter. Før du tillater det, sendes ingenting til dette.

For å muliggjøre denne økten behandler Google sensordata (f.eks. kamera og posisjon). [Les mer](https://support.google.com/ar?p=how-google-play-services-for-ar-handles-your-data).

*   **Hva som sendes:** bildedata av veggen fra kameraet, med telefonens posisjon i forhold til den, når ankeret lages og igjen når appen leter etter det.
*   **Hvor lenge:** Google opplyser at bildedataene som lastes opp for å lage et anker, slettes innen 24 timer. Google beholder ankeret som bygges av dem. Appen ber om 1 dag.
*   **Anker-ID-en** lagres i prosjektet og følger med kopier du deler.
*   **Slå av:** Innstillinger → Personvern → Cloud Anchors. Det stopper videre bruk. Ankere som allerede er laget, slettes ikke, heller ikke ved å slette et prosjekt; appen har ingen knapp for det.
*   **Utendørs:** hvis du også har tillatt nøyaktig posisjon og telefonen støtter det, slår appen på ARCores Geospatial-tjeneste og bygningsgeometri. Google behandler den nøyaktige posisjonen din og det kameraet ser for å finne hvor veggen står på jorden, og opplyser at posisjonen kan beholdes i anonymisert form for å forbedre tjenestene. Posisjonen lagres i prosjektet; kopier du deler eller sender over Link inneholder den ikke. Når du slår av Cloud Anchors, slås dette også av.

## Link (to telefoner)

Link kobler to telefoner direkte over samme Wi-Fi eller delt internett. Forbindelsen er kryptert, og ingenting går via en server. Verten viser en QR-kode; alle som skanner den, kan bli med, så vis den bare til folk du stoler på.

*   Verten sender prosjektet (uten posisjon), Doodle-en og endringer, og bilder fra kameraet sitt hvis den andre telefonen vil se det.
*   Den andre telefonen sender sine endringer. Den sender også kamerabilder så verten kan følge veggen bedre; dette er på som standard. Slå det av på den telefonen i Innstillinger (**Link: bruk også kameraet på denne telefonen**).
*   Den andre telefonen kan beholde en kopi av prosjektet.

## Deling og andre apper

Ingenting av dette skjer uten at du gjør det.

*   **Del prosjekt** lager en fil med bildene, Doodle-en, innstillingene, kompassretningen og eventuell anker-ID, uten posisjon. Du velger hvor den skal.
*   Eksporterte bilder og timelapse-videoer lagres i galleriet, der andre apper du tillater, kan se dem.
*   Verktøyet **Sjablong** kan sende motivet ditt til den separate appen Stencil Artist. Stencil Artist og Graffux kan sende bilder eller prosjekter tilbake. De appene har egne personvernvilkår.
*   Lenker (som utgivelsessiden eller en butikkside) åpnes i nettleseren eller butikkappen.

## Krasjrapporter

Den utgitte appen laster aldri opp en krasjrapport. Etter en krasj tilbyr den **Del rapport** neste gang du åpner den. Ingenting sendes uten at du bruker den, og du velger hvor den skal. Rapporten har dato, telefonmodell, Android-versjon, appversjon, feilen og inntil 1 000 linjer av appens egen logg, som kan inneholde filnavn og prosjektdetaljer. Appen skriver ikke posisjonen din i loggen.

Bare utviklerversjoner (debug) kan laste opp rapporter, hvis utvikleren slår det på og oppgir et GitHub-token. De blir **offentlige** saker på GitHub.

## Diagnostikk

Slår du på **Diagnostikk og automatiske skjermbilder**, lagrer appen skjermbilder (som kan vise kamerabildet) og sporingsmålinger på telefonen. **Copy + share report** der kopierer tekstrapporten til utklippstavlen og lar deg sende den med disse filene. Den inneholder telefonmodell og Android-versjon, og ingen posisjon.

## Oppdateringer og nedlastinger

*   **Oppdateringssjekk:** hver gang appen starter, ser den etter en nyere versjon. Det kan ikke slås av. En installasjon fra Google Play spør Google Play, andre spør GitHub. Ingenting om prosjektene dine sendes. Serveren ser IP-adressen din, som ved alle nettforespørsler. Ingenting installeres uten at du velger det.
*   **Strektegning:** slår du på Streker (i versjoner som har det), spør appen før den laster ned en modell på ca. 34 MB fra huggingface.co. Forespørselen inneholder ingenting om deg eller prosjektene dine; serveren ser IP-adressen din. Tegningen skjer deretter på telefonen.

## Sikkerhetskopi og ny telefon

Appens data er holdt utenfor Googles skysikkerhetskopi. Bytter du telefon med Androids overføring fra enhet til enhet (Android 12 og nyere), kopieres prosjektene, med posisjoner, og innstillingene.

## Oppbevaring og sletting

Det som ligger på telefonen, blir til du sletter prosjektet, sletter appdataene eller avinstallerer appen. Eksporterte filer i galleriet, delte kopier og kopier på en tilkoblet telefon fjernes ikke av dette. Vi har ingenting å slette, bortsett fra det du sender oss, som en rapport på GitHub.

## Sikkerhet

Ingen måte å lagre eller sende data på er helt sikker, og vi kan ikke garantere det.

## Barn

Appen retter seg ikke mot barn under 13 år, og vi samler ikke bevisst inn personopplysninger fra dem. Er du forelder eller foresatt og tror barnet ditt har sendt oss personopplysninger, ta kontakt, så sletter vi det vi har.

## Endringer

Vi kan oppdatere denne erklæringen. Endringer publiseres på denne siden med ny dato.

## Kontakt

Spørsmål eller forslag: https://github.com/HereLiesAz/GraffitiXR/issues
