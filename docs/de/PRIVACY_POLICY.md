# Datenschutzerklärung für GraffitiXR

**Zuletzt aktualisiert:** 2026-12-25

HereLiesAZ hat die GraffitiXR-App als Source-Available-App entwickelt (Details zu den Lizenzbedingungen siehe die LICENSE-Datei und docs/LICENSING.md im Repository). Dieser DIENST wird von HereLiesAZ kostenlos zur Verfügung gestellt und ist für die Nutzung im Ist-Zustand vorgesehen.

Diese Seite dient dazu, Besucher über unsere Richtlinien bezüglich der Erfassung, Verwendung und Offenlegung personenbezogener Daten zu informieren, falls sich jemand entscheidet, unseren Dienst zu nutzen.

Wenn Sie sich entscheiden, unseren Dienst zu nutzen, stimmen Sie der Erfassung und Nutzung von Informationen im Zusammenhang mit dieser Richtlinie zu. Die von uns erfassten personenbezogenen Daten werden zur Bereitstellung und Verbesserung des Dienstes verwendet. Wir werden Ihre Daten nur wie in dieser Datenschutzerklärung beschrieben verwenden oder an Dritte weitergeben.

## Erfassung und Nutzung von Informationen

Für ein besseres Erlebnis können wir bei der Nutzung unseres Dienstes verlangen, dass Sie uns bestimmte personenbezogene Daten zur Verfügung stellen, einschließlich, aber nicht beschränkt auf:

*   **Kameradaten:** Die App benötigt Zugriff auf die Kamera Ihres Geräts, um die Augmented-Reality-Ansicht (AR), den Overlay-Modus und die Aufnahme von Bildern für Projektziele anzuzeigen. Kameradaten werden lokal auf Ihrem Gerät verarbeitet und nicht an unsere Server übertragen, es sei denn, Sie entscheiden sich ausdrücklich dafür, eine Projektdatei zu teilen. Im AR-Modus ist in zwei Fällen Google beteiligt: ARCore verarbeitet Kameradaten, um das Gerät zu verfolgen, und Cloud Anchors senden visuelle Merkmalsdaten Ihrer Wand an Google (siehe „Cloud Anchors“ unten).
*   **Speicher / Fotos:** Die App fordert keine Speicherberechtigung an. Bilder, die Sie hinzufügen, kommen über die Fotoauswahl oder Dateiauswahl des Android-Systems, die der App nur Zugriff auf die von Ihnen gewählte Datei geben. Projekte werden im privaten Speicher der App gespeichert, exportierte Bilder in der Fotogalerie Ihres Geräts.
*   **Standortdaten (Optional):** Die App fragt nur dann nach der Standortberechtigung, wenn Sie mit der Aufnahme eines AR-Ziels beginnen. Wenn Sie sie erteilen, speichert der Aufnahmedatensatz dieses Ziels, wo es aufgenommen wurde (Breitengrad, Längengrad, Höhe und Genauigkeit). Er wird lokal in der Projektdatei gespeichert und verlässt Ihr Gerät nur, wenn Sie diese Projektdatei selbst teilen oder exportieren. Link (eine Sitzung mit einem zweiten Gerät teilen) sendet ihn nie: Das andere Gerät erhält das Projekt ohne jede Standortangabe.

## Absturzberichte

Die veröffentlichte App lädt nie einen Absturzbericht hoch. Wenn sie abstürzt oder sich von einem internen Fehler erholt, wird ein Bericht in eine temporäre Datei auf Ihrem Gerät geschrieben, und beim nächsten Öffnen bietet ein Dialog **Bericht teilen** an. Nichts wird gesendet, solange Sie das nicht nutzen, und Sie wählen, wohin er geht (E-Mail, Chat usw.).

Der Bericht enthält:

*   ob der Absturz fatal war (die App wurde beendet) oder abgefangen wurde (die App lief weiter);
*   Datum und Uhrzeit des Absturzes;
*   Hersteller und Modell Ihres Geräts sowie Ihre Android-Version;
*   den Versionsnamen der App;
*   den Stacktrace der Ausnahme; und
*   bis zu die letzten 1.000 Zeilen der Logcat-Ausgabe der App selbst (beschränkt auf den Prozess dieser App — keine systemweiten Logs).

Nur Entwickler-Builds (Debug) haben zusätzlich einen optionalen Upload unter **Einstellungen > Absturzberichte** (standardmäßig aus; dafür ist ein von Ihnen selbst eingegebenes GitHub-Token nötig). Ist er aktiviert, wird der Bericht als **öffentliches Issue** auf github.com/HereLiesAz/GraffitiXR eingereicht und ist für jeden sichtbar.

## Dienstleister

Wir können Drittunternehmen und -personen aus folgenden Gründen beschäftigen:

*   Um unseren Dienst zu erleichtern;
*   Um den Dienst in unserem Namen bereitzustellen;
*   Um dienstbezogene Dienstleistungen zu erbringen; oder
*   Um uns bei der Analyse der Nutzung unseres Dienstes zu unterstützen.

Die Motivfreistellung (Hintergrundentfernung) nutzt **U²-Net**, ein in die App eingebautes Modell, vollständig auf Ihrem Gerät. Dafür wird nichts heruntergeladen, und kein Bild verlässt das Gerät.

Gezeichnete **Linien** verwenden zwei weitere Modelle (Informative Drawings, zusammen etwa 34 MB), die nicht in der App enthalten sind. Wenn Sie Linien zum ersten Mal einschalten oder beim Malen „Lernen“ öffnen, fragt die App; stimmen Sie zu, werden sie von huggingface.co heruntergeladen. Die Anfragen enthalten nichts über Sie oder Ihre Projekte; wie bei jeder Webanfrage sieht der Server Ihre IP-Adresse. Danach laufen sie vollständig auf Ihrem Gerät, offline.

Auf unterstützten Geräten läuft der AR-Modus mit **Google Play-Dienste für AR (ARCore)**, bereitgestellt von Google LLC und geregelt durch die [Datenschutzerklärung von Google](https://policies.google.com/privacy). ARCore verarbeitet Kamerabilder und Bewegungssensordaten, um das Gerät zu verfolgen; was es erhebt, steht in Googles [ARCore-Datenschutzanforderungen](https://developers.google.com/ar/develop/privacy-requirements). Auf Geräten ohne ARCore nutzt die App ihr eigenes Tracking, und ARCore ist nie beteiligt.

## Cloud Anchors

Auf Geräten, deren ARCore Cloud Anchors unterstützt, hostet die App einen ARCore-**Cloud Anchor**, sobald Sie die Kanten Ihrer Wand markiert haben (**Flächenumriss**) und AR einen verlässlichen Anker hat, damit die Kanten bei einem späteren Besuch wieder an ihrer Stelle erscheinen. Beim Hosten werden visuelle Merkmalsdaten dieser Wand aus dem Kamerabild an Google gesendet. Wenn Sie ein Projekt mit gehostetem Anker erneut öffnen, lässt die App ARCore ihn auflösen, wobei wieder visuelle Daten der Kamera an Google gesendet werden.

Nichts davon geschieht, bevor Sie es erlauben. Die App fragt beim ersten Markieren von Wandkanten, und unter **Einstellungen → Datenschutz → Cloud Anchors** können Sie es jederzeit wieder ausschalten. Die App fordert eine Aufbewahrung des Ankers für 1 Tag an, bei Builds mit ARCore-API-Schlüssel für 365 Tage, und speichert die Anker-ID in der Projektdatei. Siehe Googles [ARCore-Datenschutzanforderungen](https://developers.google.com/ar/develop/privacy-requirements) und [Datenschutzerklärung](https://policies.google.com/privacy).

## Updates

Die App sucht beim Start nach einer neueren Version; das lässt sich in den Einstellungen nicht abschalten. Eine Installation aus Google Play fragt Google Play über dessen In-App-Update-API. Jede andere Installation ruft die öffentliche Release-Liste dieses Projekts bei GitHub ab (api.github.com). Die Anfrage enthält nichts über Ihre Projekte; wie bei jeder Web-Anfrage sieht der Server Ihre IP-Adresse. Gibt es eine neuere Version, zeigt die App einen Dialog; heruntergeladen oder installiert wird nichts, solange Sie nicht selbst dorthin gehen.

Die Einstellungen haben außerdem den Eintrag **Release-Seite öffnen**, der github.com/HereLiesAz/GraffitiXR/releases in Ihrem Browser öffnet.

## Sicherheit

Wir schätzen Ihr Vertrauen in die Bereitstellung Ihrer persönlichen Daten und bemühen uns daher, diese mit kommerziell akzeptablen Mitteln zu schützen. Denken Sie jedoch daran, dass keine Methode der Übertragung über das Internet oder der elektronischen Speicherung zu 100 % sicher und zuverlässig ist und wir ihre absolute Sicherheit nicht garantieren können.

## Links zu anderen Websites

Dieser Dienst kann Links zu anderen Websites enthalten. Wenn Sie auf einen Link eines Drittanbieters klicken, werden Sie zu dieser Website weitergeleitet. Beachten Sie, dass diese externen Websites nicht von uns betrieben werden. Daher raten wir Ihnen dringend, die Datenschutzerklärungen dieser Websites zu lesen. Wir haben keine Kontrolle über und übernehmen keine Verantwortung für die Inhalte, Datenschutzrichtlinien oder Praktiken von Websites oder Diensten Dritter.

## Datenschutz von Kindern

Diese Dienste richten sich nicht an Personen unter 13 Jahren. Wir erfassen nicht wissentlich personenbezogene Daten von Kindern unter 13 Jahren. Falls wir feststellen, dass ein Kind unter 13 Jahren uns personenbezogene Daten zur Verfügung gestellt hat, löschen wir diese sofort von unseren Servern. Wenn Sie ein Elternteil oder Vormund sind und wissen, dass Ihr Kind uns personenbezogene Daten zur Verfügung gestellt hat, kontaktieren Sie uns bitte, damit wir die notwendigen Maßnahmen ergreifen können.

## Änderungen an dieser Datenschutzerklärung

Wir können unsere Datenschutzerklärung von Zeit zu Zeit aktualisieren. Daher wird Ihnen empfohlen, diese Seite regelmäßig auf Änderungen zu überprüfen. Wir werden Sie über Änderungen informieren, indem wir die neue Datenschutzerklärung auf dieser Seite veröffentlichen.

Diese Richtlinie ist gültig ab dem 01.01.2024.

## Kontaktiere uns

Wenn Sie Fragen oder Anregungen zu unserer Datenschutzerklärung haben, zögern Sie nicht, uns unter https://github.com/HereLiesAz/GraffitiXR/issues zu kontaktieren.

---
*Dokumentation aktualisiert am 2026-09-04: "Open-Source" auf "Source-Available" korrigiert (siehe LICENSE / docs/LICENSING.md) und den Platzhalter für die Kontakt-E-Mail durch den echten Issue-Link des Repositorys ersetzt. Vorheriges Update: 2026-03-17.*

*Dokumentation aktualisiert am 2026-09-22: den Abschnitt „Protokolldaten" korrigiert, der Absturzdaten als automatisch und ohne Zustimmung erfasst beschrieb — tatsächlich erfordert die App eine ausdrückliche Zustimmung (Einstellungen > Absturzberichte, standardmäßig deaktiviert), bevor ein Absturzbericht das Gerät verlässt, und der Bericht wird als öffentliches GitHub-Issue eingereicht, nicht an „unsere Server" gesendet. Der bestehenden GitHub-API-Update-Prüfung wurde ein eigener Abschnitt gegeben, der klarstellt, dass sie benutzerausgelöst ist (Schaltfläche „Nach Updates suchen" in den Einstellungen), nicht automatisch.*

*Dokumentation aktualisiert am 2026-12-25: Hosten und Auflösen von ARCore Cloud Anchors offengelegt; die Abschnitte zu Updates (die App prüft beim Start) und Absturzberichten (Release-Builds laden nie hoch) korrigiert.*

*Aktualisiert am 2026-12-29: Cloud Anchors sind jetzt ausgeschaltet, bis Sie sie erlauben.*
