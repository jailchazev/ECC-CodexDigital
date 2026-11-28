package pe.codexdigital.eccmobile

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Hub
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.VideoLibrary
import androidx.compose.material3.*
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

private const val PREFS = "ecc_secure_preferences"
private const val TOKEN_KEY = "github_access_token"
private const val GH_CLIENT_KEY = "github_oauth_client_id"
private const val BACKEND_KEY = "backend_url"
private const val API_KEY_KEY = "backend_api_key"

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { ECCCodexDigitalApp(this) }
    }
}

private val codexColors = darkColorScheme(
    primary = Color(0xFF8B9DFF),
    background = Color(0xFF0B1020),
    surface = Color(0xFF151D31),
    secondary = Color(0xFF55D6BE)
)

private fun securePrefs(context: Context) = EncryptedSharedPreferences.create(
    context,
    PREFS,
    MasterKey.Builder(context).setKeyScheme(MasterKey.KeyScheme.AES256_GCM).build(),
    EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
    EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
)

private fun http(method: String, url: String, body: String? = null, bearer: String? = null, apiKey: String? = null): String {
    val connection = (URL(url).openConnection() as HttpURLConnection).apply {
        requestMethod = method
        connectTimeout = 15000
        readTimeout = 30000
        setRequestProperty("Accept", "application/json")
        if (body != null) {
            doOutput = true
            setRequestProperty("Content-Type", "application/json; charset=utf-8")
        }
        if (!bearer.isNullOrBlank()) setRequestProperty("Authorization", "Bearer $bearer")
    }
    try {
        if (body != null) connection.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
        val stream = if (connection.responseCode in 200..299) connection.inputStream else connection.errorStream
        val text = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
        if (connection.responseCode !in 200..299) {
            val message = runCatching { JSONObject(text).optString("detail", text) }.getOrDefault(text)
            throw IllegalStateException("HTTP ${connection.responseCode}: $message")
        }
        return text
    } finally { connection.disconnect() }
}

private fun formPost(url: String, form: Map<String, String>): JSONObject {
    val payload = form.entries.joinToString("&") {
        URLEncoder.encode(it.key, "UTF-8") + "=" + URLEncoder.encode(it.value, "UTF-8")
    }
    val c = (URL(url).openConnection() as HttpURLConnection).apply {
        requestMethod = "POST"; doOutput = true
        connectTimeout = 15000; readTimeout = 30000
        setRequestProperty("Accept", "application/json")
        setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
    }
    try {
        c.outputStream.use { it.write(payload.toByteArray(Charsets.UTF_8)) }
        val stream = if (c.responseCode in 200..299) c.inputStream else c.errorStream
        val text = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
        val json = JSONObject(text)
        if (c.responseCode !in 200..299 || json.has("error")) {
            throw IllegalStateException(json.optString("error_description", json.optString("error", text)))
        }
        return json
    } finally { c.disconnect() }
}

data class GithubRepo(val name: String, val description: String, val isPrivate: Boolean, val url: String)

@Composable
fun ECCCodexDigitalApp(context: Context) {
    MaterialTheme(colorScheme = codexColors) {
        val prefs = remember { securePrefs(context) }
        var screen by remember { mutableStateOf("Inicio") }
        var githubClient by remember { mutableStateOf(prefs.getString(GH_CLIENT_KEY, "") ?: "") }
        var backendUrl by remember { mutableStateOf(prefs.getString(BACKEND_KEY, "") ?: "") }
        var backendApiKey by remember { mutableStateOf(prefs.getString(API_KEY_KEY, "") ?: "") }
        var token by remember { mutableStateOf(prefs.getString(TOKEN_KEY, "") ?: "") }
        var deviceCode by remember { mutableStateOf("") }
        var userCode by remember { mutableStateOf("") }
        var verificationUrl by remember { mutableStateOf("https://github.com/login/device") }
        var repos by remember { mutableStateOf<List<GithubRepo>>(emptyList()) }
        var taskPrompt by remember { mutableStateOf("") }
        var patchText by remember { mutableStateOf("") }
        var output by remember { mutableStateOf("") }
        var busy by remember { mutableStateOf(false) }
        var status by remember { mutableStateOf("Prototipo funcional · backend y OAuth configurables") }
        val scope = rememberCoroutineScope()

        fun launchJob(job: suspend () -> String) {
            scope.launch {
                busy = true; output = ""
                try { output = withContext(Dispatchers.IO) { job() }; status = "Operación completada" }
                catch (e: Exception) { output = e.message ?: "Error inesperado"; status = "Revisa configuración o conexión" }
                finally { busy = false }
            }
        }

        Surface(Modifier.fillMaxSize(), color = codexColors.background) {
            Column(Modifier.fillMaxSize().padding(16.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    ECCBrandMark(Modifier.size(42.dp))
                    Column(Modifier.padding(start = 10.dp)) {
                        Text("ECC CodexDigital", fontSize = 22.sp, fontWeight = FontWeight.Bold)
                        Text("Centro de Ingeniería y Creación Digital", color = Color.LightGray, fontSize = 11.sp)
                        Text("CodexDigital-Perú · 0.3.0", color = codexColors.secondary, fontSize = 11.sp)
                    }
                }
                Spacer(Modifier.height(12.dp))
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf("Inicio", "GitHub", "Tareas", "Revisión", "Video", "Ajustes").forEach { item ->
                        TextButton(onClick = { screen = item }) { Text(item, fontSize = 11.sp) }
                    }
                }
                Divider(color = Color(0xFF26324B))
                Spacer(Modifier.height(10.dp))

                when (screen) {
                    "GitHub" -> {
                        Text("Mis proyectos · GitHub", style = MaterialTheme.typography.titleLarge)
                        Text("OAuth Device Flow; el token se guarda cifrado en el dispositivo.", color = Color.LightGray, fontSize = 12.sp)
                        Spacer(Modifier.height(8.dp))
                        if (token.isBlank()) {
                            Button(onClick = {
                                if (githubClient.isBlank()) { output = "Configura el OAuth Client ID en Ajustes."; return@Button }
                                launchJob {
                                    val j = formPost("https://github.com/login/device/code", mapOf(
                                        "client_id" to githubClient.trim(), "scope" to "repo read:user"
                                    ))
                                    deviceCode = j.getString("device_code")
                                    userCode = j.getString("user_code")
                                    verificationUrl = j.optString("verification_uri", "https://github.com/login/device")
                                    withContext(Dispatchers.Main) { output = "Código de autorización: $userCode\nAbre $verificationUrl y autoriza ECC." }
                                    "Código generado. Autoriza en GitHub y pulsa Confirmar autorización."
                                }
                            }, enabled = !busy) { Text("Conectar GitHub") }
                            if (userCode.isNotBlank()) {
                                Text("Código: $userCode", fontSize = 22.sp, fontWeight = FontWeight.Bold)
                                Button(onClick = { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(verificationUrl))) }) { Text("Abrir autorización GitHub") }
                                Button(onClick = {
                                    launchJob {
                                        var result: JSONObject? = null
                                        for (attempt in 0 until 24) {
                                            delay(5000)
                                            val j = formPost("https://github.com/login/oauth/access_token", mapOf(
                                                "client_id" to githubClient.trim(), "device_code" to deviceCode,
                                                "grant_type" to "urn:ietf:params:oauth:grant-type:device_code"
                                            ))
                                            if (j.has("access_token")) { result = j; break }
                                            if (j.optString("error") !in listOf("authorization_pending", "slow_down")) {
                                                throw IllegalStateException(j.optString("error_description", j.optString("error")))
                                            }
                                        }
                                        val access = result?.optString("access_token").orEmpty()
                                        if (access.isBlank()) throw IllegalStateException("No se recibió autorización. Intenta de nuevo.")
                                        withContext(Dispatchers.Main) {
                                            prefs.edit().putString(TOKEN_KEY, access).apply()
                                            token = access; userCode = ""; deviceCode = ""
                                        }
                                        "GitHub conectado. Token almacenado cifrado."
                                    }
                                }, enabled = !busy) { Text("Ya autoricé · Confirmar") }
                            }
                        } else {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text("Cuenta autorizada", color = codexColors.secondary)
                                Spacer(Modifier.weight(1f))
                                TextButton(onClick = {
                                    prefs.edit().remove(TOKEN_KEY).apply(); token = ""; repos = emptyList()
                                }) { Text("Desconectar") }
                            }
                            Button(onClick = {
                                launchJob {
                                    val j = JSONArray(http("GET", "https://api.github.com/user/repos?visibility=all&sort=updated&per_page=100", bearer = token))
                                    val parsed = (0 until j.length()).map { i ->
                                        val r = j.getJSONObject(i)
                                        GithubRepo(r.getString("full_name"), r.optString("description"), r.optBoolean("private"), r.getString("html_url"))
                                    }
                                    withContext(Dispatchers.Main) { repos = parsed }
                                    "Se cargaron ${parsed.size} repositorios."
                                }
                            }, enabled = !busy) { Text("Actualizar repositorios") }
                            LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                items(repos) { repo ->
                                    Card(colors = CardDefaults.cardColors(containerColor = codexColors.surface)) {
                                        Column(Modifier.padding(12.dp)) {
                                            Text(repo.name, fontWeight = FontWeight.Bold)
                                            Text(if (repo.isPrivate) "Privado" else "Público", color = codexColors.secondary, fontSize = 11.sp)
                                            Text(repo.description.ifBlank { "Sin descripción" }, fontSize = 12.sp)
                                            Text(repo.url, color = codexColors.primary, fontSize = 11.sp,
                                                modifier = Modifier.clickable { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(repo.url))) })
                                        }
                                    }
                                }
                            }
                        }
                    }
                    "Tareas" -> {
                        Text("Tareas de IA · planificación", style = MaterialTheme.typography.titleLarge)
                        Text("El backend produce un plan y, si se configura un proveedor, análisis asistido por modelo.", color = Color.LightGray, fontSize = 12.sp)
                        OutlinedTextField(taskPrompt, { taskPrompt = it }, label = { Text("¿Qué quieres planificar o analizar?") }, modifier = Modifier.fillMaxWidth(), minLines = 3)
                        Button(onClick = {
                            if (!backendUrl.startsWith("https://") || taskPrompt.isBlank()) { output = "Configura una URL HTTPS válida y escribe una tarea."; return@Button }
                            if (backendApiKey.isBlank()) { output = "Configura la clave de acceso ECC API en Ajustes."; return@Button }
                            launchJob { http("POST", "${backendUrl.trimEnd('/')}/api/v1/tasks/plan", JSONObject().put("prompt", taskPrompt).toString(), apiKey = backendApiKey) }
                        }, enabled = !busy) { Text("Crear plan") }
                    }
                    "Revisión" -> {
                        Text("Revisión y seguridad", style = MaterialTheme.typography.titleLarge)
                        Text("Pega un diff o fragmento. La herramienta analiza riesgos; no modifica ni aplica archivos.", color = Color.LightGray, fontSize = 12.sp)
                        OutlinedTextField(patchText, { patchText = it }, label = { Text("Diff / cambios propuestos") }, modifier = Modifier.fillMaxWidth(), minLines = 5)
                        Button(onClick = {
                            if (!backendUrl.startsWith("https://") || patchText.isBlank()) { output = "Configura una URL HTTPS válida y pega los cambios a revisar."; return@Button }
                            if (backendApiKey.isBlank()) { output = "Configura la clave de acceso ECC API en Ajustes."; return@Button }
                            launchJob { http("POST", "${backendUrl.trimEnd('/')}/api/v1/reviews/security", JSONObject().put("diff", patchText).toString(), apiKey = backendApiKey) }
                        }, enabled = !busy) { Text("Analizar cambios") }
                    }
                    "Video" -> {
                        Text("CodexVideo Studio", style = MaterialTheme.typography.titleLarge)
                        Text("Interfaz preparada. Los motores se conectarán como servicios independientes en una siguiente fase.", color = Color.LightGray)
                        listOf("MoneyPrinterTurbo" to "Videos automáticos con voz, música y subtítulos",
                            "HyperFrames" to "Motion graphics, escenas, narración y composición",
                            "OpenMontage" to "Coordinación del flujo de producción con agentes").forEach { (name, desc) ->
                            Card(Modifier.fillMaxWidth().padding(vertical = 4.dp), colors = CardDefaults.cardColors(containerColor = codexColors.surface)) {
                                Column(Modifier.padding(12.dp)) { Text(name, fontWeight = FontWeight.Bold); Text(desc, fontSize = 12.sp) }
                            }
                        }
                        Text("No se ejecutan modelos pesados en el móvil. Los motores se conectarán como servicios remotos.", color = codexColors.secondary, fontSize = 12.sp)
                        Button(onClick = {
                            if (!backendUrl.startsWith("https://") || backendApiKey.isBlank()) { output = "Configura una URL HTTPS y la clave ECC API en Ajustes."; return@Button }
                            launchJob { http("GET", "${backendUrl.trimEnd('/')}/api/v1/video/engines", apiKey = backendApiKey) }
                        }, enabled = !busy) { Text("Consultar estado de motores") }
                    }
                    "Ajustes" -> {
                        Text("Configuración de conexiones", style = MaterialTheme.typography.titleLarge)
                        OutlinedTextField(githubClient, { githubClient = it; prefs.edit().putString(GH_CLIENT_KEY, it).apply() },
                            label = { Text("GitHub OAuth App · Client ID") }, modifier = Modifier.fillMaxWidth())
                        Text("Client ID público. No introduzcas aquí un Client Secret.", color = Color.LightGray, fontSize = 11.sp)
                        OutlinedTextField(backendUrl, { backendUrl = it.trim(); prefs.edit().putString(BACKEND_KEY, it.trim()).apply() },
                            label = { Text("Backend URL HTTPS") }, modifier = Modifier.fillMaxWidth())
                        Button(onClick = {
                            launchJob { http("GET", "${backendUrl.trimEnd('/')}/health", apiKey = backendApiKey) }
                        }, enabled = backendUrl.startsWith("https://") && !busy) { Text("Probar backend") }
                        OutlinedTextField(backendApiKey, { backendApiKey = it; prefs.edit().putString(API_KEY_KEY, it).apply() }, label = { Text("Clave de acceso ECC API") }, visualTransformation = PasswordVisualTransformation(), modifier = Modifier.fillMaxWidth())
                        Text("Se guarda cifrada en el dispositivo. La clave del proveedor IA va únicamente en Render.", color = codexColors.secondary, fontSize = 12.sp)
                        Text("Firma corporativa: CodexDigital-Perú", color = Color.LightGray, fontSize = 12.sp)
                    }
                    else -> {
                        Text("¡Bienvenido a ECC CodexDigital!", style = MaterialTheme.typography.titleLarge)
                        Text("Centro de Ingeniería y Creación Digital", color = Color.LightGray, fontWeight = FontWeight.Medium)
                        Text("Tu espacio móvil para organizar proyectos, analizar código y preparar tareas de desarrollo.", color = Color.LightGray, fontSize = 13.sp)
                        Spacer(Modifier.height(8.dp))
                        Text("CodexDigital-Perú", color = codexColors.secondary, fontWeight = FontWeight.SemiBold)
                        Text("Versión 0.3.0 · Identidad corporativa", color = Color.LightGray, fontSize = 11.sp)
                        ModuleRow(Icons.Default.FolderOpen, "Mis proyectos", "OAuth seguro y listado de repositorios", { screen = "GitHub" })
                        ModuleRow(Icons.Default.Hub, "Tareas de IA", "Planificación mediante backend", { screen = "Tareas" })
                        ModuleRow(Icons.Default.Security, "Revisión y seguridad", "Análisis antes de aprobar cambios", { screen = "Revisión" })
                        ModuleRow(Icons.Default.VideoLibrary, "CodexVideo Studio", "Tres motores previstos; integración posterior", { screen = "Video" })
                        ModuleRow(Icons.Default.Code, "Ajustes", "Configura OAuth y URL de backend", { screen = "Ajustes" })
                    }
                }
                if (busy) { LinearProgressIndicator(Modifier.fillMaxWidth()); Text("Procesando…", fontSize = 12.sp) }
                if (output.isNotBlank()) {
                    Card(Modifier.fillMaxWidth().weight(1f, fill = false), colors = CardDefaults.cardColors(containerColor = Color(0xFF202B48))) {
                        Column(Modifier.padding(12.dp)) {
                            Text(status, color = codexColors.secondary, fontWeight = FontWeight.SemiBold)
                            Spacer(Modifier.height(6.dp))
                            Text(output, fontSize = 12.sp)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ModuleRow(icon: androidx.compose.ui.graphics.vector.ImageVector, title: String, subtitle: String, onClick: () -> Unit) {
    Card(Modifier.fillMaxWidth().clickable(onClick = onClick), colors = CardDefaults.cardColors(containerColor = codexColors.surface), shape = RoundedCornerShape(15.dp)) {
        Row(Modifier.padding(15.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(icon, null, tint = codexColors.primary)
            Column(Modifier.padding(start = 12.dp)) {
                Text(title, fontWeight = FontWeight.SemiBold)
                Text(subtitle, fontSize = 12.sp, color = Color.LightGray)
            }
        }
    }
    Spacer(Modifier.height(8.dp))
}


@Composable
private fun ECCBrandMark(modifier: Modifier = Modifier) {
    Canvas(modifier) {
        val w = size.width; val h = size.height
        val purple = Color(0xFF8B9DFF); val teal = Color(0xFF55D6BE)
        drawLine(purple, androidx.compose.ui.geometry.Offset(w * .36f, h * .22f), androidx.compose.ui.geometry.Offset(w * .14f, h * .5f), strokeWidth = w * .09f, cap = StrokeCap.Round)
        drawLine(purple, androidx.compose.ui.geometry.Offset(w * .14f, h * .5f), androidx.compose.ui.geometry.Offset(w * .36f, h * .78f), strokeWidth = w * .09f, cap = StrokeCap.Round)
        drawLine(purple, androidx.compose.ui.geometry.Offset(w * .64f, h * .22f), androidx.compose.ui.geometry.Offset(w * .86f, h * .5f), strokeWidth = w * .09f, cap = StrokeCap.Round)
        drawLine(purple, androidx.compose.ui.geometry.Offset(w * .86f, h * .5f), androidx.compose.ui.geometry.Offset(w * .64f, h * .78f), strokeWidth = w * .09f, cap = StrokeCap.Round)
        drawLine(teal, androidx.compose.ui.geometry.Offset(w * .42f, h * .5f), androidx.compose.ui.geometry.Offset(w * .58f, h * .5f), strokeWidth = w * .08f, cap = StrokeCap.Round)
        drawCircle(teal, radius = w * .07f, center = androidx.compose.ui.geometry.Offset(w * .5f, h * .5f))
    }
}
