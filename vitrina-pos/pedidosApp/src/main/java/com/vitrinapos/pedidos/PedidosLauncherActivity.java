package com.vitrinapos.pedidos;

import android.content.Intent;

import com.google.androidbrowserhelper.trusted.LauncherActivity;
import com.google.androidbrowserhelper.trusted.TwaLauncher;

/**
 * La entrada de la app (el ícono "Pedidos" y los enlaces de las tiendas). Abre la página en Chrome a pantalla completa
 * (Trusted Web Activity) con la pantalla de entrada; los datos están en el manifiesto. Si el celular no tiene un navegador
 * que lo permita, la abre dentro de la app con {@link PedidosWebActivity}, que sí da la ubicación y la cámara (la
 * de Google no las da).
 */
public class PedidosLauncherActivity extends LauncherActivity {
    @Override
    protected TwaLauncher.FallbackStrategy getFallbackStrategy() {
        return (context, builder, providerPackage, completionCallback) -> {
            context.startActivity(new Intent(context, PedidosWebActivity.class).setData(builder.getUri()));
            if (completionCallback != null) completionCallback.run();
        };
    }
}
