# Informativa sulla privacy di GraffitiXR

**Ultimo aggiornamento:** 2026-12-30

**In vigore dal:** 2026-12-30

HereLiesAZ ha creato GraffitiXR. È gratuita e il codice sorgente è consultabile (source-available). Questa pagina spiega cosa fa l'app con le tue informazioni.

## In breve

*   Nessun account, nessuna pubblicità, nessuna analisi nostra e nessun nostro server.
*   Non riceviamo le tue immagini, i tuoi progetti o la tua posizione, a meno che non ce li invii tu.
*   Alcune funzioni inviano dati a Google, GitHub, Hugging Face, un altro telefono o un'app scelta da te. Sono tutte elencate qui sotto.

## Cosa resta sul tuo telefono

Progetti e impostazioni sono salvati nello spazio privato dell'app. Aggiungi immagini con il selettore di foto o file di Android, o condividendole con l'app; il selettore le dà solo ciò che scegli. Un'immagine usata come disegno o sfondo viene salvata come nuova immagine, senza i dati nascosti (come il GPS) del file originale. La rimozione dello sfondo avviene sul telefono, con un modello incluso nell'app. Un disegno grande viene conservato anche a dimensione piena, per mostrare i dettagli quando il telefono è fermo; anche da questo vengono rimossi i dati nascosti.

## Autorizzazioni

*   **Fotocamera:** per le viste AR e sovrapposizione, per acquisire il muro e leggere un codice Link.
*   **Posizione (facoltativa):** vedi sotto.
*   **Archiviazione:** solo su Android 9 e precedenti, richiesta quando salvi un'immagine o un timelapse nella galleria.
*   **Internet e stato della rete:** per le funzioni qui sotto che usano una rete.

## Posizione e direzione

L'app chiede la posizione quando inizi ad acquisire il tuo Doodle in AR. Funziona anche senza. Se la consenti, il progetto registra dove è stata fatta l'acquisizione (latitudine, longitudine, altitudine e precisione). Android la ottiene tramite Google Play Services.

Il progetto registra anche come era tenuto il telefono, compresa la direzione della bussola.

**Condividi progetto** e Link tolgono ogni posizione dalla copia inviata. Direzione della bussola e angoli del telefono restano.

## Google Play Services per AR (ARCore)

Questa applicazione funziona con [Google Play Services per AR (ARCore)](https://play.google.com/store/apps/details?id=com.google.ar.core), fornito da Google LLC e disciplinato dalle [Norme sulla privacy di Google](https://policies.google.com/privacy).

La modalità AR usa ARCore sui telefoni compatibili. ARCore elabora le immagini della fotocamera e i dati dei sensori di movimento per seguire il telefono. Google dichiara che raccoglie anche:

*   l'identificatore del tuo account Google se hai eseguito l'accesso, altrimenti un identificatore del dispositivo;
*   dati su prestazioni e diagnostica dell'app, di ARCore e del telefono;
*   quali funzioni di ARCore usa l'app.

Google dichiara di usarli per misurare uso e prestazioni e migliorare la AR, di non condividerli con terzi e di cifrarli in transito. Vedi [cosa raccoglie ARCore](https://developers.google.com/ar/develop/play-safety-label) e [come Google li tratta](https://support.google.com/ar?p=how-google-play-services-for-ar-handles-your-data).

## Cloud Anchors (solo se lo consenti)

Cloud Anchors rimette al loro posto i bordi del muro in una visita successiva. L'app lo chiede la prima volta che segni i bordi di un muro. Finché non lo consenti, per questo non viene inviato nulla.

Per rendere possibile questa sessione, Google elaborerà dati dei sensori (ad es. fotocamera e posizione). [Scopri di più](https://support.google.com/ar?p=how-google-play-services-for-ar-handles-your-data).

*   **Cosa viene inviato:** dati visivi del muro dalla fotocamera, con la posizione del telefono rispetto ad esso, quando si crea l'ancora e di nuovo quando l'app la cerca.
*   **Per quanto tempo:** Google dichiara che i dati visivi caricati per creare un'ancora sono cancellati entro 24 ore. Google conserva l'ancora che ne ricava. L'app chiede 1 giorno.
*   **L'ID dell'ancora** è salvato nel progetto e va con le copie che condividi.
*   **Disattivare:** Impostazioni → Privacy → Cloud Anchors. Interrompe l'uso successivo. Non cancella le ancore già create, e nemmeno eliminare un progetto; l'app non ha un pulsante per farlo.
*   **All'aperto:** se hai consentito anche la posizione precisa e il telefono lo supporta, l'app attiva il servizio Geospatial e la geometria degli edifici di ARCore. Google elabora la tua posizione precisa e ciò che vede la fotocamera per stabilire dove si trova il muro sulla Terra, e dichiara di poter conservare la posizione in forma anonima per migliorare i propri servizi. Quella posizione viene salvata nel progetto; le copie condivise o inviate tramite Link non la includono. Disattivando i Cloud Anchors si disattiva anche questo.

## Link (due telefoni)

Link collega due telefoni direttamente sulla stessa rete Wi-Fi o hotspot. Il collegamento è cifrato e nulla passa da un server. L'host mostra un codice QR; chiunque lo scansioni può unirsi, quindi mostralo solo a persone fidate.

*   L'host invia il progetto (senza posizione), il suo Doodle e le modifiche, e immagini della sua fotocamera se l'altro telefono chiede di vederla.
*   L'altro telefono invia le sue modifiche. Invia anche immagini della sua fotocamera per aiutare l'host a seguire il muro; è attivo per impostazione predefinita. Disattivalo su quel telefono nelle Impostazioni (**Link: usa anche la fotocamera di questo telefono**).
*   L'altro telefono può conservare una copia del progetto.

## Condivisione e altre app

Niente di questo avviene se non lo fai tu.

*   **Condividi progetto** crea un file con immagini, Doodle, impostazioni, direzione della bussola ed eventuale ID dell'ancora, senza posizione. Scegli tu dove va.
*   Le immagini esportate e i video timelapse sono salvati nella galleria, dove altre app da te autorizzate possono vederli.
*   Lo strumento **Stencil** può inviare il tuo disegno all'app separata Stencil Artist. Stencil Artist e Graffux possono rimandare immagini o progetti. Quelle app hanno le proprie condizioni sulla privacy.
*   I link (come la pagina delle versioni o di uno store) si aprono nel browser o nell'app dello store.

## Rapporti di arresto anomalo

L'app pubblicata non carica mai un rapporto di arresto anomalo. Dopo un arresto, alla successiva apertura propone **Condividi rapporto**. Se non lo usi non viene inviato nulla, e scegli tu dove va. Il rapporto contiene data, modello del telefono, versione di Android, versione dell'app, l'errore e fino a 1.000 righe del registro dell'app, che possono includere nomi di file e dettagli del progetto. L'app non scrive la tua posizione nel registro.

Solo le versioni per sviluppatori (debug) possono caricare rapporti, se lo sviluppatore lo attiva e inserisce un token GitHub. Diventano issue **pubbliche** su GitHub.

## Diagnostica

Se attivi **Diagnostica e screenshot automatici**, l'app salva sul telefono screenshot (che possono mostrare la vista della fotocamera) e misure di tracciamento. **Copy + share report** lì copia il testo del rapporto negli appunti e permette di inviarlo con quei file. Contiene modello del telefono e versione di Android, e nessuna posizione.

## Aggiornamenti e download

*   **Controllo aggiornamenti:** a ogni avvio l'app cerca una versione più recente. Nessuna impostazione lo disattiva. Un'installazione da Google Play chiede a Google Play; le altre a GitHub. Non viene inviato nulla sui tuoi progetti. Il server vede il tuo indirizzo IP, come in ogni richiesta web. Nulla viene installato se non lo scegli tu.
*   **Disegno a linee:** se attivi le Linee (nelle versioni che le hanno), l'app chiede prima di scaricare da huggingface.co un modello di circa 34 MB. La richiesta non contiene nulla su di te o sui tuoi progetti; il server vede il tuo indirizzo IP. Il disegno viene poi fatto sul telefono.

## Backup e nuovo telefono

I dati dell'app sono esclusi dal backup cloud di Google. Se passi a un nuovo telefono con il trasferimento da dispositivo a dispositivo di Android (Android 12 e successivi), vengono copiati i progetti, comprese le posizioni, e le impostazioni.

## Conservazione ed eliminazione

Ciò che è sul telefono resta finché non elimini il progetto, cancelli i dati dell'app o la disinstalli. Questo non rimuove i file esportati nella galleria, le copie condivise o quelle su un telefono collegato. Noi non abbiamo nulla da eliminare, salvo ciò che ci invii, come un rapporto pubblicato su GitHub.

## Sicurezza

Nessun modo di conservare o inviare dati è completamente sicuro, e non possiamo garantirlo.

## Bambini

L'app non è rivolta ai minori di 13 anni e non raccogliamo consapevolmente i loro dati personali. Se sei un genitore o tutore e pensi che tuo figlio ci abbia inviato dati personali, contattaci ed elimineremo ciò che abbiamo.

## Modifiche

Possiamo aggiornare questa informativa. Le modifiche sono pubblicate in questa pagina con una nuova data.

## Contatti

Domande o suggerimenti: https://github.com/HereLiesAz/GraffitiXR/issues
