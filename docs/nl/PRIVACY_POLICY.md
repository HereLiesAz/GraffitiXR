# Privacybeleid voor GraffitiXR

**Laatst bijgewerkt:** 2026-12-30

**Van kracht:** 2026-12-30

HereLiesAZ heeft GraffitiXR gemaakt. De app is gratis en de broncode is in te zien (source-available). Deze pagina zegt wat de app met je gegevens doet.

## Kort gezegd

*   Geen account, geen advertenties, geen eigen analyse en geen eigen server.
*   Wij ontvangen je afbeeldingen, projecten of locatie niet, tenzij je ze zelf naar ons stuurt.
*   Sommige functies sturen gegevens naar Google, GitHub, Hugging Face, een andere telefoon of een app die jij kiest. Ze staan hieronder allemaal.

## Wat op je telefoon blijft

Je projecten en instellingen staan in de privéopslag van de app. Afbeeldingen voeg je toe met de foto- of bestandskiezer van Android, of door ze met de app te delen; de kiezer geeft de app alleen wat je kiest. Een afbeelding die je als ontwerp of achtergrond gebruikt, wordt als nieuwe afbeelding opgeslagen, zonder de verborgen gegevens (zoals GPS) van het originele bestand. Achtergrondverwijdering gebeurt op je telefoon, met een model dat bij de app hoort. Een groot ontwerp wordt ook op volledige grootte bewaard, om details te tonen als de telefoon stilstaat; ook daaruit worden de verborgen gegevens verwijderd.

## Machtigingen

*   **Camera:** voor de AR- en overlayweergave, het vastleggen van je muur en het scannen van een Link-code.
*   **Locatie (optioneel):** zie hieronder.
*   **Opslag:** alleen op Android 9 en ouder, gevraagd als je een afbeelding of timelapse in je galerij opslaat.
*   **Internet en netwerkstatus:** voor de functies hieronder die een netwerk gebruiken.

## Locatie en richting

De app vraagt om je locatie als je in AR je Doodle begint vast te leggen. Zonder werkt het ook. Sta je het toe, dan bewaart het project waar de opname is gemaakt (breedtegraad, lengtegraad, hoogte en nauwkeurigheid). Android haalt dit op via Google Play-services.

Het project bewaart ook hoe de telefoon werd vastgehouden, inclusief de kompasrichting.

**Project delen** en Link halen elke locatie uit de kopie die ze versturen. De kompasrichting en de hoeken van de telefoon blijven erin.

## Google Play-services voor AR (ARCore)

Deze app werkt met [Google Play-services voor AR (ARCore)](https://play.google.com/store/apps/details?id=com.google.ar.core), geleverd door Google LLC en onderworpen aan het [privacybeleid van Google](https://policies.google.com/privacy).

De AR-modus gebruikt ARCore op telefoons die het ondersteunen. ARCore verwerkt camerabeelden en gegevens van bewegingssensoren om je telefoon te volgen. Volgens Google verzamelt het ook:

*   de identificatie van je Google-account als je bent ingelogd, anders een apparaat-ID;
*   prestatie- en diagnostische gegevens over de app, ARCore en je telefoon;
*   welke ARCore-functies de app gebruikt.

Volgens Google dienen deze om gebruik en prestaties te meten en AR te verbeteren, worden ze niet met derden gedeeld en versleuteld verzonden. Zie [wat ARCore verzamelt](https://developers.google.com/ar/develop/play-safety-label) en [hoe Google ermee omgaat](https://support.google.com/ar?p=how-google-play-services-for-ar-handles-your-data).

## Cloud Anchors (alleen als je het toestaat)

Cloud Anchors zet de randen van je muur bij een later bezoek terug op hun plek. De app vraagt het de eerste keer dat je muurranden markeert. Totdat je toestemt, wordt hiervoor niets verzonden.

Om deze sessie mogelijk te maken, verwerkt Google sensorgegevens (bijv. camera en locatie). [Meer informatie](https://support.google.com/ar?p=how-google-play-services-for-ar-handles-your-data).

*   **Wat wordt verzonden:** beeldgegevens van de muur uit de camera, met de positie van de telefoon ten opzichte ervan, bij het maken van het anker en opnieuw als de app het zoekt.
*   **Hoe lang:** volgens Google worden de beeldgegevens die voor een anker zijn geüpload binnen 24 uur verwijderd. Google bewaart het anker dat ervan is gemaakt. De app vraagt 1 dag.
*   **De ID van het anker** staat in het project en gaat mee met gedeelde kopieën.
*   **Uitzetten:** Instellingen → Privacy → Cloud Anchors. Dat stopt verder gebruik. Al gemaakte ankers worden niet verwijderd, ook niet door een project te wissen; de app heeft daar geen knop voor.
*   **Buiten:** als je ook precieze locatie hebt toegestaan en de telefoon het ondersteunt, zet de app de Geospatial-dienst en gebouwgeometrie van ARCore aan. Google verwerkt je precieze locatie en wat de camera ziet om te bepalen waar de muur op aarde staat, en geeft aan de locatie geanonimiseerd te kunnen bewaren om zijn diensten te verbeteren. Die positie wordt in het project opgeslagen; kopieën die je deelt of via Link verstuurt bevatten haar niet. Cloud Anchors uitzetten zet dit ook uit.

## Link (twee telefoons)

Link verbindt twee telefoons rechtstreeks via hetzelfde wifi-netwerk of een hotspot. De verbinding is versleuteld en niets gaat via een server. De host toont een QR-code; wie die scant kan meedoen, toon hem dus alleen aan mensen die je vertrouwt.

*   De host stuurt het project (zonder locatie), zijn Doodle en wijzigingen, en beelden van zijn camera als de andere telefoon die wil zien.
*   De andere telefoon stuurt zijn wijzigingen. Hij stuurt ook camerabeelden zodat de host beter kan volgen; dit staat standaard aan. Zet het op die telefoon uit bij Instellingen (**Link: ook de camera van deze telefoon gebruiken**).
*   De andere telefoon kan een kopie van het project houden.

## Delen en andere apps

Niets hiervan gebeurt zonder dat jij het doet.

*   **Project delen** maakt een bestand met je afbeeldingen, Doodle, instellingen, kompasrichting en eventueel anker-ID, zonder locatie. Jij kiest waar het heen gaat.
*   Geëxporteerde afbeeldingen en timelapsevideo's worden in je galerij opgeslagen, waar andere apps die je toestaat ze kunnen zien.
*   Het gereedschap **Stencil** kan je ontwerp naar de aparte app Stencil Artist sturen. Stencil Artist en Graffux kunnen afbeeldingen of projecten terugsturen. Die apps hebben eigen privacyvoorwaarden.
*   Links (zoals de releasepagina of een winkelpagina) openen in je browser of winkel-app.

## Crashrapporten

De uitgebrachte app uploadt nooit een crashrapport. Na een crash biedt hij bij de volgende start **Rapport delen** aan. Zonder dat wordt niets verzonden, en jij kiest waar het heen gaat. Het rapport bevat datum, telefoonmodel, Android-versie, appversie, de fout en tot 1.000 regels van het eigen logboek van de app, met mogelijk bestandsnamen en projectdetails. De app schrijft je locatie niet in het logboek.

Alleen ontwikkelaarsversies (debug) kunnen rapporten uploaden, als de ontwikkelaar dat aanzet en een GitHub-token invoert. Die worden **openbare** issues op GitHub.

## Diagnostiek

Zet je **Diagnostiek en automatische schermafbeeldingen** aan, dan bewaart de app op je telefoon schermafbeeldingen (die je camerabeeld kunnen tonen) en trackingmetingen. **Copy + share report** daar kopieert het tekstrapport naar het klembord en laat je het met die bestanden versturen. Het bevat je telefoonmodel en Android-versie, en geen locatie.

## Updates en downloads

*   **Updatecontrole:** bij elke start zoekt de app naar een nieuwere versie. Dat kun je niet uitzetten. Een installatie via Google Play vraagt Google Play, andere vragen GitHub. Niets over je projecten wordt verzonden. De server ziet je IP-adres, zoals bij elk webverzoek. Er wordt niets geïnstalleerd tenzij jij dat kiest.
*   **Lijntekening:** zet je Lijnen aan (in versies die dat hebben), dan vraagt de app eerst of hij een model van ongeveer 34 MB van huggingface.co mag downloaden. Het verzoek bevat niets over jou of je projecten; de server ziet je IP-adres. Het tekenen gebeurt daarna op je telefoon.

## Back-ups en nieuwe telefoons

De gegevens van de app blijven buiten de Google-cloudback-up. Stap je over op een nieuwe telefoon met de apparaat-naar-apparaatoverdracht van Android (Android 12 en nieuwer), dan worden je projecten, met locaties, en instellingen gekopieerd.

## Bewaren en verwijderen

Wat op je telefoon staat blijft tot je het project verwijdert, de appgegevens wist of de app verwijdert. Geëxporteerde bestanden in je galerij, gedeelde kopieën en kopieën op een gekoppelde telefoon verdwijnen daarmee niet. Wij hebben niets te verwijderen, behalve wat je ons stuurt, zoals een rapport op GitHub.

## Beveiliging

Geen enkele manier van bewaren of verzenden is volledig veilig, en we kunnen dat niet garanderen.

## Kinderen

De app is niet bedoeld voor kinderen onder de 13 en we verzamelen niet bewust persoonsgegevens van hen. Ben je ouder of voogd en denk je dat je kind ons persoonsgegevens heeft gestuurd, neem dan contact op; we verwijderen wat we hebben.

## Wijzigingen

We kunnen dit beleid bijwerken. Wijzigingen verschijnen op deze pagina met een nieuwe datum.

## Contact

Vragen of suggesties: https://github.com/HereLiesAz/GraffitiXR/issues
