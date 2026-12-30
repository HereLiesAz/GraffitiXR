# Informativa sulla Privacy per GraffitiXR

**Ultimo Aggiornamento:** 2026-12-25

HereLiesAZ ha creato l'app GraffitiXR come un'app a sorgente disponibile (source-available) (vedi il file LICENSE del repository e docs/LICENSING.md per i termini). Questo SERVIZIO è fornito da HereLiesAZ a costo zero ed è inteso per l'uso così com'è.

Questa pagina è utilizzata per informare i visitatori in merito alle nostre politiche riguardanti la raccolta, l'uso e la divulgazione delle Informazioni Personali qualora qualcuno decidesse di utilizzare il nostro Servizio.

Se scegli di utilizzare il nostro Servizio, acconsenti alla raccolta e all'uso di informazioni in relazione alla presente informativa. Le Informazioni Personali che raccogliamo sono utilizzate per fornire e migliorare il Servizio. Non utilizzeremo né condivideremo le tue informazioni con nessuno, eccetto come descritto in questa Informativa sulla Privacy.

## Raccolta e Utilizzo delle Informazioni

Per una migliore esperienza, durante l'utilizzo del nostro Servizio, potremmo richiederti di fornirci alcune informazioni di identificazione personale, inclusi ma non limitati a:

*   **Dati della Telecamera:** L'app richiede l'accesso alla telecamera del tuo dispositivo per visualizzare la vista in Realtà Aumentata (AR), la modalità Sovrapposizione e per catturare immagini per i bersagli del progetto. I dati della telecamera vengono elaborati localmente sul tuo dispositivo e non vengono trasmessi ai nostri server, a meno che tu non scelga esplicitamente di condividere un file di progetto. In modalità AR Google è coinvolta in due casi: ARCore elabora i dati della fotocamera per seguire il dispositivo, e i Cloud Anchors inviano a Google dati sulle caratteristiche visive del tuo muro (vedi «Cloud Anchors» più sotto).
*   **Archiviazione / Foto:** L'app non richiede alcuna autorizzazione di archiviazione. Le immagini che aggiungi arrivano tramite il selettore di foto o di file del sistema Android, che concedono all'app l'accesso solo al file che scegli. I progetti vengono salvati nella memoria privata dell'app e le immagini esportate nella galleria foto del tuo dispositivo.
*   **Dati sulla Posizione (Opzionale):** L'app chiede l'autorizzazione alla posizione solo quando inizi a catturare un bersaglio AR. Se la concedi, il record di cattura di quel bersaglio memorizza dove è stato catturato (latitudine, longitudine, altitudine e precisione). Viene salvato localmente nel file del progetto e lascia il tuo dispositivo solo se condividi o esporti tu stesso quel file di progetto. Link (condividere una sessione con un secondo dispositivo) non la invia mai: l'altro dispositivo riceve il progetto senza alcuna posizione.

## Report di Crash (Opzionali)

L'app pubblicata non carica mai un report di crash. Se va in crash o si riprende da un errore interno, viene scritto un report in un file temporaneo sul tuo dispositivo e, alla successiva apertura, una finestra propone **Condividi rapporto**. Nulla viene inviato se non la usi, e sei tu a scegliere la destinazione (posta, chat ecc.).

Il report contiene:

*   se il crash è stato fatale (l'app è stata terminata) o gestito (intercettato, con l'app rimasta in esecuzione);
*   la data e l'ora del crash;
*   il produttore e il modello del tuo dispositivo, e la tua versione di Android;
*   il nome della versione dell'app;
*   lo stack trace dell'eccezione; e
*   fino alle ultime 1.000 righe dell'output logcat dell'app stessa (limitato al processo di questa app — non log dell'intero sistema).

Solo le build di sviluppo (debug) hanno in più un caricamento facoltativo in **Impostazioni > Rapporti di arresto anomalo** (disattivato di default, e richiede un token GitHub inserito da te). Se attivato, il report viene depositato come **issue pubblica** su github.com/HereLiesAz/GraffitiXR, visibile a chiunque.

## Fornitori di Servizi

Potremmo impiegare società e individui di terze parti per i seguenti motivi:

*   Per facilitare il nostro Servizio;
*   Per fornire il Servizio per nostro conto;
*   Per eseguire servizi relativi al Servizio; o
*   Per assisterci nell'analizzare come viene utilizzato il nostro Servizio.

L'isolamento del soggetto (rimozione dello sfondo) usa **U²-Net**, un modello incluso nell'app, interamente sul tuo dispositivo. Non viene scaricato nulla e nessuna immagine lascia il dispositivo.

Le **Linee** disegnate usano altri due modelli (Informative Drawings, circa 34 MB in totale) che non sono inclusi nell’app. La prima volta che attivi le Linee, o apri l’apprendimento mentre dipingi, l’app lo chiede; se accetti, vengono scaricati da huggingface.co. Le richieste non contengono nulla su di te o sui tuoi progetti; come per ogni richiesta web, il server vede il tuo indirizzo IP. Poi funzionano interamente sul tuo dispositivo, offline.

Sui dispositivi compatibili, la modalità AR funziona con **Google Play Services per AR (ARCore)**, fornito da Google LLC e regolato dalle [Norme sulla privacy di Google](https://policies.google.com/privacy). ARCore elabora i fotogrammi della fotocamera e i dati dei sensori di movimento per seguire il dispositivo; consulta i [requisiti sulla privacy di ARCore](https://developers.google.com/ar/develop/privacy-requirements) di Google per sapere cosa raccoglie. Sui dispositivi senza ARCore l'app usa un proprio tracciamento e ARCore non interviene mai.

## Cloud Anchors

Sui dispositivi il cui ARCore supporta i Cloud Anchors, dopo che hai segnato i bordi del muro (**Contorno superficie**) e l'AR ha un'ancora affidabile, l'app ospita un **Cloud Anchor** di ARCore così che in una visita successiva i bordi tornino al loro posto. L'hosting invia a Google dati sulle caratteristiche visive di quel muro, ricavati dall'immagine della fotocamera. Quando riapri un progetto con un'ancora ospitata, l'app chiede ad ARCore di risolverla, inviando di nuovo a Google dati visivi della fotocamera.

Niente di tutto questo avviene finché non lo consenti. L'app lo chiede la prima volta che segni i bordi di un muro, e in **Impostazioni → Privacy → Cloud Anchors** puoi disattivarlo in qualsiasi momento. L'app chiede che l'ancora sia conservata per 1 giorno, o per 365 giorni nelle build con una chiave API ARCore, e salva l'ID dell'ancora nel file del progetto. Vedi i [requisiti sulla privacy di ARCore](https://developers.google.com/ar/develop/privacy-requirements) e le [Norme sulla privacy](https://policies.google.com/privacy) di Google.

## Aggiornamenti

All'avvio l'app controlla se esiste una versione più recente, e nessuna impostazione lo disattiva. Un'installazione da Google Play interroga Google Play tramite la sua API di aggiornamento in-app. Ogni altra installazione richiede a GitHub (api.github.com) l'elenco pubblico delle release di questo progetto. La richiesta non contiene nulla sui tuoi progetti; come per ogni richiesta web, il server vede il tuo indirizzo IP. Se esiste una versione più recente, l'app mostra una finestra di dialogo, e nulla viene scaricato o installato se non scegli tu di andarci.

La schermata Impostazioni ha anche la voce **Apri la pagina delle release**, che apre github.com/HereLiesAz/GraffitiXR/releases nel browser.

## Sicurezza

Apprezziamo la tua fiducia nel fornirci le tue Informazioni Personali, pertanto ci stiamo sforzando di utilizzare mezzi commercialmente accettabili per proteggerle. Ma ricorda che nessun metodo di trasmissione su Internet, o metodo di archiviazione elettronica è sicuro e affidabile al 100%, e non possiamo garantirne la sicurezza assoluta.

## Link ad Altri Siti

Questo Servizio potrebbe contenere link ad altri siti. Se fai clic su un link di terze parti, verrai indirizzato a quel sito. Nota che questi siti esterni non sono gestiti da noi. Pertanto, ti consigliamo vivamente di rivedere l'Informativa sulla Privacy di questi siti web. Non abbiamo alcun controllo e non ci assumiamo alcuna responsabilità per il contenuto, le politiche sulla privacy o le pratiche di qualsiasi sito o servizio di terze parti.

## Privacy dei Bambini

Questi Servizi non si rivolgono a nessuno di età inferiore a 13 anni. Non raccogliamo consapevolmente informazioni di identificazione personale da bambini sotto i 13 anni. Nel caso in cui scoprissimo che un bambino sotto i 13 anni ci ha fornito informazioni personali, eliminiamo immediatamente queste dai nostri server. Se sei un genitore o tutore e sei consapevole che tuo figlio ci ha fornito informazioni personali, ti preghiamo di contattarci in modo che potremo intraprendere le azioni necessarie.

## Modifiche a Questa Informativa sulla Privacy

Potremmo aggiornare la nostra Informativa sulla Privacy di tanto in tanto. Pertanto, ti consigliamo di rivedere questa pagina periodicamente per eventuali modifiche. Ti informeremo di eventuali modifiche pubblicando la nuova Informativa sulla Privacy in questa pagina.

Questa informativa è in vigore dal 2024-01-01

## Contattaci

Se hai domande o suggerimenti sulla nostra Informativa sulla Privacy, non esitare a contattarci su https://github.com/HereLiesAz/GraffitiXR/issues.


---
*Documentazione aggiornata il 2026-09-04: corretta la sezione Dati di Registro, che descriveva i dati di crash come raccolti automaticamente e senza consenso — in realtà l'app richiede un'attivazione esplicita (Impostazioni > Report di crash, disattivato di default) prima che qualsiasi report di crash lasci il dispositivo, e il report viene depositato come issue pubblica su GitHub, non inviato ai "nostri server". Aggiunta una sezione dedicata alla verifica degli aggiornamenti tramite API GitHub, chiarendo che è avviata dall'utente (pulsante "Controlla aggiornamenti" in Impostazioni), non automatica. Corretta la dichiarazione di licenza (l'app è a sorgente disponibile, non open source) e rimossi i segnaposto non compilati ("[Data Corrente]", "[Inserire Email di Contatto...]"). Aggiornamento precedente: 2026-03-17, durante la fase di riprogettazione del sito web e integrazione della Modalità Stencil.*

*Documentazione aggiornata il 2026-12-25: dichiarati l'hosting e la risoluzione dei Cloud Anchors di ARCore; corrette le sezioni sugli aggiornamenti (l'app controlla all'avvio) e sui report di crash (le versioni pubblicate non caricano mai nulla).*

*Aggiornato il 2026-12-29: i Cloud Anchors sono disattivati finché non li consenti.*
