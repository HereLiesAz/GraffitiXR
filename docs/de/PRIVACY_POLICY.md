# Datenschutzerklärung für GraffitiXR

**Zuletzt aktualisiert:** 2026-12-30

**Gültig ab:** 2026-12-30

HereLiesAZ hat GraffitiXR entwickelt. Die App ist kostenlos und ihr Quellcode ist einsehbar (source-available). Diese Seite sagt, was die App mit deinen Daten macht.

## Kurz gesagt

*   Kein Konto, keine Werbung, keine eigene Analyse und kein eigener Server.
*   Wir erhalten weder deine Bilder noch deine Projekte noch deinen Standort, außer du schickst sie uns selbst.
*   Einige Funktionen senden Daten an Google, GitHub, Hugging Face, ein anderes Telefon oder eine App, die du wählst. Alle stehen unten.

## Was auf deinem Telefon bleibt

Deine Projekte und Einstellungen liegen im privaten Speicher der App. Bilder fügst du über die Android-Foto- oder Dateiauswahl hinzu oder indem du sie an die App teilst; die Auswahl gibt der App nur das Gewählte. Ein Bild, das als Motiv oder Hintergrund dient, wird als neues Bild gespeichert, ohne die versteckten Angaben (etwa GPS) der Originaldatei. Die Hintergrundentfernung läuft auf deinem Telefon mit einem Modell, das Teil der App ist. Ein großes Motiv wird außerdem in voller Größe aufbewahrt, um Details zu zeigen, wenn das Handy ruhig steht; auch dabei werden die verborgenen Angaben entfernt.

## Berechtigungen

*   **Kamera:** für die AR- und Overlay-Ansicht, die Aufnahme deiner Wand und das Scannen eines Link-Codes.
*   **Standort (optional):** siehe unten.
*   **Speicher:** nur bei Android 9 und älter, abgefragt, wenn du ein Bild oder Zeitraffer in der Galerie speicherst.
*   **Internet und Netzwerkstatus:** für die Funktionen unten, die ein Netzwerk nutzen.

## Standort und Richtung

Die App fragt nach dem Standort, wenn du in AR mit der Aufnahme deines Doodles beginnst. Sie funktioniert auch ohne. Erlaubst du es, speichert das Projekt, wo aufgenommen wurde (Breite, Länge, Höhe und Genauigkeit). Android ermittelt das über die Google Play-Dienste.

Das Projekt speichert außerdem, wie das Telefon gehalten wurde, einschließlich der Kompassrichtung.

**Projekt teilen** und Link entfernen jeden Standort aus der gesendeten Kopie. Kompassrichtung und Haltewinkel bleiben darin.

## Google Play-Dienste für AR (ARCore)

Diese App nutzt [Google Play-Dienste für AR (ARCore)](https://play.google.com/store/apps/details?id=com.google.ar.core), die von Google LLC bereitgestellt werden und der [Google-Datenschutzerklärung](https://policies.google.com/privacy) unterliegen.

Der AR-Modus nutzt ARCore auf Telefonen, die es unterstützen. ARCore verarbeitet Kamerabilder und Bewegungssensordaten, um dein Telefon zu verfolgen. Laut Google erhebt es außerdem:

*   deine Google-Konto-Kennung, wenn du angemeldet bist, sonst eine Gerätekennung;
*   Leistungs- und Diagnosedaten zur App, zu ARCore und zu deinem Telefon;
*   welche ARCore-Funktionen die App nutzt.

Laut Google dienen diese Daten dazu, Nutzung und Leistung zu messen und AR zu verbessern; sie werden nicht an Dritte weitergegeben und verschlüsselt übertragen. Siehe [was ARCore erhebt](https://developers.google.com/ar/develop/play-safety-label) und [wie Google damit umgeht](https://support.google.com/ar?p=how-google-play-services-for-ar-handles-your-data).

## Cloud Anchors (nur wenn du es erlaubst)

Cloud Anchors setzen deine Wandkanten bei einem späteren Besuch wieder an ihren Platz. Die App fragt, wenn du zum ersten Mal Wandkanten markierst. Bis du zustimmst, wird dafür nichts gesendet.

Um diese Sitzung zu ermöglichen, verarbeitet Google Sensordaten (z. B. Kamera und Standort). [Mehr erfahren](https://support.google.com/ar?p=how-google-play-services-for-ar-handles-your-data).

*   **Was gesendet wird:** Bilddaten der Wand aus der Kamera und die Position des Telefons dazu, beim Erstellen des Ankers und erneut, wenn die App ihn sucht.
*   **Wie lange:** Laut Google werden die beim Erstellen hochgeladenen Bilddaten innerhalb von 24 Stunden gelöscht. Den daraus gebauten Anker behält Google. Die App fragt 1 Tag an.
*   **Die Anker-ID** wird im Projekt gespeichert und geht mit geteilten Kopien mit.
*   **Ausschalten:** Einstellungen → Datenschutz → Cloud Anchors. Das beendet die weitere Nutzung. Bereits erstellte Anker werden dadurch nicht gelöscht, auch nicht durch Löschen eines Projekts; die App hat dafür keine Schaltfläche.
*   **Im Freien:** Wenn du auch den genauen Standort erlaubt hast und das Telefon es unterstützt, schaltet die App den Geospatial-Dienst und die Gebäudegeometrie von ARCore ein. Google verarbeitet deinen genauen Standort und das Kamerabild, um zu bestimmen, wo die Wand auf der Erde steht, und gibt an, den Standort anonymisiert speichern zu können, um seine Dienste zu verbessern. Diese Position wird im Projekt gespeichert; geteilte oder über Link gesendete Kopien enthalten sie nicht. Wenn du Cloud Anchors ausschaltest, ist auch dies aus.

## Link (zwei Telefone)

Link verbindet zwei Telefone direkt über dasselbe WLAN oder einen Hotspot. Die Verbindung ist verschlüsselt, nichts läuft über einen Server. Der Host zeigt einen QR-Code; wer ihn scannt, kann beitreten. Zeig ihn nur Leuten, denen du vertraust.

*   Der Host sendet das Projekt (ohne Standort), sein Doodle und Änderungen sowie Bilder seiner Kameraansicht, wenn das andere Telefon sie sehen will.
*   Das andere Telefon sendet seine Änderungen. Es sendet auch Kamerabilder, damit der Host besser verfolgen kann; das ist standardmäßig an. Schalte es dort in den Einstellungen aus (**Link: auch die Kamera dieses Handys nutzen**).
*   Das andere Telefon kann eine Kopie des Projekts behalten.

## Teilen und andere Apps

Nichts davon geschieht, ohne dass du es auslöst.

*   **Projekt teilen** erstellt eine Datei mit deinen Bildern, Doodle, Einstellungen, Kompassrichtung und gegebenenfalls Anker-ID, ohne Standort. Du wählst, wohin sie geht.
*   Exportierte Bilder und Zeitraffer-Videos werden in deiner Galerie gespeichert, wo andere von dir zugelassene Apps sie sehen können.
*   Das Werkzeug **Schablone** kann dein Motiv an die separate App Stencil Artist senden. Stencil Artist und Graffux können Bilder oder Projekte zurücksenden. Diese Apps haben eigene Datenschutzbedingungen.
*   Links (etwa zur Release-Seite oder zum Store) öffnen sich in deinem Browser oder in der Store-App.

## Absturzberichte

Die veröffentlichte App lädt nie einen Absturzbericht hoch. Nach einem Absturz bietet sie beim nächsten Öffnen **Bericht teilen** an. Ohne deinen Tipp wird nichts gesendet, und du wählst das Ziel. Der Bericht enthält Datum, Telefonmodell, Android-Version, App-Version, den Fehler und bis zu 1.000 Zeilen des eigenen App-Protokolls, die Dateinamen und Projektdetails enthalten können. Die App schreibt deinen Standort nicht ins Protokoll.

Nur Entwicklerversionen (Debug) können Berichte hochladen, wenn der Entwickler das einschaltet und ein GitHub-Token eingibt. Sie werden **öffentliche** Issues auf GitHub.

## Diagnose

Schaltest du **Diagnose & Auto-Screenshots** ein, speichert die App Screenshots (die deine Kameraansicht zeigen können) und Tracking-Messwerte auf deinem Telefon. **Copy + share report** dort kopiert den Textbericht in die Zwischenablage und lässt dich ihn mit diesen Dateien senden. Er enthält Telefonmodell und Android-Version, keinen Standort.

## Updates und Downloads

*   **Update-Prüfung:** Bei jedem Start sucht die App nach einer neueren Version. Das lässt sich nicht abschalten. Eine Installation aus Google Play fragt Google Play, andere fragen GitHub. Nichts über deine Projekte wird gesendet. Der Server sieht wie bei jeder Webanfrage deine IP-Adresse. Installiert wird nur, wenn du es willst.
*   **Linienzeichnung:** Wenn du Linien einschaltest (in Versionen, die das haben), fragt die App, bevor sie ein Modell von etwa 34 MB von huggingface.co herunterlädt. Die Anfrage enthält nichts über dich oder deine Projekte; der Server sieht deine IP-Adresse. Gezeichnet wird dann auf deinem Telefon.

## Backups und neue Telefone

Die App-Daten sind vom Google-Cloud-Backup ausgenommen. Ziehst du mit der Android-Übertragung von Gerät zu Gerät auf ein neues Telefon um (Android 12 und neuer), werden deine Projekte samt Standorten und die Einstellungen kopiert.

## Aufbewahren und Löschen

Was auf deinem Telefon liegt, bleibt, bis du das Projekt löschst, die App-Daten löschst oder die App deinstallierst. Exportierte Dateien in der Galerie, geteilte Kopien und Kopien auf einem verbundenen Telefon werden dadurch nicht entfernt. Wir haben nichts zu löschen, außer dem, was du uns schickst, etwa einen Bericht auf GitHub.

## Sicherheit

Keine Art, Daten zu speichern oder zu senden, ist vollkommen sicher, und wir können das nicht garantieren.

## Kinder

Die App richtet sich nicht an Kinder unter 13 Jahren, und wir erheben nicht wissentlich personenbezogene Daten von ihnen. Wenn du Elternteil oder Erziehungsberechtigte(r) bist und glaubst, dein Kind habe uns personenbezogene Daten geschickt, melde dich; wir löschen, was wir haben.

## Änderungen

Wir können diese Erklärung ändern. Änderungen erscheinen auf dieser Seite mit neuem Datum.

## Kontakt

Fragen oder Vorschläge: https://github.com/HereLiesAz/GraffitiXR/issues
