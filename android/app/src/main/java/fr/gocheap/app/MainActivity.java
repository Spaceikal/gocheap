package fr.gocheap.app;

import android.Manifest;
import android.app.Activity;
import android.content.ContentValues;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.provider.ContactsContract;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.provider.MediaStore;
import android.webkit.*;
import androidx.webkit.WebViewAssetLoader;
import java.io.File;
import java.io.FileOutputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;

/** GoCheap : l'appli web embarquée (assets/www) servie en https local, APIs en direct. */
public class MainActivity extends Activity {
    private static final String HOST = "appassets.androidplatform.net";
    private WebView web;
    private ValueCallback<Uri[]> fileCb;
    private GeolocationPermissions.Callback geoCb; private String geoOrigin;
    private String pendingSms;

    /** Ouvre Messages sur la conversation du numéro (ou une nouvelle conversation), texte prérempli. */
    private void openSms(String number, String text) {
        Uri to = Uri.parse("smsto:" + (number == null ? "" : Uri.encode(number)));
        Intent i = new Intent(Intent.ACTION_SENDTO, to);
        i.putExtra("sms_body", text);
        try { startActivity(i); }
        catch (Exception e) {
            Intent s = new Intent(Intent.ACTION_SEND);
            s.setType("text/plain"); s.putExtra(Intent.EXTRA_TEXT, text);
            startActivity(Intent.createChooser(s, "Envoyer le récap"));
        }
    }

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        web = new WebView(this);
        web.setBackgroundColor(0xFF0B1020); // même fond que l'animation d'ouverture
        setContentView(web);
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setDatabaseEnabled(true);
        s.setGeolocationEnabled(true);
        s.setAllowFileAccess(false);
        s.setAllowContentAccess(false);

        final WebViewAssetLoader loader = new WebViewAssetLoader.Builder()
            .setDomain(HOST).addPathHandler("/", new WebViewAssetLoader.AssetsPathHandler(this)).build();

        web.setWebViewClient(new WebViewClient() {
            @Override public WebResourceResponse shouldInterceptRequest(WebView v, WebResourceRequest r) {
                return loader.shouldInterceptRequest(r.getUrl());
            }
            @Override public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest r) {
                Uri u = r.getUrl();
                if (HOST.equals(u.getHost())) return false;
                try { startActivity(new Intent(Intent.ACTION_VIEW, u)); } catch (Exception ignored) {}
                return true; // liens externes (sanef.com…) : navigateur du téléphone
            }
        });
        web.setWebChromeClient(new WebChromeClient() {
            @Override public void onGeolocationPermissionsShowPrompt(String origin, GeolocationPermissions.Callback cb) {
                if (Build.VERSION.SDK_INT >= 23 && checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
                    geoCb = cb; geoOrigin = origin;
                    requestPermissions(new String[]{Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION}, 1);
                } else cb.invoke(origin, true, false);
            }
            @Override public boolean onShowFileChooser(WebView v, ValueCallback<Uri[]> cb, FileChooserParams p) {
                externalAction = true;
                if (fileCb != null) fileCb.onReceiveValue(null);
                fileCb = cb;
                Intent i = new Intent(Intent.ACTION_GET_CONTENT); i.addCategory(Intent.CATEGORY_OPENABLE); i.setType("*/*");
                try { startActivityForResult(Intent.createChooser(i, "Importer un CSV"), 2); } catch (Exception e) { fileCb = null; return false; }
                return true;
            }
        });
        web.addJavascriptInterface(new Bridge(), "GoCheapAndroid");
        if (b != null) pendingSms = b.getString("pendingSms");
        if (b != null) web.restoreState(b); else web.loadUrl("https://" + HOST + "/www/index.html");
    }

    @Override public void onRequestPermissionsResult(int code, String[] perms, int[] res) {
        if (code == 1 && geoCb != null) {
            geoCb.invoke(geoOrigin, res.length > 0 && res[0] == PackageManager.PERMISSION_GRANTED, false);
            geoCb = null;
        }
    }
    @Override protected void onActivityResult(int code, int result, Intent data) {
        if (code == 3) {
            String text = pendingSms; pendingSms = null;
            if (result != RESULT_OK || data == null || data.getData() == null || text == null) return; // choix annulé
            String number = null;
            try (Cursor c = getContentResolver().query(data.getData(),
                    new String[]{ContactsContract.CommonDataKinds.Phone.NUMBER}, null, null, null)) {
                if (c != null && c.moveToFirst()) number = c.getString(0);
            } catch (Exception ignored) {}
            openSms(number, text);
            return;
        }
        if (code == 2 && fileCb != null) {
            fileCb.onReceiveValue(WebChromeClient.FileChooserParams.parseResult(result, data));
            fileCb = null;
        } else super.onActivityResult(code, result, data);
    }
    @Override protected void onSaveInstanceState(Bundle o) { super.onSaveInstanceState(o); web.saveState(o); o.putString("pendingSms", pendingSms); }
    private long pausedAt = 0;
    private boolean externalAction = false; // retour depuis SMS, WhatsApp, répertoire, fichier : pas d'animation
    @Override protected void onPause() { super.onPause(); pausedAt = System.currentTimeMillis(); }
    @Override protected void onResume() {
        super.onResume();
        // Retour dans l'appli après au moins 30 s : on rejoue l'animation d'ouverture
        boolean skip = externalAction; externalAction = false;
        if (!skip && pausedAt > 0 && System.currentTimeMillis() - pausedAt >= 30000 && web != null)
            web.evaluateJavascript("window.replaySplash&&window.replaySplash()", null);
    }
    @Override public void onBackPressed() { if (web.canGoBack()) web.goBack(); else super.onBackPressed(); }

    /** Export CSV de l'historique vers le dossier Téléchargements. */
    class Bridge {
        /** Envoie le récap via WhatsApp (ou WhatsApp Business) ; à défaut, le menu de partage. */
        @JavascriptInterface public void theme(final String mode) {
            runOnUiThread(() -> {
                boolean dark = "dark".equals(mode);
                getWindow().setStatusBarColor(dark ? 0xFF0B1020 : 0xFF2563EB);
                getWindow().setNavigationBarColor(dark ? 0xFF0B1020 : 0xFFF4F6FA);
                if (android.os.Build.VERSION.SDK_INT >= 26) {
                    android.view.View d = getWindow().getDecorView();
                    int f = d.getSystemUiVisibility();
                    f = dark ? (f & ~android.view.View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR) : (f | android.view.View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR);
                    d.setSystemUiVisibility(f);
                }
            });
        }
        @JavascriptInterface public void share(final String text) {
            runOnUiThread(() -> {
                externalAction = true;
                Intent i = new Intent(Intent.ACTION_SEND);
                i.setType("text/plain");
                i.putExtra(Intent.EXTRA_TEXT, text);
                try { startActivity(Intent.createChooser(i, "Envoyer le récap")); } catch (Exception e) { externalAction = false; }
            });
        }
        @JavascriptInterface public void whatsapp(final String text) {
            runOnUiThread(() -> {
                externalAction = true;
                for (String pkg : new String[]{"com.whatsapp", "com.whatsapp.w4b"}) {
                    Intent i = new Intent(Intent.ACTION_SEND);
                    i.setType("text/plain"); i.putExtra(Intent.EXTRA_TEXT, text); i.setPackage(pkg);
                    try { startActivity(i); return; } catch (Exception ignored) {}
                }
                Intent s = new Intent(Intent.ACTION_SEND);
                s.setType("text/plain"); s.putExtra(Intent.EXTRA_TEXT, text);
                startActivity(Intent.createChooser(s, "Envoyer le récap"));
            });
        }
        /** SMS : choix du contact dans le répertoire, puis Messages s'ouvre sur sa conversation avec le récap prérempli. */
        @JavascriptInterface public void sms(final String text) {
            runOnUiThread(() -> {
                externalAction = true;
                pendingSms = text;
                Intent pick = new Intent(Intent.ACTION_PICK, ContactsContract.CommonDataKinds.Phone.CONTENT_URI);
                try { startActivityForResult(pick, 3); }
                catch (Exception e) { pendingSms = null; openSms(null, text); }
            });
        }
        @JavascriptInterface public void saveCsv(String text) throws Exception {
            String name = "gocheap-trajets.csv";
            byte[] bytes = text.getBytes(StandardCharsets.UTF_8);
            if (Build.VERSION.SDK_INT >= 29) {
                ContentValues cv = new ContentValues();
                cv.put(MediaStore.Downloads.DISPLAY_NAME, name);
                cv.put(MediaStore.Downloads.MIME_TYPE, "text/csv");
                Uri uri = getContentResolver().insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, cv);
                try (OutputStream os = getContentResolver().openOutputStream(uri)) { os.write(bytes); }
            } else {
                File f = new File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), name);
                try (FileOutputStream os = new FileOutputStream(f)) { os.write(bytes); }
            }
        }
    }
}
