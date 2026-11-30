package com.godofdovah.treinorpg

import android.content.Context
import androidx.activity.result.ActivityResult
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.PermissionController
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import com.getcapacitor.JSObject
import com.getcapacitor.Plugin
import com.getcapacitor.PluginCall
import com.getcapacitor.PluginMethod
import com.getcapacitor.annotation.ActivityCallback
import com.getcapacitor.annotation.CapacitorPlugin
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.util.concurrent.TimeUnit

// Atualiza passos e calorias do dia no Firebase sozinho, de hora em hora, mesmo com o app fechado.
@CapacitorPlugin(name = "SyncFundo")
class SyncFundoPlugin : Plugin() {

    companion object {
        const val PERM_FUNDO = "android.permission.health.READ_HEALTH_DATA_IN_BACKGROUND"
        const val PREFS = "syncfundo"
        const val TRABALHO = "syncfundo"

        fun agendar(ctx: Context) {
            val rede = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()
            val req = PeriodicWorkRequestBuilder<SyncWorker>(1, TimeUnit.HOURS).setConstraints(rede).build()
            WorkManager.getInstance(ctx).enqueueUniquePeriodicWork(TRABALHO, ExistingPeriodicWorkPolicy.UPDATE, req)
        }
    }

    @PluginMethod
    fun configurar(call: PluginCall) {
        val refresh = call.getString("refreshToken")
        if (refresh.isNullOrEmpty()) { call.reject("sem token"); return }
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString("refresh", refresh)
            .putString("apiKey", call.getString("apiKey"))
            .putString("projeto", call.getString("projeto"))
            .putString("heroi", call.getString("heroi"))
            .apply()
        agendar(context)
        call.resolve()
    }

    @PluginMethod
    fun parar(call: PluginCall) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().clear().apply()
        WorkManager.getInstance(context).cancelUniqueWork(TRABALHO)
        call.resolve()
    }

    @PluginMethod
    fun rodarAgora(call: PluginCall) {
        WorkManager.getInstance(context).enqueue(OneTimeWorkRequestBuilder<SyncWorker>().build())
        call.resolve()
    }

    @PluginMethod
    fun estado(call: PluginCall) {
        CoroutineScope(Dispatchers.IO).launch { call.resolve(lerEstado()) }
    }

    @PluginMethod
    fun pedirPermissao(call: PluginCall) {
        try {
            val contrato = PermissionController.createRequestPermissionResultContract()
            val intent = contrato.createIntent(context, setOf(PERM_FUNDO))
            startActivityForResult(call, intent, "voltouPermissao")
        } catch (e: Exception) {
            call.reject("não deu para pedir: " + e.message)
        }
    }

    @ActivityCallback
    private fun voltouPermissao(call: PluginCall, result: ActivityResult) {
        CoroutineScope(Dispatchers.IO).launch { call.resolve(lerEstado()) }
    }

    private suspend fun lerEstado(): JSObject {
        val o = JSObject()
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        o.put("ultimo", prefs.getString("ultimo", ""))
        o.put("erro", prefs.getString("erro", ""))
        try {
            if (HealthConnectClient.getSdkStatus(context) != HealthConnectClient.SDK_AVAILABLE) {
                o.put("permissao", false); return o
            }
            val hc = HealthConnectClient.getOrCreate(context)
            o.put("permissao", hc.permissionController.getGrantedPermissions().contains(PERM_FUNDO))
        } catch (e: Exception) {
            o.put("permissao", false)
        }
        return o
    }
}
