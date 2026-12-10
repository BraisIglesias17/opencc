package com.opencc.data

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.net.Uri
import android.os.Bundle
import android.os.IBinder
import android.util.Log
import btools.routingapp.IBRouterService
import com.opencc.core.route.RoadRouting
import com.opencc.core.route.RoutePoint
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Cliente del servicio de rutas offline de la app BRouter (instalada aparte). BRouter calcula
 * rutas en bici con sus propios datos de carreteras, sin conexión, en su propio proceso: OpenCC
 * no carga el grafo de calles en memoria.
 */
class BRouter(private val context: Context) {

    fun isInstalled(): Boolean = runCatching {
        context.packageManager.getPackageInfo(PACKAGE, 0)
        true
    }.getOrDefault(false)

    /** Intent para instalar BRouter: la tienda de apps si hay una, si no la página de F-Droid. */
    fun installIntent(): Intent =
        Intent(Intent.ACTION_VIEW, Uri.parse("market://details?id=$PACKAGE")).takeIf {
            it.resolveActivity(context.packageManager) != null
        } ?: Intent(Intent.ACTION_VIEW, Uri.parse("https://f-droid.org/packages/$PACKAGE/"))

    /** Calcula una ruta por carretera que pasa por [points] (inicio, puntos de paso y final). */
    suspend fun route(points: List<RoutePoint>, profile: String = DEFAULT_PROFILE): RoadRouting.Result {
        if (points.size < 2) return RoadRouting.Result.Error("Hacen falta al menos dos puntos")
        if (!isInstalled()) return RoadRouting.Result.Error("Instala la app BRouter para calcular rutas por carretera")
        val via = RoadRouting.viaPoints(points)
        val response = withService { service ->
            var r = service.getTrackFromParams(params(via) { putString("profile", profile) })
            // Si el perfil no existe en esta instalación de BRouter, se usa su perfil de bici por defecto.
            if (r != null && r.startsWith("Profile ")) {
                Log.w(TAG, r)
                r = service.getTrackFromParams(params(via) { putString("v", "bicycle"); putString("fast", "0") })
            }
            r
        } ?: return RoadRouting.Result.Error("No se pudo conectar con BRouter")
        return RoadRouting.parseResponse(response, via).also {
            if (it is RoadRouting.Result.Error) Log.w(TAG, "BRouter: $response")
        }
    }

    private fun params(via: List<RoutePoint>, extra: Bundle.() -> Unit) = Bundle().apply {
        putString("lonlats", RoadRouting.lonLats(via))
        putString("trackFormat", "gpx")
        putString("maxRunningTime", "60")
        extra()
    }

    /** Se conecta al servicio, ejecuta [block] en segundo plano y se desconecta. Null si no conecta. */
    private suspend fun <T> withService(block: (IBRouterService) -> T): T? {
        val binder = CompletableDeferred<IBinder>()
        val connection = object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName?, service: IBinder) { binder.complete(service) }
            override fun onServiceDisconnected(name: ComponentName?) = Unit
        }
        val intent = Intent().setComponent(ComponentName(PACKAGE, SERVICE))
        val bound = runCatching { context.bindService(intent, connection, Context.BIND_AUTO_CREATE) }.getOrDefault(false)
        try {
            if (!bound) return null
            val b = withTimeoutOrNull(15_000) { binder.await() } ?: return null
            return withContext(Dispatchers.IO) {
                runCatching { block(IBRouterService.Stub.asInterface(b)) }
                    .onFailure { Log.w(TAG, "Fallo llamando a BRouter", it) }
                    .getOrNull()
            }
        } finally {
            runCatching { context.unbindService(connection) }
        }
    }

    companion object {
        const val PACKAGE = "btools.routingapp"
        private const val SERVICE = "btools.routingapp.BRouterService"
        /** Perfil de BRouter para bici por carreteras y caminos asfaltados o pistas buenas. */
        const val DEFAULT_PROFILE = "trekking"
        private const val TAG = "OpenCC-brouter"
    }
}
