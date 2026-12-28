# Pila

App Android che dice come sta la batteria, se si scarica troppo in fretta e perché. I dati restano sul telefono: l'app non ha il permesso di usare Internet.

![Schermate, con dati di esempio](docs/schermate.png)

- **Ora**: livello, autonomia stimata, watt, giudizio sul consumo, tempo e percentuale usati a schermo acceso e spento. La curva, delle ultime 24 ore o dall'ultima carica ad almeno il 95%, è colorata per schermo acceso, spento, doze e ricarica: toccando un tratto si legge quanto è costato.
- **Consumi**: ritmo in %/ora su una scala di normalità, cause del consumo anomalo, consumo medio all'ora per rete e segnale, app che pesano di più, app da considerare normali, ore di schermo degli ultimi 7 giorni.
- **Ricarica**: watt in tempo reale, confronto con il massimo del telefono, caricatore e cavo che servono per raggiungerlo, storico.
- **Salute**: capacità attuale rispetto a quella di fabbrica, cicli, abitudini che usurano la batteria.
- **Avvisi**: limite di carica (80, 85 o 90%), surriscaldamento, consumo anomalo a schermo spento.

## Come misura

| Dato | Metodo |
|---|---|
| Consumo a schermo acceso/spento | Letture a ogni cambio di livello, schermo, spina o doze, ogni 2 minuti a schermo acceso e ogni 30 s in carica. Nessun wakelock, nessuna sveglia |
| Decimali della percentuale | Sempre, in carica e a batteria. Android dà solo percentuali intere: i decimali sono stimati dalla carica entrata o uscita dopo l'ultimo scatto e si riallineano a ogni scatto |
| Doze | Gli avvisi di Android quando entra ed esce dal doze, leggero (da Android 13) e profondo. Si registra da quando Pila è attiva: il passato non è ricostruibile |
| Quanta carica entra | mAh e watt di ogni 10%, da corrente e contatore del telefono, media delle ricariche che attraversano il tratto per intero |
| Ore di schermo | Per ogni giorno anche a che ora, i tratti più lunghi con la batteria usata, e tutte le app da almeno 10 minuti. Conta solo il display del telefono: con Android Auto, o per almeno 10 minuti senza nessuna app davanti, il tempo è mostrato a parte e non contato. Il totale è la somma dei minuti di ogni app, e toccandola si vedono gli orari contati, al secondo, che sommati danno esattamente quel numero; i giorni conclusi restano salvati in Pila. Gli istanti di accensione e spegnimento registrati da Android, da mezzanotte a mezzanotte, anche in carica. Senza accesso ai dati di utilizzo, o per i giorni che Android ha dimenticato, le letture di Pila |
| Consumo per situazione | Tutto lo storico a batteria, diviso per schermo, rete dati (registrata dalla 1.16) e, solo con i dati mobili, tacche di segnale. Serve almeno mezz'ora a schermo acceso o 2 ore a schermo spento in ciascuna |
| App normali | Il tempo in cui l'app segnata lavora a schermo spento, o è a schermo, esce dal giudizio, dalla media e dagli avvisi, ma solo se così il ritmo scende. Se l'app è attiva quasi sempre (oltre l'80% del tempo a schermo spento in 7 giorni) si smette solo di indicarla come causa. Il consumo totale resta scritto |
| Consumo di Pila | Tempo di processore del processo mentre l'app non è aperta, in Impostazioni |
| Consumo per app a schermo | Consumo misurato in ogni intervallo, assegnato all'app in primo piano |
| App in background | Calo a schermo spento mentre l'app ha un servizio attivo, confrontato con quando non lavora; con la modalità precisa, i conti di Android |
| Giudizio | Oltre 15%/h a schermo acceso o 2,5%/h a schermo spento è alto, oltre 25 e 4 eccessivo. Serve almeno mezz'ora a schermo acceso o 2 ore a schermo spento. Il giudizio complessivo e gli avvisi sono severi solo se succede in almeno 3 degli ultimi 7 giorni. Conta anche lo scarto dalla propria media (1,6 volte) |
| Watt | Corrente × tensione alla batteria: circa il 15% in meno di quanto eroga il caricatore |
| Massimo del telefono | Tabella in `core/Chargers.kt`; per i modelli assenti si inserisce a mano nelle impostazioni |
| Salute | mAh entrati per punto percentuale, nelle ricariche di almeno 25 punti. Contatore di carica e somma della corrente devono concordare entro il 20%, altrimenti nessun numero |
| Celle | Impostabili: una, due in serie, due in parallelo. In serie le letture grezze si raddoppiano |
| Verifica dei watt | Dopo 8 punti di ricarica la corrente si confronta con la salita del livello: Pila corregge il raddoppio da sola e, se i conti non tornano, usa i watt dedotti dal livello |

Alcuni telefoni non espongono corrente o contatore di carica: in quel caso mancano i watt o la stima della salute.

## Modalità precisa (facoltativa)

Android non mostra alle app il consumo in background delle altre. Si sblocca una volta sola, da computer con il debug USB attivo:

```
adb shell pm grant app.pila android.permission.BATTERY_STATS
adb shell pm grant app.pila android.permission.DUMP
adb shell pm grant app.pila android.permission.PACKAGE_USAGE_STATS
adb shell pm grant app.pila android.permission.INTERACT_ACROSS_USERS
```

## Compilare

Servono JDK 17 o successivo e Android SDK 36. Sul telefono, Android 8.0 o successivo.

```
./gradlew assembleRelease      # app/build/outputs/apk/release/app-release.apk
./gradlew testDebugUnitTest    # logica, e tutte le schermate in app/build/screens
```

La chiave in `keystore/` è pubblica e serve solo ad aggiornare l'app senza disinstallarla: non usarla per pubblicarla su uno store.

Font Red Hat Display e Red Hat Text, licenza OFL (`licenses/`).
