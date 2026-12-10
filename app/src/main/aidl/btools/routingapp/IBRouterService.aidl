// Interfaz del servicio de rutas de la app BRouter (https://github.com/abrensch/brouter).
// Debe coincidir con la de BRouter: mismo paquete, nombre y firma.
package btools.routingapp;

import android.os.Bundle;

interface IBRouterService {
    // Devuelve el track (GPX si trackFormat=gpx) o un mensaje de error. Llamar fuera del hilo principal.
    String getTrackFromParams(in Bundle params);
}
