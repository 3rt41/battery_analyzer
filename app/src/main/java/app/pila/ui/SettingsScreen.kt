package app.pila.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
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
fun SettingsScreen(s: UiState, prefs: Prefs, a: Actions, onChanged: () -> Unit, diagnostics: suspend () -> String, onClear: () -> Unit) {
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
        Toggle("Consumo anomalo a riposo", "Oltre il 3% all'ora a schermo spento", prefs.drainAlert) { prefs.drainAlert = it }
    }
    Panel {
        Title("Misure")
        val auto = s.facts?.designMah?.takeIf { prefs.designMah == 0 }
        NumberField(
            "Capacità di fabbrica (mAh)", auto?.let { "Automatica: ${Fmt.int(it)}" } ?: "Es. 5000",
            auto?.let { "Rilevata: ${Fmt.int(it)} mAh in totale. Serve a calcolare il degrado" } ?: "Il totale, non quello di una cella. Serve a calcolare il degrado", prefs.designMah, 500..30_000,
        ) { prefs.designMah = it; onChanged() }
        val phone = s.facts?.phone?.takeIf { prefs.maxChargeW == 0 }
        NumberField(
            "Ricarica massima (W)", phone?.let { "Automatica: ${it.maxW}" } ?: "Es. 45",
            phone?.let { "${it.name}: ${it.maxW} W" } ?: "Modello ${Build.MODEL} non riconosciuto, la trovi nella scheda tecnica", prefs.maxChargeW, 5..300,
        ) { prefs.maxChargeW = it; onChanged() }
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
            else "Android nasconde alle app il consumo in background delle altre. Con un computer puoi sbloccarlo, una volta sola: attiva il debug USB, collega il telefono ed esegui questi comandi.",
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
        Title("Dati", "Pila conserva 45 giorni di letture, solo su questo telefono. Non ha accesso a Internet.")
        var ask by remember { mutableStateOf(false) }
        val ctx = LocalContext.current
        val scope = rememberCoroutineScope()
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
    val series = cells == CellLayout.SERIES || (cells == CellLayout.AUTO && (phone?.series == true || prefs.seriesDetected))
    val what = when {
        cells == CellLayout.AUTO && series -> "Rilevate due celle in serie. "
        cells == CellLayout.AUTO -> "Nessuna correzione, salvo che le ricariche mostrino letture dimezzate."
        cells == CellLayout.SINGLE -> "Le letture valgono così come sono."
        cells == CellLayout.PARALLEL -> "In parallelo le correnti si sommano già: nessuna correzione."
        else -> ""
    }
    if (!series) return what
    return what + when {
        prefs.currentTotal && prefs.counterTotal -> "Le ricariche mostrano che il telefono dichiara già il totale: nessuna correzione."
        prefs.currentTotal -> "Carica residua raddoppiata; la corrente il telefono la dichiara già totale."
        prefs.counterTotal -> "Corrente e watt raddoppiati; la carica residua il telefono la dichiara già totale."
        else -> "Corrente, watt e capacità sono calcolati su entrambe le celle."
    }
}
