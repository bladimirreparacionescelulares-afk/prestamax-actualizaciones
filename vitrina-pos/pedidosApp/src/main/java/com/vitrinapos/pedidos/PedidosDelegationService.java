package com.vitrinapos.pedidos;

import com.google.androidbrowserhelper.locationdelegation.LocationDelegationExtraCommandHandler;
import com.google.androidbrowserhelper.trusted.DelegationService;

/**
 * Cuando la página pide la ubicación ("Usar mi ubicación"), Chrome se la pide a la app: se usa el permiso de ubicación que
 * el cliente le dio a Vitrina Pedidos en Ajustes (y, si todavía no lo dio, la app se lo pregunta). Sin este servicio
 * Chrome usaba su propio permiso y la página decía "No se pudo" aunque la app tuviera el permiso.
 */
public class PedidosDelegationService extends DelegationService {
    @Override
    public void onCreate() {
        super.onCreate();
        registerExtraCommandHandler(new LocationDelegationExtraCommandHandler());
    }
}
