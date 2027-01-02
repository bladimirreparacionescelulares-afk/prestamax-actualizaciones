package com.vitrinapos.pedidos;

import android.Manifest;
import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.ClipData;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Parcelable;
import android.provider.MediaStore;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.webkit.CookieManager;
import android.webkit.GeolocationPermissions;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceError;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.core.content.FileProvider;

import java.io.File;
import java.net.URISyntaxException;

/**
 * La página de Vitrina Pedidos dentro de la app, para los celulares sin un Chrome que abra la Trusted Web Activity.
 * A pantalla completa como en Chrome, con: la pantalla de entrada mientras carga, "Usar mi ubicación" (pide el permiso
 * de Android), la foto del comprobante o de la lista (galería o cámara), los enlaces de WhatsApp y Google Maps en sus
 * apps, y un aviso de "Sin conexión" con Reintentar.
 */
public class PedidosWebActivity extends Activity {
    private static final int PEDIR_UBICACION = 1;
    private static final int ELEGIR_FOTO = 2;

    private WebView web;
    private View entrada;
    private View sinConexion;
    private boolean fallo;

    private GeolocationPermissions.Callback ubicacionCallback;
    private String ubicacionOrigen;
    private ValueCallback<Uri[]> fotoCallback;
    private Uri fotoCamara;
    private File fotoArchivo;

    @Override
    protected void onCreate(Bundle guardado) {
        super.onCreate(guardado);
        try {
            web = new WebView(this);
        } catch (RuntimeException e) {
            // Sin "Android System WebView" (desactivado o actualizándose): se abre en otro navegador o se explica qué hacer.
            web = null;
            sinWebView(direccion(getIntent()));
            return;
        }
        FrameLayout raiz = new FrameLayout(this);
        raiz.addView(web, lleno());
        entrada = crearEntrada();
        raiz.addView(entrada, lleno());
        sinConexion = crearSinConexion();
        sinConexion.setVisibility(View.GONE);
        raiz.addView(sinConexion, lleno());
        setContentView(raiz);

        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setDatabaseEnabled(true);
        s.setGeolocationEnabled(true);
        s.setAllowFileAccess(false);
        s.setAllowContentAccess(false);
        s.setMediaPlaybackRequiresUserGesture(true);
        s.setMixedContentMode(WebSettings.MIXED_CONTENT_NEVER_ALLOW);
        s.setSupportMultipleWindows(false);
        CookieManager.getInstance().setAcceptCookie(true);
        // La página segura del banco (Tarjeta ahora) puede necesitar sus cookies.
        CookieManager.getInstance().setAcceptThirdPartyCookies(web, true);
        web.setWebViewClient(new Cliente());
        web.setWebChromeClient(new Navegador());

        if (guardado != null && web.restoreState(guardado) != null) entrada.setVisibility(View.GONE);
        else web.loadUrl(direccion(getIntent()));
    }

    private static FrameLayout.LayoutParams lleno() {
        return new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
    }

    private int dp(int v) {
        return Math.round(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, getResources().getDisplayMetrics()));
    }

    /** La misma pantalla de entrada que muestra Chrome: el ícono y "Vitrina Pedidos" sobre el fondo claro. */
    private View crearEntrada() {
        FrameLayout f = new FrameLayout(this);
        f.setBackgroundColor(getColor(R.color.fondo));
        ImageView img = new ImageView(this);
        img.setImageResource(R.drawable.splash);
        img.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
        f.addView(img, new FrameLayout.LayoutParams(dp(300), ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER));
        f.setClickable(true);
        return f;
    }

    private void sinWebView(String url) {
        // Un navegador que no sea esta misma app (los enlaces de Vitrina Pedidos la abren a ella).
        Intent ver = new Intent(Intent.ACTION_VIEW, Uri.parse(url)).addCategory(Intent.CATEGORY_BROWSABLE);
        for (ResolveInfo r : getPackageManager().queryIntentActivities(ver, 0)) {
            if (r.activityInfo == null || getPackageName().equals(r.activityInfo.packageName)) continue;
            try {
                startActivity(ver.setPackage(r.activityInfo.packageName));
                finish();
                return;
            } catch (RuntimeException ignorada) {
                // Se prueba el siguiente.
            }
        }
        setContentView(aviso("🌐", getString(R.string.sin_navegador_titulo), getString(R.string.sin_navegador_texto), getString(R.string.instalar_chrome), v -> {
            try {
                startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse("market://details?id=com.android.chrome")));
            } catch (ActivityNotFoundException e) {
                abrirAfuera(Uri.parse("https://play.google.com/store/apps/details?id=com.android.chrome"));
            }
        }));
    }

    private View crearSinConexion() {
        return aviso("📶", getString(R.string.sin_conexion_titulo), getString(R.string.sin_conexion_texto), getString(R.string.reintentar), v -> {
            fallo = false;
            sinConexion.setVisibility(View.GONE);
            web.reload();
        });
    }

    /** Un aviso a pantalla completa: ícono, título, explicación y un botón verde. */
    private View aviso(String emoji, String titulo, String texto, String boton, View.OnClickListener accion) {
        LinearLayout l = new LinearLayout(this);
        l.setOrientation(LinearLayout.VERTICAL);
        l.setGravity(Gravity.CENTER);
        l.setPadding(dp(32), dp(32), dp(32), dp(32));
        l.setBackgroundColor(getColor(R.color.fondo));
        l.setClickable(true);
        TextView icono = new TextView(this);
        icono.setText(emoji);
        icono.setTextSize(44);
        icono.setGravity(Gravity.CENTER);
        l.addView(icono);
        TextView t = new TextView(this);
        t.setText(titulo);
        t.setTextSize(22);
        t.setTypeface(Typeface.DEFAULT_BOLD);
        t.setTextColor(getColor(R.color.texto));
        t.setGravity(Gravity.CENTER);
        t.setPadding(0, dp(12), 0, dp(6));
        l.addView(t);
        TextView d = new TextView(this);
        d.setText(texto);
        d.setTextSize(16);
        d.setTextColor(getColor(R.color.gris));
        d.setGravity(Gravity.CENTER);
        l.addView(d);
        Button b = new Button(this);
        b.setText(boton);
        b.setAllCaps(false);
        b.setTextSize(16);
        b.setTextColor(getColor(R.color.blanco));
        b.setBackgroundTintList(android.content.res.ColorStateList.valueOf(getColor(R.color.verde)));
        LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        bp.topMargin = dp(22);
        b.setMinWidth(dp(180));
        b.setOnClickListener(accion);
        l.addView(b, bp);
        return l;
    }

    private boolean esNuestra(Uri u) {
        return u != null && "https".equals(u.getScheme()) && getString(R.string.pedidos_host).equalsIgnoreCase(u.getHost());
    }

    /** La dirección que se abre: la del enlace (una tienda) si es de Vitrina Pedidos; si no, el inicio de la app. */
    private String direccion(Intent i) {
        Uri d = i == null ? null : i.getData();
        return esNuestra(d) ? d.toString() : getString(R.string.pedidos_url);
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        if (web != null && intent.getData() != null) web.loadUrl(direccion(intent));
    }

    @Override
    @SuppressWarnings("deprecation")
    public void onBackPressed() {
        if (web != null && sinConexion.getVisibility() != View.VISIBLE && web.canGoBack()) web.goBack();
        else super.onBackPressed();
    }

    @Override
    protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        if (web != null) web.saveState(out);
    }

    @Override
    protected void onPause() {
        if (web != null) web.onPause();
        super.onPause();
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (web != null) web.onResume();
    }

    @Override
    protected void onDestroy() {
        if (web != null) web.destroy();
        super.onDestroy();
    }

    private void ocultarEntrada() {
        if (entrada.getVisibility() != View.VISIBLE) return;
        entrada.animate().alpha(0f).setDuration(250).withEndAction(() -> entrada.setVisibility(View.GONE)).start();
    }

    private boolean abrirAfuera(Uri u) {
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, u));
        } catch (ActivityNotFoundException e) {
            Toast.makeText(this, R.string.sin_app, Toast.LENGTH_SHORT).show();
        }
        return true;
    }

    /** intent://… (lo usan algunas páginas para abrir una app): se abre la app, o su página si no está instalada. */
    private boolean abrirIntent(String url) {
        try {
            Intent i = Intent.parseUri(url, Intent.URI_INTENT_SCHEME);
            i.addCategory(Intent.CATEGORY_BROWSABLE);
            i.setComponent(null);
            i.setSelector(null);
            try {
                startActivity(i);
            } catch (ActivityNotFoundException e) {
                String respaldo = i.getStringExtra("browser_fallback_url");
                if (respaldo != null && respaldo.startsWith("https://")) abrirAfuera(Uri.parse(respaldo));
                else Toast.makeText(this, R.string.sin_app, Toast.LENGTH_SHORT).show();
            }
        } catch (URISyntaxException e) {
            Toast.makeText(this, R.string.sin_app, Toast.LENGTH_SHORT).show();
        }
        return true;
    }

    private class Cliente extends WebViewClient {
        @Override
        public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest r) {
            Uri u = r.getUrl();
            String esquema = u.getScheme() == null ? "" : u.getScheme().toLowerCase();
            if (esquema.equals("http") || esquema.equals("https")) {
                if (esNuestra(u) || !r.isForMainFrame()) return false;
                // Un enlace que la persona tocó hacia afuera (WhatsApp, Google Maps) abre en su app. Lo que la página
                // abre sola (las redirecciones del banco al pagar con tarjeta) sigue adentro.
                return r.hasGesture() && abrirAfuera(u);
            }
            if (esquema.equals("intent")) return abrirIntent(u.toString());
            // tel:, mailto:, whatsapp:, geo:…
            return abrirAfuera(u);
        }

        @Override
        @SuppressWarnings("deprecation")
        public boolean shouldOverrideUrlLoading(WebView v, String url) {
            // Solo Android 6 (sin saber si la persona tocó el enlace): las páginas siguen adentro.
            Uri u = Uri.parse(url);
            String esquema = u.getScheme() == null ? "" : u.getScheme().toLowerCase();
            if (esquema.equals("http") || esquema.equals("https")) return false;
            if (esquema.equals("intent")) return abrirIntent(url);
            return abrirAfuera(u);
        }

        @Override
        public void onPageCommitVisible(WebView v, String url) {
            if (!fallo) ocultarEntrada();
        }

        @Override
        public void onPageFinished(WebView v, String url) {
            if (!fallo) ocultarEntrada();
        }

        @Override
        public void onReceivedError(WebView v, WebResourceRequest r, WebResourceError e) {
            if (!r.isForMainFrame()) return;
            fallo = true;
            entrada.setVisibility(View.GONE);
            sinConexion.setVisibility(View.VISIBLE);
        }
    }

    private class Navegador extends WebChromeClient {
        @Override
        public void onGeolocationPermissionsShowPrompt(String origen, GeolocationPermissions.Callback cb) {
            if (!esNuestra(Uri.parse(origen))) {
                cb.invoke(origen, false, false);
                return;
            }
            if (tieneUbicacion()) {
                cb.invoke(origen, true, false);
                return;
            }
            ubicacionOrigen = origen;
            ubicacionCallback = cb;
            requestPermissions(new String[]{Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION}, PEDIR_UBICACION);
        }

        @Override
        public void onGeolocationPermissionsHidePrompt() {
            ubicacionCallback = null;
            ubicacionOrigen = null;
        }

        @Override
        public boolean onShowFileChooser(WebView v, ValueCallback<Uri[]> cb, FileChooserParams p) {
            if (fotoCallback != null) fotoCallback.onReceiveValue(null);
            fotoCallback = cb;
            Intent camara = soloImagenes(p) ? intentCamara() : null;
            Intent abrir;
            if (camara != null && p.isCaptureEnabled()) {
                abrir = camara;
            } else {
                Intent elegir = p.createIntent();
                if (p.getMode() == FileChooserParams.MODE_OPEN_MULTIPLE) elegir.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
                abrir = Intent.createChooser(elegir, getString(R.string.elegir_foto));
                if (camara != null) abrir.putExtra(Intent.EXTRA_INITIAL_INTENTS, new Parcelable[]{camara});
            }
            try {
                startActivityForResult(abrir, ELEGIR_FOTO);
                return true;
            } catch (ActivityNotFoundException e) {
                fotoCallback = null;
                return false;
            }
        }
    }

    private boolean tieneUbicacion() {
        return checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
            || checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED;
    }

    private static boolean soloImagenes(WebChromeClient.FileChooserParams p) {
        String[] tipos = p.getAcceptTypes();
        if (tipos == null || tipos.length == 0) return true;
        for (String t : tipos) if (t == null || t.isEmpty() || t.startsWith("image/") || t.equals("*/*")) return true;
        return false;
    }

    /** Tomar la foto con la app de cámara del celular; se guarda en la caché de la app. */
    private Intent intentCamara() {
        try {
            File dir = new File(getCacheDir(), "fotos");
            if (!dir.isDirectory() && !dir.mkdirs()) return null;
            File[] viejas = dir.listFiles();
            if (viejas != null) for (File f : viejas) if (System.currentTimeMillis() - f.lastModified() > 86_400_000L) f.delete();
            fotoArchivo = new File(dir, "foto-" + System.currentTimeMillis() + ".jpg");
            fotoCamara = FileProvider.getUriForFile(this, getPackageName() + ".archivos", fotoArchivo);
            Intent i = new Intent(MediaStore.ACTION_IMAGE_CAPTURE);
            i.putExtra(MediaStore.EXTRA_OUTPUT, fotoCamara);
            i.setClipData(ClipData.newRawUri("", fotoCamara));
            i.addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION | Intent.FLAG_GRANT_READ_URI_PERMISSION);
            return i.resolveActivity(getPackageManager()) != null ? i : null;
        } catch (RuntimeException e) {
            fotoCamara = null;
            fotoArchivo = null;
            return null;
        }
    }

    @Override
    public void onRequestPermissionsResult(int code, String[] permisos, int[] resultados) {
        super.onRequestPermissionsResult(code, permisos, resultados);
        if (code != PEDIR_UBICACION || ubicacionCallback == null) return;
        boolean ok = false;
        for (int r : resultados) ok |= r == PackageManager.PERMISSION_GRANTED;
        ubicacionCallback.invoke(ubicacionOrigen, ok, false);
        ubicacionCallback = null;
        ubicacionOrigen = null;
    }

    @Override
    protected void onActivityResult(int code, int resultado, Intent datos) {
        super.onActivityResult(code, resultado, datos);
        if (code != ELEGIR_FOTO || fotoCallback == null) return;
        Uri[] elegidas = null;
        if (resultado == RESULT_OK) {
            ClipData varias = datos == null ? null : datos.getClipData();
            if (varias != null && varias.getItemCount() > 0) {
                elegidas = new Uri[varias.getItemCount()];
                for (int i = 0; i < elegidas.length; i++) elegidas[i] = varias.getItemAt(i).getUri();
            } else if (datos != null && datos.getData() != null) {
                elegidas = new Uri[]{datos.getData()};
            } else if (fotoArchivo != null && fotoArchivo.length() > 0) {
                elegidas = new Uri[]{fotoCamara};
            }
        }
        fotoCallback.onReceiveValue(elegidas);
        fotoCallback = null;
    }
}
