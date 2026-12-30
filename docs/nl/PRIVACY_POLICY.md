# Privacybeleid voor GraffitiXR

**Laatst bijgewerkt:** 2026-12-25

HereLiesAZ heeft de GraffitiXR-app gebouwd als een source-available app (zie de LICENSE en docs/LICENSING.md van de repository voor de voorwaarden). Deze DIENST wordt kosteloos door HereLiesAZ geleverd en is bedoeld voor gebruik zoals deze is.

Deze pagina wordt gebruikt om bezoekers te informeren over ons beleid met betrekking tot het verzamelen, gebruiken en openbaar maken van persoonlijke informatie als iemand besluit onze service te gebruiken.

Als u ervoor kiest om onze Dienst te gebruiken, gaat u akkoord met het verzamelen en gebruiken van informatie met betrekking tot dit beleid. De Persoonlijke Informatie die wij verzamelen wordt gebruikt voor het leveren en verbeteren van de Dienst. We zullen uw informatie met niemand gebruiken of delen, behalve zoals beschreven in dit privacybeleid.

## Informatieverzameling en -gebruik

Voor een betere ervaring tijdens het gebruik van onze Service kunnen we van u verlangen dat u ons bepaalde persoonlijk identificeerbare informatie verstrekt, inclusief maar niet beperkt tot:

*   **Cameragegevens:** De app heeft toegang tot de camera van uw apparaat nodig om de Augmented Reality (AR)-weergave en de overlay-modus weer te geven en om afbeeldingen vast te leggen voor projectdoelen. Cameragegevens worden lokaal op uw apparaat verwerkt en worden niet naar onze servers verzonden, tenzij u er expliciet voor kiest om een ​​projectbestand te delen. In de AR-modus is Google in twee gevallen betrokken: ARCore verwerkt cameragegevens om het apparaat te volgen, en Cloud Anchors sturen visuele kenmerkgegevens van uw muur naar Google (zie ‘Cloud Anchors’ hieronder).
*   **Opslag / Foto's:** De app vraagt geen opslagrechten. Afbeeldingen die u toevoegt komen via de foto- of bestandskiezer van het Android-systeem, die de app alleen toegang geven tot het bestand dat u kiest. Projecten worden opgeslagen in de privéopslag van de app en geëxporteerde afbeeldingen in de fotogalerij van uw apparaat.
*   **Locatiegegevens (optioneel):** De app vraagt alleen om locatietoestemming wanneer u begint met het vastleggen van een AR-doel. Als u die geeft, slaat het vastlegrecord van dat doel op waar het is vastgelegd (breedtegraad, lengtegraad, hoogte en nauwkeurigheid). Dit wordt lokaal in het projectbestand opgeslagen en verlaat uw apparaat alleen als u dat projectbestand zelf deelt of exporteert. Link (een sessie delen met een tweede apparaat) verstuurt ze nooit: het andere apparaat ontvangt het project zonder enige locatie.

## Crashrapporten

De uitgebrachte app uploadt nooit een crashrapport. Als de app crasht of herstelt van een interne fout, wordt een rapport naar een tijdelijk bestand op uw apparaat geschreven, en bij de volgende start biedt een dialoog **Rapport delen** aan. Er wordt niets verstuurd tenzij u dat gebruikt, en u kiest waar het heen gaat (e-mail, chat enz.).

Het rapport bevat:

*   of de crash fataal was (de app werd afgesloten) of hersteld (opgevangen en de app bleef draaien);
*   de datum en tijd van de crash;
*   de fabrikant en het model van uw apparaat, en uw Android-versie;
*   de versienaam van de app;
*   de stack trace van de uitzondering; en
*   maximaal de laatste 1.000 regels van de eigen logcat-uitvoer van de app (beperkt tot het proces van deze app — geen systeembrede logs).

Alleen ontwikkelaarsbuilds (debug) hebben daarnaast een optionele upload onder **Instellingen > Crashrapporten** (standaard uit, en er is een GitHub-token nodig dat u zelf invoert). Als die aanstaat, wordt het rapport als **openbaar issue** ingediend op github.com/HereLiesAz/GraffitiXR, zichtbaar voor iedereen.

## Dienstverleners

We kunnen om de volgende redenen externe bedrijven en personen in dienst nemen:

*   Om onze Dienst te vergemakkelijken;
*   Om de Dienst namens ons te verlenen;
*   Om Servicegerelateerde diensten uit te voeren; of
*   Om ons te helpen analyseren hoe onze Dienst wordt gebruikt.

Onderwerpisolatie (achtergrondverwijdering) gebruikt **U²-Net**, een model dat in de app is ingebouwd, volledig op uw apparaat. Er wordt niets voor gedownload en geen enkele afbeelding verlaat het apparaat.

Getekende **Lijnen** gebruiken nog twee modellen (Informative Drawings, samen ongeveer 34 MB) die niet in de app zitten. De eerste keer dat u Lijnen aanzet, of tijdens het schilderen Leren opent, vraagt de app het; als u instemt, worden ze van huggingface.co gedownload. De verzoeken bevatten niets over u of uw projecten; zoals bij elk webverzoek ziet de server uw IP-adres. Daarna draaien ze volledig op uw apparaat, offline.

Op apparaten die het ondersteunen, draait de AR-modus op **Google Play-services voor AR (ARCore)**, geleverd door Google LLC en vallend onder het [privacybeleid van Google](https://policies.google.com/privacy). ARCore verwerkt camerabeelden en gegevens van bewegingssensoren om het apparaat te volgen; zie Google's [privacyvereisten voor ARCore](https://developers.google.com/ar/develop/privacy-requirements) voor wat het verzamelt. Op apparaten zonder ARCore gebruikt de app zijn eigen tracking en komt ARCore er nooit aan te pas.

## Cloud Anchors

Op apparaten waarvan ARCore Cloud Anchors ondersteunt, host de app een ARCore-**Cloud Anchor** zodra u de randen van uw muur hebt gemarkeerd (**Oppervlakteomtrek**) en AR een betrouwbaar anker heeft, zodat de randen bij een later bezoek weer op hun plaats komen. Bij het hosten worden visuele kenmerkgegevens van die muur, uit het camerabeeld, naar Google gestuurd. Als u een project met een gehost anker opnieuw opent, vraagt de app ARCore het op te lossen, waarbij opnieuw visuele cameragegevens naar Google gaan.

Niets hiervan gebeurt totdat u het toestaat. De app vraagt het de eerste keer dat u muurranden markeert, en via **Instellingen → Privacy → Cloud Anchors** zet u het op elk moment weer uit. De app vraagt om het anker 1 dag te bewaren, of 365 dagen in builds met een ARCore-API-sleutel, en slaat de anker-ID op in het projectbestand. Zie Google's [privacyvereisten voor ARCore](https://developers.google.com/ar/develop/privacy-requirements) en [privacybeleid](https://policies.google.com/privacy).

## Updates

De app controleert bij het opstarten op een nieuwere versie; geen instelling zet dit uit. Een installatie uit Google Play vraagt het aan Google Play via de in-app-update-API. Elke andere installatie vraagt de openbare releaselijst van dit project op bij GitHub (api.github.com). Het verzoek bevat niets over uw projecten; zoals bij elk webverzoek ziet de server uw IP-adres. Als er een nieuwere versie is, toont de app een dialoog, en er wordt niets gedownload of geïnstalleerd tenzij u er zelf heen gaat.

Het instellingenscherm heeft ook het item **Open de releasepagina**, dat github.com/HereLiesAz/GraffitiXR/releases in uw browser opent.

## Beveiliging

Wij waarderen uw vertrouwen bij het verstrekken van uw persoonlijke gegevens aan ons en daarom streven wij ernaar commercieel aanvaardbare middelen te gebruiken om deze te beschermen. Maar onthoud dat geen enkele methode van verzending via internet of elektronische opslag 100% veilig en betrouwbaar is, en we kunnen de absolute veiligheid ervan niet garanderen.

## Links naar andere sites

Deze Dienst kan links naar andere sites bevatten. Als u op een link van een derde partij klikt, wordt u naar die site geleid. Houd er rekening mee dat deze externe sites niet door ons worden beheerd. Daarom raden wij u ten zeerste aan om het privacybeleid van deze websites te raadplegen. Wij hebben geen controle over en aanvaarden geen verantwoordelijkheid voor de inhoud, het privacybeleid of de praktijken van sites of diensten van derden.

## Privacy van kinderen

Deze Services richten zich niet tot personen jonger dan 13 jaar. We verzamelen niet bewust persoonlijk identificeerbare informatie van kinderen jonger dan 13 jaar. Als we ontdekken dat een kind jonger dan 13 jaar ons persoonlijke informatie heeft verstrekt, verwijderen we deze onmiddellijk van onze servers. Als u een ouder of voogd bent en u weet dat uw kind ons persoonlijke gegevens heeft verstrekt, neem dan contact met ons op zodat wij de nodige acties kunnen ondernemen.

## Wijzigingen in dit privacybeleid

We kunnen ons privacybeleid van tijd tot tijd bijwerken. Daarom wordt u geadviseerd deze pagina regelmatig te controleren op eventuele wijzigingen. Wij zullen u op de hoogte stellen van eventuele wijzigingen door het nieuwe privacybeleid op deze pagina te plaatsen.

Dit beleid is van kracht vanaf 01-01-2024

## Neem contact met ons op

Als u vragen of suggesties heeft over ons privacybeleid, aarzel dan niet om contact met ons op te nemen via https://github.com/HereLiesAz/GraffitiXR/issues.


---
*Documentatie bijgewerkt op 2026-09-04: het onderdeel Loggegevens, dat crashgegevens beschreef als automatisch en zonder toestemming verzameld, is gecorrigeerd — de app vereist in werkelijkheid een expliciete opt-in (Instellingen > Crashrapporten, standaard uit) voordat er een crashrapport het apparaat verlaat, en het rapport wordt ingediend als een openbaar GitHub-issue, niet verzonden naar "onze servers". De bestaande melding over de GitHub-API-updatecontrole heeft nu een eigen sectie gekregen en is verduidelijkt als door de gebruiker geïnitieerd (de knop "Controleren op updates" in Instellingen), niet automatisch. Vorige update: 17-03-2026, tijdens het herontwerp van de website en de integratiefase van de stencilmodus.*

*Documentatie bijgewerkt op 2026-12-25: het hosten en oplossen van ARCore Cloud Anchors is vermeld; de onderdelen over updates (de app controleert bij het opstarten) en crashrapporten (uitgebrachte versies uploaden nooit) zijn gecorrigeerd.*

*Bijgewerkt op 2026-12-29: Cloud Anchors staan uit totdat u ze toestaat.*
