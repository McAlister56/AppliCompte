package com.example.comptes

import android.app.DatePickerDialog
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.List
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import java.text.NumberFormat
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.util.Locale
import java.util.concurrent.TimeUnit

private val DF = DateTimeFormatter.ofPattern("dd/MM/yyyy")
private fun money(v: Double): String = NumberFormat.getCurrencyInstance(Locale.FRANCE).format(v)

class MainActivity : ComponentActivity() {
    private var tick by mutableIntStateOf(0)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WorkManager.getInstance(this).enqueueUniquePeriodicWork(
            "rollover", ExistingPeriodicWorkPolicy.KEEP,
            PeriodicWorkRequestBuilder<RolloverWorker>(12, TimeUnit.HOURS).build()
        )
        setContent { MaterialTheme { App(tick) } }
    }

    override fun onResume() { super.onResume(); tick++ }
}

@Composable
fun App(tick: Int) {
    val ctx = LocalContext.current
    var state by remember { mutableStateOf(Store.rollover(ctx)) }
    LaunchedEffect(tick) { state = Store.rollover(ctx) }
    fun act(f: (State) -> State) { val n = f(Store.rollover(ctx)); Store.save(ctx, n); state = n }
    var tab by remember { mutableIntStateOf(0) }

    Scaffold(bottomBar = {
        NavigationBar {
            NavigationBarItem(selected = tab == 0, onClick = { tab = 0 }, icon = { Icon(Icons.Default.Home, null) }, label = { Text("Accueil") })
            NavigationBarItem(selected = tab == 1, onClick = { tab = 1 }, icon = { Icon(Icons.Default.List, null) }, label = { Text("Frais fixes") })
        }
    }) { pad ->
        Box(Modifier.padding(pad)) {
            if (tab == 0) Home(
                state,
                onSalary = { a, l, d -> act { Store.addSalary(it, a, l, d) } },
                onExpense = { a, l, d -> act { Store.addExpense(it, a, l, d) } },
                onDelete = { id -> act { s -> s.copy(txs = s.txs.filter { it.id != id }) } },
                onExport = {
                    val ok = Exporter.export(ctx, Store.load(ctx))
                    Toast.makeText(ctx, if (ok) "Exporté dans Téléchargements" else "Échec de l'export", Toast.LENGTH_LONG).show()
                }
            ) else FixedScreen(
                state,
                onSave = { id, n, a -> act { s ->
                    if (id == null) s.copy(fixed = s.fixed + Fixed(newId(), n, a))
                    else s.copy(fixed = s.fixed.map { if (it.id == id) Fixed(id, n, a) else it })
                } },
                onDelete = { id -> act { s -> s.copy(fixed = s.fixed.filter { it.id != id }) } }
            )
        }
    }
}

@Composable
fun Home(
    s: State,
    onSalary: (Double, String, LocalDate) -> Unit,
    onExpense: (Double, String, LocalDate) -> Unit,
    onDelete: (String) -> Unit,
    onExport: () -> Unit
) {
    var dlg by remember { mutableIntStateOf(0) }
    val ym = YearMonth.parse(s.month)
    val title = ym.month.getDisplayName(TextStyle.FULL, Locale.FRANCE).replaceFirstChar { it.uppercase() } + " " + ym.year
    val good = s.balance >= 0
    Column(Modifier.fillMaxSize().padding(16.dp)) {
        Text(title, style = MaterialTheme.typography.titleMedium)
        Spacer(Modifier.height(8.dp))
        Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = if (good) Color(0xFFE3F4E6) else Color(0xFFFBE3E1))) {
            Column(Modifier.fillMaxWidth().padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Text("Il me reste", color = Color.DarkGray)
                Text(money(s.balance), fontSize = 44.sp, fontWeight = FontWeight.Bold, color = if (good) Color(0xFF1B6E2F) else Color(0xFFB3261E))
                if (!s.fixedApplied) Text("En attente du salaire…", color = Color.DarkGray)
            }
        }
        Spacer(Modifier.height(12.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = { dlg = 1 }, Modifier.weight(1f)) { Text("+ Salaire") }
            Button(onClick = { dlg = 2 }, Modifier.weight(1f)) { Text("+ Dépense") }
        }
        Spacer(Modifier.height(8.dp))
        LazyColumn(Modifier.weight(1f)) {
            items(s.txs.sortedByDescending { it.date }, key = { it.id }) { t ->
                val plus = t.kind == "SALARY"
                Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(t.label, fontWeight = FontWeight.Medium)
                        Text(LocalDate.parse(t.date).format(DF) + if (t.kind == "FIXED") " · frais fixe" else "", fontSize = 12.sp, color = Color.Gray)
                    }
                    Text((if (plus) "+" else "−") + money(t.amount), color = if (plus) Color(0xFF1B6E2F) else Color(0xFFB3261E))
                    IconButton(onClick = { onDelete(t.id) }) { Icon(Icons.Default.Delete, "Supprimer") }
                }
                HorizontalDivider()
            }
        }
        TextButton(onClick = onExport, Modifier.align(Alignment.CenterHorizontally)) { Text("Exporter maintenant en Excel") }
    }
    if (dlg == 1) TxDialog("Salaire reçu", "Source (facultatif)", { dlg = 0 }) { a, l, d -> onSalary(a, l, d); dlg = 0 }
    if (dlg == 2) TxDialog("Nouvelle dépense", "Commerce", { dlg = 0 }) { a, l, d -> onExpense(a, l, d); dlg = 0 }
}

@Composable
fun TxDialog(title: String, nameLabel: String, onDismiss: () -> Unit, onOk: (Double, String, LocalDate) -> Unit) {
    val ctx = LocalContext.current
    var amount by remember { mutableStateOf("") }
    var name by remember { mutableStateOf("") }
    var date by remember { mutableStateOf(LocalDate.now()) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(amount, { amount = it }, label = { Text("Montant (€)") }, singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
                OutlinedTextField(name, { name = it }, label = { Text(nameLabel) }, singleLine = true)
                OutlinedButton(onClick = {
                    DatePickerDialog(ctx, { _, y, m, d -> date = LocalDate.of(y, m + 1, d) }, date.year, date.monthValue - 1, date.dayOfMonth).show()
                }) { Text("Date : " + date.format(DF)) }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                val a = amount.replace(',', '.').toDoubleOrNull()
                if (a != null && a > 0) onOk(a, name.trim(), date)
            }) { Text("Valider") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Annuler") } }
    )
}

@Composable
fun FixedScreen(s: State, onSave: (String?, String, Double) -> Unit, onDelete: (String) -> Unit) {
    var editing by remember { mutableStateOf<Fixed?>(null) }
    var adding by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxSize().padding(16.dp)) {
        Text("Frais fixes", style = MaterialTheme.typography.titleLarge)
        Text("Total : " + money(s.fixed.sumOf { it.amount }) + " · déduit automatiquement à la saisie du salaire", fontSize = 13.sp, color = Color.Gray)
        Spacer(Modifier.height(8.dp))
        Button(onClick = { adding = true }, Modifier.fillMaxWidth()) { Text("+ Nouveau frais fixe") }
        LazyColumn(Modifier.weight(1f)) {
            items(s.fixed, key = { it.id }) { f ->
                Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(f.name, Modifier.weight(1f), fontWeight = FontWeight.Medium)
                    Text(money(f.amount))
                    IconButton(onClick = { editing = f }) { Icon(Icons.Default.Edit, "Modifier") }
                    IconButton(onClick = { onDelete(f.id) }) { Icon(Icons.Default.Delete, "Supprimer") }
                }
                HorizontalDivider()
            }
        }
    }
    if (adding) FixedDialog(null, { adding = false }) { n, a -> onSave(null, n, a); adding = false }
    editing?.let { f -> FixedDialog(f, { editing = null }) { n, a -> onSave(f.id, n, a); editing = null } }
}

@Composable
fun FixedDialog(initial: Fixed?, onDismiss: () -> Unit, onOk: (String, Double) -> Unit) {
    var name by remember { mutableStateOf(initial?.name ?: "") }
    var amount by remember { mutableStateOf(initial?.amount?.toString() ?: "") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (initial == null) "Nouveau frais fixe" else "Modifier le frais fixe") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(name, { name = it }, label = { Text("Nom (loyer, assurance…)") }, singleLine = true)
                OutlinedTextField(amount, { amount = it }, label = { Text("Montant mensuel (€)") }, singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
            }
        },
        confirmButton = {
            TextButton(onClick = {
                val a = amount.replace(',', '.').toDoubleOrNull()
                if (a != null && a > 0 && name.isNotBlank()) onOk(name.trim(), a)
            }) { Text("Enregistrer") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Annuler") } }
    )
}
