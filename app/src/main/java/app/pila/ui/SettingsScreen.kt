package app.pila.ui

import android.content.ClipData
import android.content.ClipboardManager
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import app.pila.core.CellLayout
import app.pila.core.Fmt
import app.pila.core.PhoneSpec
import app.pila.data.Prefs
import kotlinx.coroutines.launch

private val COMMANDS = listOf("BATTERY_STATS", "DUMP", "PACKAGE_USAGE_STATS", "INTERACT_ACROSS_USERS")
    .joinToString("\n") { "adb shell pm grant app.pila android.permission.$it" }

@Composable
fun SettingsScreen(s: UiState, prefs: Prefs, a: Actions, onChanged: () -> Unit, diagnostics: suspend () -> String, discharges: suspend () -> String, onClear: () -> Unit) {
    val c = Pila.colors
    Panel {
        Title("Avvisi")
        var limit by remember { mutableStateOf(prefs.chargeLimit) }
        Text("Avvisami quando la carica arriva a", Modifier.padding(top = 14.dp, bottom = 8.dp), style = Pila.body, color = c.ink)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(0, 80, 85, 90).forEach { v ->
                Pill(if (v == 0) "Mai" else "$v%", limit == v, { limit = v; prefs.chargeLimit = v })
            }
        }
        Gap(8.dp)
        Toggle("Batteria troppo calda", "Da 45 °C in su", prefs.heatAlert) { prefs.heatAlert = it }
        Toggle("Consumo anomalo a riposo", "A schermo spento, solo se si ripete da giorni", prefs.drainAlert) { prefs.drainAlert = it }
    }
    if (s.normal.isNotEmpty()) Panel {
        Title("App normali per te", "Il tempo in cui lavorano non conta nel giudizio e negli avvisi")
        Gap(4.dp)
        s.normal.forEach { n ->
            Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(n.label, Modifier.weight(1f).padding(end = 12.dp), style = Pila.body, color = c.ink)
                Pill("Togli", false, { a.normal(n.pkg, false) })
            }
        }
    }
    s.health?.let { h ->
        Panel {
            Title("Batteria")
            Gap(4.dp)
            Fact("Stato", h.percent?.let { "$it%" } ?: "Da misurare", if (h.percent == null) "Serve una ricarica di almeno 25 punti" else null)
            val full = h.fullMah
            val design = h.designMah
            if (full != null && design != null) CapacityBar(s.live?.level, full, design)
            else if (full != null) Fact("Capacità effettiva", "${Fmt.int(full)} mAh")
        }
    }
    Panel {
        Title("Misure")
        val auto = s.facts?.designMah?.takeIf { prefs.designMah == 0 }
        NumberField(
            "Capacità di fabbrica (mAh)", auto?.let { "Automatica: ${Fmt.int(it)}" } ?: "Es. 5000",
            auto?.let { "Rilevata: ${Fmt.int(it)} mAh in totale. Serve a calcolare il degrado" } ?: "Il totale, non quello di una cella. Serve a calcolare il degrado", prefs.designMah, 500..30_000,
        ) { prefs.designMah = it; onChanged() }
        var cells by remember { mutableStateOf(prefs.cells) }
        Text("Celle della batteria", Modifier.padding(top = 18.dp, bottom = 8.dp), style = Pila.body, color = c.ink)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            CellLayout.entries.forEach { v -> Pill(v.label, cells == v, { cells = v; prefs.cells = v; onChanged() }) }
        }
        Text(cellsNote(cells, s.facts?.phone, prefs), Modifier.padding(top = 10.dp), style = Pila.small, color = c.muted)
    }
    Panel {
        Title("Permessi")
        Gap(4.dp)
        Permission("Accesso ai dati di utilizzo", "Per sapere quali app consumano", s.access.usage, a.grantUsage)
        Permission("Attività senza limiti", "Per misurare senza interruzioni", s.access.unrestricted, a.allowBackground)
        if (!s.access.usage) Text(
            "Se Android blocca il primo: Impostazioni, App, Pila, menu ⋮ in alto, \"Consenti impostazioni con limitazioni\".",
            Modifier.padding(top = 6.dp), style = Pila.small, color = c.muted,
        )
    }
    Panel {
        Title(
            "Modalità precisa",
            if (s.access.precise) "Attiva: Pila legge i conti ufficiali di Android, app per app, background incluso."
            else "Android nasconde alle app il consumo in background delle altre. Con un computer puoi sbloccarlo, una volta sola: attiva il debug USB, collega il telefono ed esegui questi comandi." +
                if (android.os.Build.MANUFACTURER.lowercase() in setOf("oppo", "oneplus", "realme")) " Se vengono rifiutati, nelle opzioni sviluppatore disattiva anche il monitoraggio delle autorizzazioni." else "",
        )
        if (!s.access.precise) {
            Text(
                COMMANDS, Modifier.padding(top = 14.dp).fillMaxWidth().background(c.raised, RoundedCornerShape(14.dp)).padding(14.dp),
                style = Pila.tiny.copy(fontFamily = FontFamily.Monospace), color = c.ink,
            )
            val ctx = LocalContext.current
            var copied by remember { mutableStateOf(false) }
            TextButton({
                ctx.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("adb", COMMANDS))
                copied = true
            }) { Text(if (copied) "Copiati" else "Copia i comandi", style = Pila.strong, color = c.ink) }
        }
    }
    Panel {
        Title("Quanto consuma Pila")
        val k = s.cost
        Gap(4.dp)
        Fact(
            "Processore in background", k?.share?.let { "${Fmt.dec2(it * 100)}%" } ?: "in misura",
            k?.takeIf { it.share != null }?.let { "${Fmt.dec(it.cpuMs / 1000.0)} secondi di lavoro in ${Fmt.duration(it.ms)}" },
        )
        Text("Mentre la guardi pesa soprattutto lo schermo acceso, come per ogni app.", style = Pila.small, color = c.muted)
    }
    Panel {
        Title("Dati", "Pila conserva 45 giorni di letture, solo su questo telefono. Non ha accesso a Internet.")
        var ask by remember { mutableStateOf(false) }
        val ctx = LocalContext.current
        val scope = rememberCoroutineScope()
        var logged by remember { mutableStateOf(false) }
        TextButton({
            scope.launch {
                ctx.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("Pila", discharges()))
                logged = true
            }
        }, Modifier.padding(top = 4.dp)) { Text(if (logged) "Copiato" else "Copia il registro delle ultime scariche", style = Pila.strong, color = c.ink) }
        var copied by remember { mutableStateOf(false) }
        TextButton({
            scope.launch {
                ctx.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("Pila", diagnostics()))
                copied = true
            }
        }, Modifier.padding(top = 4.dp)) { Text(if (copied) "Copiati" else "Copia i dati tecnici", style = Pila.strong, color = c.ink) }
        TextButton({ ask = true }) { Text("Cancella lo storico", style = Pila.strong, color = c.severe) }
        if (ask) AlertDialog(
            onDismissRequest = { ask = false },
            title = { Text("Cancellare lo storico?") },
            text = { Text("Perderai consumi, ricariche e misure di capacità. Non si può annullare.") },
            confirmButton = { TextButton({ ask = false; onClear() }) { Text("Cancella", color = c.severe) } },
            dismissButton = { TextButton({ ask = false }) { Text("Annulla", color = c.ink) } },
        )
    }
}

@Composable
private fun Toggle(title: String, note: String, initial: Boolean, set: (Boolean) -> Unit) {
    var on by remember { mutableStateOf(initial) }
    Row(
        Modifier.fillMaxWidth().toggleable(on, role = Role.Switch) { on = it; set(it) }.padding(vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f).padding(end = 16.dp)) {
            Text(title, style = Pila.body, color = Pila.colors.ink)
            Text(note, style = Pila.small, color = Pila.colors.muted)
        }
        Switch(on, null)
    }
}

@Composable
private fun Permission(title: String, note: String, ok: Boolean, grant: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(end = 12.dp)) {
            Text(title, style = Pila.body, color = Pila.colors.ink)
            Text(note, style = Pila.small, color = Pila.colors.muted)
        }
        if (ok) Text("Attivo", style = Pila.small, color = Pila.colors.muted) else Pill("Attiva", false, grant)
    }
}

/** Campo numerico facoltativo: vuoto vuol dire automatico. */
@Composable
private fun NumberField(label: String, hint: String, help: String, initial: Int, range: IntRange, set: (Int) -> Unit) {
    var text by remember { mutableStateOf(if (initial > 0) "$initial" else "") }
    OutlinedTextField(
        text,
        { v ->
            text = v.filter(Char::isDigit).take(5)
            val n = text.toIntOrNull() ?: 0
            if (n == 0 || n in range) set(n)
        },
        Modifier.fillMaxWidth().padding(top = 12.dp), singleLine = true,
        label = { Text(label) }, placeholder = { Text(hint) }, supportingText = { Text(help) },
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
    )
}

private fun cellsNote(cells: CellLayout, phone: PhoneSpec?, prefs: Prefs): String {
    val series = cells == CellLayout.SERIES || (cells == CellLayout.AUTO && phone?.series == true)
    val measured = prefs.currentFactor
    return when {
        measured == 2 -> "Verificato in ricarica: il telefono misura una cella sola, quindi Pila raddoppia i watt."
        measured == 1 && series -> "Verificato in ricarica: il telefono dichiara già il totale delle due celle, quindi Pila non raddoppia."
        measured == 1 -> "Verificato in ricarica: le letture riguardano già tutta la batteria."
        series -> "Due celle in serie: Pila raddoppia le letture, e alla prossima ricarica verifica che sia giusto."
        else -> "Nessuna correzione. Alla prossima ricarica Pila verifica che sia giusto."
    }
}
