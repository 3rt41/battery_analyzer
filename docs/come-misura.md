# Come misura Pila

[Torna alla pagina principale](../README.md)

| Dato | Metodo |
|---|---|
| Consumo a schermo acceso/spento | Letture a ogni cambio di livello, schermo, spina o doze, ogni 2 minuti a schermo acceso e ogni 30 s in carica. Nessun wakelock, nessuna sveglia |
| Decimali della percentuale | Solo in carica, sempre. Android dà solo percentuali intere: i decimali sono stimati dalla carica entrata dopo l'ultimo scatto e si riallineano a ogni scatto |
| Doze | Gli avvisi di Android quando entra ed esce dal doze, leggero (da Android 13) e profondo. Si registra da quando Pila è attiva: il passato non è ricostruibile |
| Risparmio energetico | Lo stato di Android, letto a ogni misura e a ogni cambio. Si registra dalla 1.40: il passato non è ricostruibile |
| Ore di schermo | Per ogni giorno anche a che ora, i tratti più lunghi con la batteria usata, e tutte le app da almeno 10 minuti. Conta solo il display del telefono: con Android Auto, o per almeno 10 minuti senza nessuna app davanti, il tempo è in grigio e non contato. Il totale è la somma dei minuti di ogni app, e toccandola si vedono gli orari contati, al secondo, che sommati danno esattamente quel numero; i giorni conclusi restano salvati in Pila. Gli istanti di accensione e spegnimento registrati da Android, da mezzanotte a mezzanotte, anche in carica. Senza accesso ai dati di utilizzo, o per i giorni che Android ha dimenticato, le letture di Pila |
| Consumo per situazione | Tutto lo storico a batteria, diviso per schermo, rete dati (registrata dalla 1.16) e, solo con i dati mobili, tacche di segnale. Serve almeno mezz'ora a schermo acceso o 2 ore a schermo spento in ciascuna |
| App normali | Il tempo in cui l'app segnata lavora a schermo spento, o è a schermo, esce dal giudizio, dalla media e dagli avvisi, ma solo se così il ritmo scende. Se l'app è attiva quasi sempre (oltre l'80% del tempo a schermo spento in 7 giorni) si smette solo di indicarla come causa. Il consumo totale resta scritto |
| Consumo per app a schermo | Consumo misurato in ogni intervallo, assegnato all'app in primo piano |
| Consumo delle app | Con la modalità precisa, dall'ultima carica completa. A schermo acceso: quanto è sceso davvero il telefono con quell'app davanti, display compreso. In background: la parte che Android le attribuisce mentre non era sullo schermo, tranne la fotocamera, che in background non si può usare. Se lavora in background mentre ne usi un'altra, quel consumo compare in entrambe |
| App in background | Con la modalità precisa, i conti di Android meno quello che il telefono ha usato con l'app sullo schermo, ma solo se di tutto quel periodo si sa quali app erano aperte. Altrimenti il calo a schermo spento mentre l'app ha un servizio attivo, confrontato con quando non lavora |
| Ricarica a telefono spento | Pila non vede il cavo: se alla riaccensione il livello è più alto di almeno 5 punti è una ricarica, e la scarica riparte da lì |
| Giudizio | Oltre 15%/h a schermo acceso o 2,5%/h a schermo spento è alto, oltre 25 e 4 eccessivo. Serve almeno mezz'ora a schermo acceso o 2 ore a schermo spento. Il giudizio complessivo e gli avvisi sono severi solo se succede in almeno 3 degli ultimi 7 giorni. Conta anche lo scarto dalla propria media (1,6 volte) |
| Watt | Corrente × tensione alla batteria: circa il 15% in meno di quanto eroga il caricatore |
| Salute | mAh entrati per punto percentuale, nelle ricariche di almeno 25 punti. Contatore di carica e somma della corrente devono concordare entro il 20%, altrimenti nessun numero |
| Celle | Impostabili: una, due in serie, due in parallelo. In serie le letture grezze si raddoppiano |
| Verifica dei watt | Dopo 8 punti di ricarica la corrente si confronta con la salita del livello: Pila corregge il raddoppio da sola e, se i conti non tornano, usa i watt dedotti dal livello |
| Ricalcoli del telefono | A volte il telefono corregge di colpo la carica, e la percentuale scende senza consumo. Se in una pausa a schermo spento il contatore di carica resta quasi fermo, quel calo resta nella curva ma non entra in medie, riparto e avvisi. A schermo acceso non viene ancora riconosciuto |
| Tempo al 100% | La durata di ogni punto nelle ultime ricariche, corretta con la velocità di quella in corso. Finché i dati non bastano, la stima di Android |
| mAh per tratto di ricarica | Dal contatore di carica del telefono; se non spiega la salita del livello entro il 35% si somma la corrente, e se non basta nemmeno quella si usa la capacità misurata |
| Tratti della curva | Le pause troppo strette da toccare si uniscono all'uso vicino: fino a 10 minuti sulle 24 ore, sempre meno ingrandendo, nessuna sotto la mezz'ora |

Alcuni telefoni non espongono corrente o contatore di carica: in quel caso mancano i watt o la stima della salute.
