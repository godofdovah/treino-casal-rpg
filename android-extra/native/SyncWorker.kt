package com.godofdovah.treinorpg

import android.content.Context
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.records.StepsRecord
import androidx.health.connect.client.records.TotalCaloriesBurnedRecord
import androidx.health.connect.client.records.metadata.DataOrigin
import androidx.health.connect.client.request.AggregateRequest
import androidx.health.connect.client.time.TimeRangeFilter
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter

// Lê passos e kcal de hoje na Conexão Saúde e grava no Firestore (só esses campos).
class SyncWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {

    override suspend fun doWork(): Result {
        val prefs = applicationContext.getSharedPreferences(SyncFundoPlugin.PREFS, Context.MODE_PRIVATE)
        val refresh = prefs.getString("refresh", null) ?: return Result.success()
        val apiKey = prefs.getString("apiKey", null) ?: return Result.success()
        val projeto = prefs.getString("projeto", null) ?: return Result.success()
        val heroi = prefs.getString("heroi", null) ?: return Result.success()
        fun erro(msg: String) { prefs.edit().putString("erro", msg).apply() }

        if (HealthConnectClient.getSdkStatus(applicationContext) != HealthConnectClient.SDK_AVAILABLE) { erro("sem Conexão Saúde"); return Result.success() }
        val hc = HealthConnectClient.getOrCreate(applicationContext)
        val ok = try { hc.permissionController.getGrantedPermissions() } catch (e: Exception) { emptySet() }
        if (!ok.contains(SyncFundoPlugin.PERM_FUNDO)) { erro("sem permissão em segundo plano"); return Result.success() }

        val zona = ZoneId.systemDefault()
        val hoje = LocalDate.now(zona)
        val inicio = hoje.atStartOfDay(zona).toInstant()
        val agora = Instant.now()

        suspend fun ler(origens: Set<DataOrigin>): Pair<Long, Double> {
            val r = hc.aggregate(AggregateRequest(
                setOf(StepsRecord.COUNT_TOTAL, TotalCaloriesBurnedRecord.ENERGY_TOTAL),
                TimeRangeFilter.between(inicio, agora), origens))
            return Pair(r[StepsRecord.COUNT_TOTAL] ?: 0L, r[TotalCaloriesBurnedRecord.ENERGY_TOTAL]?.inKilocalories ?: 0.0)
        }
        val (passos, kcal) = try {
            val todos = ler(emptySet())
            val samsung = try { ler(setOf(DataOrigin("com.sec.android.app.shealth"))) } catch (e: Exception) { Pair(0L, 0.0) }
            // passos: o total geral conta o celular em dobro; usa o do Samsung Health quando existe
            Pair(if (samsung.first > 0) samsung.first else todos.first, maxOf(todos.second, samsung.second))
        } catch (e: Exception) { erro("leitura: " + e.message); return Result.success() }
        if (passos == 0L && kcal < 1) return Result.success()

        return try {
            // troca o token guardado por um de acesso
            val tok = postar(URL("https://securetoken.googleapis.com/v1/token?key=$apiKey"),
                "grant_type=refresh_token&refresh_token=" + URLEncoder.encode(refresh, "UTF-8"),
                "application/x-www-form-urlencoded", null, null)
            val idToken = tok.getString("id_token")
            tok.optString("refresh_token").takeIf { it.isNotEmpty() }?.let { prefs.edit().putString("refresh", it).apply() }

            val data = hoje.format(DateTimeFormatter.ISO_LOCAL_DATE)
            val campos = JSONObject()
                .put("data", JSONObject().put("stringValue", data))
                .put("heroi", JSONObject().put("stringValue", heroi))
                .put("passos", JSONObject().put("integerValue", passos.toString()))
                .put("kcalTotais", JSONObject().put("integerValue", Math.round(kcal).toString()))
                .put("atualizado", JSONObject().put("integerValue", System.currentTimeMillis().toString()))
            val nome = "projects/$projeto/databases/(default)/documents/saude/${data}_$heroi"
            val mascara = org.json.JSONArray(listOf("data", "heroi", "passos", "kcalTotais", "atualizado"))
            val escrita = JSONObject().put("update", JSONObject().put("name", nome).put("fields", campos))
                .put("updateMask", JSONObject().put("fieldPaths", mascara))
            postar(URL("https://firestore.googleapis.com/v1/projects/$projeto/databases/(default)/documents:commit"),
                JSONObject().put("writes", org.json.JSONArray().put(escrita)).toString(), "application/json", idToken, null)

            val hora = LocalTime.now(zona).format(DateTimeFormatter.ofPattern("HH:mm"))
            prefs.edit().putString("ultimo", "$data $hora").putString("erro", "").apply()
            Result.success()
        } catch (e: IOException) {
            erro("rede: " + e.message); Result.retry()
        } catch (e: Exception) {
            erro("envio: " + e.message); Result.success()
        }
    }

    private fun postar(url: URL, corpo: String, tipo: String, token: String?, metodo: String?): JSONObject {
        val c = url.openConnection() as HttpURLConnection
        c.requestMethod = "POST"
        if (metodo != null) c.setRequestProperty("X-HTTP-Method-Override", metodo)
        c.setRequestProperty("Content-Type", tipo)
        if (token != null) c.setRequestProperty("Authorization", "Bearer $token")
        c.connectTimeout = 20000; c.readTimeout = 20000
        c.doOutput = true
        c.outputStream.use { it.write(corpo.toByteArray(Charsets.UTF_8)) }
        val codigo = c.responseCode
        val texto = (if (codigo in 200..299) c.inputStream else c.errorStream)?.bufferedReader()?.use { it.readText() } ?: ""
        if (codigo !in 200..299) throw IllegalStateException("HTTP $codigo $texto".take(200))
        return if (texto.isBlank()) JSONObject() else JSONObject(texto)
    }
}
