<p align="center">
  <img src="docs/copertina.png" alt="Pila: come sta la batteria del tuo telefono, e cosa la scarica davvero" width="860">
</p>

<p align="center">
  <a href="https://github.com/3rt41/battery_analyzer/raw/main/download/Pila.apk"><img src="docs/scarica.png" alt="Scarica Pila per Android" width="300"></a>
</p>

<p align="center">
  Android 8.0 o successivo · in italiano · gratis, senza pubblicità, senza Internet<br>
  Versione 1.67 · <a href="docs/come-misura.md">Come misura</a>
</p>

Pila è un'app Android che dice come sta la batteria, quanto consuma il telefono a schermo acceso e spento, quali app pesano di più e quanto è veloce la ricarica. Quando la percentuale crolla senza motivo, aiuta a capire se è consumo vero o un errore dell'indicatore.

## Cosa fa

<table>
  <tr>
    <td width="33%"><img src="docs/ora.png" alt="Schermata Ora, con livello, autonomia e curva"></td>
    <td width="33%"><img src="docs/perche.png" alt="Un tratto della curva con la spiegazione del calo"></td>
    <td width="33%"><img src="docs/ricarica.png" alt="Schermata Ricarica, con tempo al 100% e watt"></td>
  </tr>
  <tr>
    <td valign="top"><b>Ora</b><br>Livello, watt, autonomia a schermo acceso, spento e in uso misto, e tempo a schermo acceso e spento dall'ultima ricarica.</td>
    <td valign="top"><b>Cosa è successo</b><br>Tocca un tratto della curva: watt, temperatura, app attive e traffico di quel momento. Sotto, la rete in uso e, con una fogliolina, il risparmio energetico. Con due dita si ingrandisce.</td>
    <td valign="top"><b>Ricarica</b><br>Quanto manca al 100%, a che ora ci arriva, watt in tempo reale, picco e storico.</td>
  </tr>
</table>

<table>
  <tr>
    <td width="33%"><img src="docs/consumi.png" alt="Schermata Consumi, con ritmo e consumo medio all'ora"></td>
    <td width="33%"><img src="docs/schermo.png" alt="Ore di schermo giorno per giorno e app per app"></td>
  </tr>
  <tr>
    <td valign="top"><b>Consumi</b><br>Percentuale all'ora, per rete e segnale, e le app che pesano di più.</td>
    <td valign="top"><b>Ore di schermo</b><br>Giorno per giorno e app per app, al secondo. Solo lo schermo del telefono, non Android Auto.</td>
  </tr>
</table>

E anche:

- avvisi per limite di carica, batteria calda e consumo anomalo a riposo
- app da segnare come normali, per non ricevere falsi allarmi
- stato della batteria, con la capacità effettiva a confronto con quella di fabbrica
- supporto alle batterie a doppia cella
- app più usate in una settimana, in un mese o da sempre, anche dei periodi prima di Pila che Android ricorda
- icona per la Home che si riempie come la batteria e ne scrive il livello
- un pulsante che copia tutto, dati tecnici e ultime scariche, da mandare a chi ti aiuta

<sub>Le schermate usano dati di esempio.</sub>

## Installare

1. Dal telefono, **[scarica Pila.apk](https://github.com/3rt41/battery_analyzer/raw/main/download/Pila.apk)** e aprilo.
2. Se Android lo chiede, consenti l'installazione da questa origine. L'app non è sul Play Store, quindi può comparire un avviso.
3. Apri Pila e attiva i permessi proposti: **accesso ai dati di utilizzo**, per sapere quali app pesano, e **attività in background**, per non perdere letture.

I primi numeri arrivano subito, le medie dopo qualche ora d'uso. Per aggiornare, installa la nuova versione **sopra** quella che hai: i dati restano.

## Privacy

Pila **non ha il permesso di usare Internet**: i dati restano sul telefono. Escono solo se sei tu a copiare un registro e a incollarlo da qualche parte; i registri contengono i nomi delle app usate.

## Quanto consuma Pila

Pila non tiene sveglio il telefono e non imposta sveglie: quando dorme il telefono, dorme anche lei. Il tempo di processore usato in background è nel testo di "Copia tutto", nelle Impostazioni.

## Domande frequenti

**Perché non vedo il consumo esatto delle app in background?**
Android non lo dà alle altre app. Pila lo stima, oppure usa i conti di Android con la modalità precisa qui sotto.

**Perché mancano i watt o lo stato della batteria?**
Alcuni telefoni non comunicano corrente o carica. Lo stato, inoltre, richiede ricariche di almeno 25 punti.

**I watt sembrano la metà di quelli reali.**
Succede con le batterie a doppia cella in serie. Pila prova a correggersi da sola; altrimenti imposta le celle in Impostazioni.

<details>
<summary><b>Modalità precisa (facoltativa, serve un computer)</b></summary>

<br>

Sblocca i conti di Android sul consumo in background. Si fa una volta sola, con il debug USB attivo:

```
adb shell pm grant app.pila android.permission.BATTERY_STATS
adb shell pm grant app.pila android.permission.DUMP
adb shell pm grant app.pila android.permission.PACKAGE_USAGE_STATS
adb shell pm grant app.pila android.permission.INTERACT_ACROSS_USERS
```

</details>

<details>
<summary><b>Compilare dal codice</b></summary>

<br>

Kotlin e Jetpack Compose. Servono JDK 17 o successivo e Android SDK 36.

```
./gradlew assembleRelease      # app/build/outputs/apk/release/app-release.apk
./gradlew testDebugUnitTest    # logica, e tutte le schermate in app/build/screens
```

La chiave in `keystore/` è pubblica e serve solo ad aggiornare l'app senza disinstallarla: non usarla per pubblicarla su uno store. Scarica gli APK solo da questa pagina.

</details>

Font Red Hat Display e Red Hat Text, licenza OFL (`licenses/`).
