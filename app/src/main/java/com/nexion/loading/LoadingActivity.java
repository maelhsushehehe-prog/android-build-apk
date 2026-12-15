package com.nexion.loading;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.content.Intent;
import android.graphics.Color;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.view.View;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.WindowManager;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;

import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.Locale;

/**
 * Tela de carregamento REALIDADE (assets/index.html, interface do zip) em WebView.
 *
 * Chamada pelo MainActivity ao apertar Jogar/Atualizar (startGame()).
 * NAO e a tela inicial do app — o launcher continua sendo o MainActivity.
 *
 * Extras recebidos:
 *   - "modo": "baixando" (cache nao baixado) ou "rapido" (ja baixado)
 *   - "destino": classe para abrir depois do loading (ex: "com.nexion.online.SAMP")
 *
 * Critério "dados baixados": flag "dados_baixados" (SharedPreferences
 * "realidade_loading") == true E os arquivos em GAME_CACHE_PATH existem (>0).
 * A flag so e gravada depois que TODOS os downloads terminam.
 *
 *  - modo "baixando": mostra "Loading: <arquivo> XX%" com barra, baixa os
 *    arquivos reais (nome + % em tempo real), grava a flag e abre o destino.
 *  - modo "rapido": so video + REALIDADE + player (sem nome, sem %, sem barra)
 *    e abre o destino assim que a pagina carrega (+1500 ms p/ nao piscar).
 */
public class LoadingActivity extends Activity {

    private static final String TAG = "RealidadeLoading";
    private static final String PREFS = "realidade_loading";
    private static final String CHAVE_BAIXADO = "dados_baixados";

    private static final class ArquivoParaBaixar {
        final String nome;
        final String url;
        ArquivoParaBaixar(String nome, String url) {
            this.nome = nome;
            this.url = url;
        }
    }

    // URLs reais (repo realidade-updates): mesmos arquivos do updates/version.json,
    // servidos direto do GitHub (raw.githubusercontent.com).
    // Obs: pride-russia-game.ru estava fora do ar (DNS nao resolvia) na verificacao;
    // os 2 arquivos abaixo respondem 200 nesse repo.
    private static final String BASE_UPDATE =
            "https://raw.githubusercontent.com/ismaelbitencourtoliveira133-wq/realidade-updates/main/updates/";
    private static final ArquivoParaBaixar[] ARQUIVOS = {
            new ArquivoParaBaixar("cef/inventario.html", BASE_UPDATE + "cef/inventario.html"),
            new ArquivoParaBaixar("cef/hotbar.html", BASE_UPDATE + "cef/hotbar.html")
    };

    private WebView web;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private String modo;
    private String destino;
    private volatile boolean destruindo = false;

    @SuppressLint("SetJavaScriptEnabled")
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        // Desenha embaixo do notch (areas curtas) e das barras do sistema.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            WindowManager.LayoutParams params = getWindow().getAttributes();
            params.layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
            getWindow().setAttributes(params);
        }

        modo = getIntent().getStringExtra("modo");
        if (modo == null) modo = "baixando";
        destino = getIntent().getStringExtra("destino");
        if (destino == null) destino = "";

        Log.i(TAG, "modo=" + modo + " destino=" + destino);

        web = new WebView(this);
        web.setBackgroundColor(Color.BLACK);

        WebSettings settings = web.getSettings();
        settings.setJavaScriptEnabled(true);
        settings.setDomStorageEnabled(true);
        settings.setAllowFileAccess(true);
        settings.setMediaPlaybackRequiresUserGesture(false);
        // Nada de zoom: nem pinca/botao, nem fonte do sistema altera a tela.
        settings.setSupportZoom(false);
        settings.setBuiltInZoomControls(false);
        settings.setDisplayZoomControls(false);
        settings.setTextZoom(100);

        web.setWebViewClient(new WebViewClient() {
            @Override
            public void onPageFinished(WebView view, String url) {
                super.onPageFinished(view, url);
                js("window.setModo(" + JSONObject.quote(modo) + ")");
                if ("rapido".equals(modo)) {
                    handler.postDelayed(() -> entrarNoDestino(), 1500);
                } else {
                    String primeiro = ARQUIVOS.length > 0 ? ARQUIVOS[0].nome : "";
                    js("window.setArquivo(" + JSONObject.quote(primeiro) + ")");
                    js("window.setProgresso(0)");
                    new Thread(() -> baixarArquivos()).start();
                }
            }
        });

        // O hash ja define o modo antes do primeiro paint (sem piscar o card).
        web.loadUrl("file:///android_asset/index.html#" + modo);
        setContentView(web);
        hideSystemUi();
    }

    /** Criterio usado: flag em SharedPreferences + arquivos presentes no disco. */
    private boolean dadosJaBaixados() {
        if (!getSharedPreferences(PREFS, MODE_PRIVATE).getBoolean(CHAVE_BAIXADO, false)) {
            return false;
        }
        for (ArquivoParaBaixar arq : ARQUIVOS) {
            File f = new File(com.nexion.launcher.api.Api.GAME_CACHE_PATH, arq.nome);
            if (!f.isFile() || f.length() <= 0) return false;
        }
        return true;
    }

    /** Baixa os arquivos em Thread separada, reportando nome+% reais no HTML. */
    private void baixarArquivos() {
        File dir = new File(com.nexion.launcher.api.Api.GAME_CACHE_PATH);
        if (!dir.exists()) dir.mkdirs();
        int total = Math.max(1, ARQUIVOS.length);
        int concluidos = 0;
        try {
            for (ArquivoParaBaixar arq : ARQUIVOS) {
                if (destruindo) return;
                js("window.setArquivo(" + JSONObject.quote(arq.nome) + ")");
                File destinoArq = new File(dir, arq.nome);
                File temporario = new File(dir, arq.nome + ".tmp");
                File pai = destinoArq.getParentFile();
                if (pai != null && !pai.exists()) pai.mkdirs();
                HttpURLConnection conexao =
                        (HttpURLConnection) new URL(arq.url).openConnection();
                conexao.setConnectTimeout(15000);
                conexao.setReadTimeout(30000);
                conexao.setInstanceFollowRedirects(true);
                try (InputStream entrada = conexao.getInputStream();
                     FileOutputStream saida = new FileOutputStream(temporario)) {
                    long tamanho = conexao.getContentLengthLong();
                    byte[] buffer = new byte[8192];
                    long baixados = 0;
                    int lidos;
                    while ((lidos = entrada.read(buffer)) != -1) {
                        if (destruindo) return;
                        saida.write(buffer, 0, lidos);
                        baixados += lidos;
                        // Fracao real do arquivo atual (se o servidor informou
                        // o tamanho) somada aos arquivos ja concluidos.
                        double fracao = tamanho > 0 ? (double) baixados / (double) tamanho : 0.0;
                        double pct = (concluidos + fracao) / total * 100.0;
                        js("window.setProgresso("
                                + String.format(Locale.US, "%.2f", pct) + ")");
                    }
                } finally {
                    conexao.disconnect();
                }
                if (!temporario.renameTo(destinoArq)) {
                    try (InputStream in = new java.io.FileInputStream(temporario);
                         FileOutputStream out = new FileOutputStream(destinoArq)) {
                        byte[] buffer = new byte[8192];
                        int lidos;
                        while ((lidos = in.read(buffer)) != -1) out.write(buffer, 0, lidos);
                    }
                    temporario.delete();
                }
                concluidos++;
                double pct = (double) concluidos / total * 100.0;
                js("window.setProgresso(" + String.format(Locale.US, "%.2f", pct) + ")");
            }
            // So grava a flag depois que tudo terminou.
            getSharedPreferences(PREFS, MODE_PRIVATE)
                    .edit().putBoolean(CHAVE_BAIXADO, true).apply();
            js("window.setProgresso(100)");
            entrarNoDestino();
        } catch (Exception e) {
            Log.e(TAG, "Falha ao baixar dados", e);
            // Flag continua false: proxima abertura volta ao modo "baixando".
            js("window.setArquivo("
                    + JSONObject.quote("erro-rede.dat (verifique sua conexao)") + ")");
        }
    }

    /** Abre a classe de destino depois do loading (o jogo/servidor). */
    private void entrarNoDestino() {
        if (destruindo || isFinishing()) return;
        try {
            if (destino != null && !destino.trim().isEmpty()) {
                @SuppressWarnings("unchecked")
                Class<? extends Activity> classe =
                        (Class<? extends Activity>) Class.forName(destino.trim());
                startActivity(new Intent(this, classe));
            }
        } catch (Exception e) {
            Log.e(TAG, "Destino nao encontrado: " + destino, e);
        }
        finish();
    }

    private void js(final String code) {
        runOnUiThread(() -> {
            if (!destruindo && !isFinishing()) web.evaluateJavascript(code, null);
        });
    }

    @SuppressWarnings("deprecation")
    private void hideSystemUi() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            getWindow().setDecorFitsSystemWindows(false);
            WindowInsetsController controller = getWindow().getInsetsController();
            if (controller != null) {
                controller.hide(WindowInsets.Type.statusBars() | WindowInsets.Type.navigationBars());
                controller.setSystemBarsBehavior(
                        WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
            }
        } else {
            getWindow().getDecorView().setSystemUiVisibility(
                    View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                            | View.SYSTEM_UI_FLAG_FULLSCREEN
                            | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                            | View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                            | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                            | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION);
        }
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) hideSystemUi();
    }

    @Override
    protected void onResume() {
        super.onResume();
        web.onResume();
    }

    @Override
    protected void onPause() {
        web.onPause();
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        destruindo = true;
        handler.removeCallbacksAndMessages(null);
        web.destroy();
        super.onDestroy();
    }
}
