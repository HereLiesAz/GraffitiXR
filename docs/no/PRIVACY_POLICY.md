# Personvernerklæring for GraffitiXR

**Sist oppdatert:** 2026-12-25

HereLiesAZ bygde GraffitiXR-appen som en kildetilgjengelig app (source-available) (se LICENSE og docs/LICENSING.md i repositoriet for vilkårene). Denne TJENESTEN leveres av HereLiesAZ uten kostnad og er beregnet for bruk som den er.

Denne siden brukes til å informere besøkende om våre retningslinjer for innsamling, bruk og avsløring av personlig informasjon hvis noen bestemte seg for å bruke tjenesten vår.

Hvis du velger å bruke tjenesten vår, godtar du innsamling og bruk av informasjon i forhold til denne policyen. Personopplysningene vi samler inn brukes til å tilby og forbedre tjenesten. Vi vil ikke bruke eller dele informasjonen din med noen unntatt som beskrevet i denne personvernerklæringen.

## Informasjonsinnsamling og bruk

For en bedre opplevelse, mens du bruker tjenesten vår, kan vi kreve at du gir oss visse personlig identifiserbare opplysninger, inkludert men ikke begrenset til:

* **Kameradata:** Appen krever tilgang til enhetens kamera for å vise Augmented Reality (AR)-visningen, overleggsmodus og for å ta bilder for prosjektmål. Kameradata behandles lokalt på enheten din og overføres ikke til våre servere med mindre du eksplisitt velger å dele en prosjektfil. I AR-modus er Google involvert på to måter: ARCore behandler kameradata for å spore enheten, og Cloud Anchors sender visuelle kjennetegnsdata fra veggen din til Google (se «Cloud Anchors» nedenfor).
* **Lagring / Bilder:** Appen ber ikke om noen lagringstillatelse. Bilder du legger til kommer via Android-systemets bilde- eller filvelger, som bare gir appen tilgang til filen du velger. Prosjekter lagres i appens private lagring, og eksporterte bilder lagres i enhetens bildegalleri.
* **Stedsdata (valgfritt):** Appen ber om stedstillatelse bare når du begynner å ta opp et AR-mål. Hvis du gir den, lagrer opptaksposten for målet hvor det ble tatt (breddegrad, lengdegrad, høyde og nøyaktighet). Den lagres lokalt i prosjektfilen og forlater enheten bare hvis du selv deler eller eksporterer prosjektfilen. Link (dele en økt med en annen enhet) sender den aldri: den andre enheten får prosjektet uten noen posisjon.

## Krasjrapporter

Den utgitte appen laster aldri opp en krasjrapport. Hvis den krasjer eller gjenoppretter etter en intern feil, skrives en rapport til en midlertidig fil på enheten din, og neste gang du åpner appen tilbyr en dialog **Del rapport**. Ingenting sendes med mindre du bruker den, og du velger hvor den går (e-post, chat osv.).

Rapporten inneholder:

*   om krasjet var fatalt (appen ble drept) eller gjenopprettet (fanget opp, og appen fortsatte å kjøre);
*   dato og klokkeslett for krasjet;
*   enhetens produsent og modell, samt Android-versjonen din;
*   appens versjonsnavn;
*   unntakets stack trace; og
*   opptil de siste 1000 linjene av appens egen logcat-utdata (begrenset til denne appens prosess — ikke systemomfattende logger).

Bare utviklerbygg (debug) har i tillegg en valgfri opplasting under **Innstillinger > Krasjrapporter** (av som standard, og krever et GitHub-token du selv skriver inn). Når den er på, sendes rapporten inn som en **offentlig sak** på github.com/HereLiesAz/GraffitiXR, synlig for alle.

## Tjenesteleverandører

Vi kan ansette tredjepartsselskaper og enkeltpersoner på grunn av følgende årsaker:

* For å lette tjenesten vår;
* For å yte tjenesten på våre vegne;
* For å utføre tjenesterelaterte tjenester; eller
* For å hjelpe oss med å analysere hvordan tjenesten vår brukes.

Motivisolering (bakgrunnsfjerning) bruker **U²-Net**, en modell som er bygd inn i appen, helt på enheten din. Ingenting lastes ned for det, og ingen bilder forlater enheten.

Tegnede **Streker** bruker to modeller til (Informative Drawings, ca. 34 MB til sammen) som ikke følger med appen. Første gang du slår på Streker, eller åpner læringsmodus mens du maler, spør appen; sier du ja, lastes de ned fra huggingface.co. Forespørslene inneholder ingenting om deg eller prosjektene dine; som ved alle nettforespørsler ser serveren IP-adressen din. Deretter kjører de helt på enheten din, uten nett.

På enheter som støtter det, kjører AR-modus på **Google Play-tjenester for AR (ARCore)**, levert av Google LLC og underlagt [Googles personvernerklæring](https://policies.google.com/privacy). ARCore behandler kamerabilder og data fra bevegelsessensorene for å spore enheten; se Googles [personvernkrav for ARCore](https://developers.google.com/ar/develop/privacy-requirements) for hva det samler inn. På enheter uten ARCore bruker appen sin egen sporing, og ARCore er aldri involvert.

## Cloud Anchors

På enheter der ARCore støtter Cloud Anchors, lagrer appen et ARCore-**Cloud Anchor** i skyen når du har markert kantene på veggen (**Flateomriss**) og AR har et pålitelig anker, slik at kantene havner på samme sted ved et senere besøk. Lagringen sender visuelle kjennetegnsdata fra veggen, hentet fra kamerabildet, til Google. Når du åpner et prosjekt med et lagret anker på nytt, ber appen ARCore om å løse det opp, noe som igjen sender visuelle kameradata til Google.

Ingenting av dette skjer før du tillater det. Appen spør første gang du markerer veggkanter, og under **Innstillinger → Personvern → Cloud Anchors** kan du slå det av når som helst. Appen ber om at ankeret beholdes i 1 dag, eller 365 dager i bygg som har en ARCore API-nøkkel, og lagrer ankerets ID i prosjektfilen. Se Googles [personvernkrav for ARCore](https://developers.google.com/ar/develop/privacy-requirements) og [personvernerklæring](https://policies.google.com/privacy).

## Oppdateringer

Appen ser etter en nyere versjon når den starter, og ingen innstilling slår dette av. En installasjon fra Google Play spør Google Play gjennom oppdaterings-API-et i appen. Alle andre installasjoner henter prosjektets offentlige utgivelsesliste fra GitHub (api.github.com). Forespørselen inneholder ingenting om prosjektene dine; som ved alle nettforespørsler ser serveren IP-adressen din. Finnes det en nyere versjon, viser appen en dialog, og ingenting lastes ned eller installeres med mindre du selv velger å gå dit.

Innstillinger-skjermen har også valget **Åpne utgivelsessiden**, som åpner github.com/HereLiesAz/GraffitiXR/releases i nettleseren.

## Sikkerhet

Vi verdsetter din tillit til å gi oss din personlige informasjon, og derfor streber vi etter å bruke kommersielt akseptable midler for å beskytte den. Men husk at ingen metode for overføring over internett, eller metode for elektronisk lagring er 100 % sikker og pålitelig, og vi kan ikke garantere dens absolutte sikkerhet.

## Lenker til andre nettsteder

Denne tjenesten kan inneholde lenker til andre nettsteder. Hvis du klikker på en tredjepartslenke, blir du dirigert til dette nettstedet. Merk at disse eksterne sidene ikke drives av oss. Derfor anbefaler vi på det sterkeste at du leser personvernreglene til disse nettstedene. Vi har ingen kontroll over og påtar oss intet ansvar for innholdet, personvernreglene eller praksisen til tredjeparts nettsteder eller tjenester.

## Barns personvern

Disse tjenestene henvender seg ikke til noen under 13 år. Vi samler ikke bevisst inn personlig identifiserbar informasjon fra barn under 13. I tilfelle vi oppdager at et barn under 13 år har gitt oss personlig informasjon, sletter vi dette umiddelbart fra våre servere. Hvis du er forelder eller verge og du er klar over at barnet ditt har gitt oss personopplysninger, vennligst kontakt oss slik at vi kan gjøre nødvendige handlinger.

## Endringer i denne personvernerklæringen

Vi kan oppdatere vår personvernerklæring fra tid til annen. Derfor anbefales det å gå gjennom denne siden med jevne mellomrom for eventuelle endringer. Vi vil varsle deg om eventuelle endringer ved å legge ut den nye personvernerklæringen på denne siden.

Denne policyen trer i kraft fra 2024-01-01

## Kontakt oss

Hvis du har spørsmål eller forslag om personvernreglene våre, ikke nøl med å kontakte oss på https://github.com/HereLiesAz/GraffitiXR/issues.


---
*Dokumentasjonen ble oppdatert 2026-09-04: rettet avsnittet om krasjrapporter, som tidligere beskrev automatisk og ikke-samtykkebasert innsamling — appen krever faktisk et eksplisitt opt-in (Innstillinger > Krasjrapporter, av som standard) før noen krasjrapport forlater enheten, og rapporten sendes inn som en offentlig GitHub-sak, ikke til «våre servere». Ga den eksisterende GitHub API-oppdateringssjekken en egen seksjon og presiserte at den er brukerinitiert (knappen «Se etter oppdateringer» i Innstillinger), ikke automatisk. Fylte inn dato- og kontaktplassholdere. Forrige oppdatering: 2026-03-17, under redesign av nettstedet og integreringsfasen for sjablongmodus.*

*Dokumentasjonen ble oppdatert 2026-12-25: lagring og oppløsning av ARCore Cloud Anchors er opplyst; avsnittene om oppdateringer (appen sjekker ved oppstart) og krasjrapporter (utgitte versjoner laster aldri opp) er rettet.*

*Oppdatert 2026-12-29: Cloud Anchors er av til du tillater det.*
