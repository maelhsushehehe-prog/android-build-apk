    package com.nexion.online;

import android.os.Bundle;
import android.util.Log;
import android.content.Intent;
import android.view.KeyEvent;
import android.view.SurfaceView;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;


import com.google.firebase.crashlytics.FirebaseCrashlytics;
import com.nexion.online.ui.CustomKeyboard;
import com.nexion.online.ui.LoadingScreen;
import com.nexion.online.ui.dialog.DialogManager;

// ── RP Bridge ──────────────────────────────────────────────────────────────
import com.nexion.online.bridge.RpDataBridge;
import com.nexion.online.bridge.RpSender;
import com.nexion.launcher.data.CharacterRepository;
// ────────────────────────────────────────────────────────────────────────────


// @Obfuscate // This line is commented out to prevent method renaming/removal
public class SAMP extends GTASA implements CustomKeyboard.InputListener, HeightProvider.HeightListener {
    private static final String TAG = "SAMP";
    private static SAMP instance;

    private DialogManager mDialog;

    private CustomKeyboard mKeyboard;
    private HeightProvider mHeightProvider;

    private LoadingScreen mLoadingScreen;
    private boolean mMusicStarted = false;

    // ── RP Bridge ────────────────────────────────────────────────────────────
    /** Acesso rápido ao bridge de dados */
    private final RpDataBridge mRpData = RpDataBridge.getInstance();

    /** WebView da roda de interação — null até a primeira abertura */
    private android.webkit.WebView mRodaWebView;
    /** WebView do inventário — null até a primeira abertura */
    private android.webkit.WebView mInventarioWebView;
    /** WebView da seleção de personagem — mostrado após a loading screen */
    private android.webkit.WebView mSelecaoWebView;
    // WebView de criação antiga removida: criação agora é na tela de seleção (HTML novo)
    /** WebView do indicador de interação — flutua sobre elementos interativos */
    private android.webkit.WebView mIndicadorWebView;
    /** WebView da hotbar (a "mão" do personagem) — sempre visível durante o jogo */
    private android.webkit.WebView mHotbarWebView;
    /** WebView das notificações — overlay pass-through (toques vão pro jogo) */
    private android.webkit.WebView mNotificacaoWebView;
    /** A página de notificação terminou de carregar? */
    private boolean mNotifPronta = false;
    /** Notificação aguardando a página carregar (JS pronto). */
    private String[] mNotifPendente;
    /** Último JSON de inventário recebido — reinjetado quando a hotbar termina de carregar */
    private String mLastInvJson;
    /** Slot escolhido na tela de seleção — usado ao criar/salvar personagem */
    private int mSlotAtual = 1;
    // ─────────────────────────────────────────────────────────────────────────




    public static SAMP getInstance() {
        return instance;
    }

    private void showTab()
    {

    }

    private void hideTab()
    {

    }

    private void setTab(int id, String name, int score, int ping)
    {

    }

    private void clearTab()
    {

    }

    /**
     * Este método é chamado pelo código nativo (C++) para exibir a tela de carregamento.
     * Nós o executamos na thread principal da UI para que as animações funcionem corretamente.
     */
    private void showLoadingScreen()
    {
        // Tela de carregamento antiga REMOVIDA: a tela do zip (REALIDADE)
        // ja foi exibida antes de abrir o jogo (LoadingActivity no startGame).
        // Mantemos o metodo como no-op porque o C++ continua chamando —
        // ao terminar de carregar, hideLoadingScreen() entra direto no jogo.
    }

    /**
     * Pula direto para "Autenticando..." quando o C++ termina a inicialização.
     */
    private void skipToAuthenticating()
    {
        if (mLoadingScreen != null) {
            mLoadingScreen.skipToAuthenticating();
        }
    }

    /**
     * Chamado quando o C++ termina de carregar os recursos do jogo.
     * Aqui ocultamos a loading screen e inicializamos o HUD RP.
     */
    private void onGameReady()
    {
        if (mLoadingScreen != null) {
            mLoadingScreen.onGameReady();
        }
        // ── RP Bridge: só inicializa após o jogo carregar, não durante a loading screen ──
        initRpBridge();
    }

    /**
     * Chamado quando o C++ inicia a conexão de rede.
     */
    private void onNetworkReady()
    {
        if (mLoadingScreen != null) {
            mLoadingScreen.onNetworkReady();
        }
    }

    /**
     * Este método é chamado pelo código nativo (C++) para ocultar a tela de carregamento.
     * Após esconder, exibe o HUD RP que foi criado em onGameReady().
     */
    private void hideLoadingScreen()
    {
        runOnUiThread(new Runnable() {
            @Override
            public void run() {
                if (mLoadingScreen != null) {
                    mLoadingScreen.stopMusic();
                    mLoadingScreen.hide();
                }
                // Só agora exibe o HUD — a loading screen já sumiu
                showRpHud();
            }
        });
    }

    /**
     * Exibe a tela de seleção de personagem após a loading screen sumir.
     * Quando o jogador confirmar a escolha, a tela é fechada e o jogo inicia.
     */
    private void showRpHud() {
        Log.d(TAG, "[RP] showRpHud — abrindo seleção de personagem");
        runOnUiThread(() -> {
            try {
                initSelecaoWebView();
                if (mSelecaoWebView != null) {
                    mSelecaoWebView.setVisibility(View.VISIBLE);
                    mSelecaoWebView.reload();
                    ajustarEscalaSelecao();
                    mSelecaoWebView.bringToFront();
                }
            } catch (Exception e) {
                Log.e(TAG, "[Selecao] erro ao abrir: " + e.getMessage());
            }
        });
    }

    /** Reencaixa a escala (stage 2460x1080) logo apos a WebView de selecao aparecer. */
    private void ajustarEscalaSelecao() {
        if (mSelecaoWebView == null) return;
        mSelecaoWebView.post(() -> {
            try { mSelecaoWebView.evaluateJavascript("if(window.fit)fit();", null); } catch (Exception ignored) {}
        });
        // Repete apos a WebView ganhar o tamanho real ao sair de GONE
        mSelecaoWebView.postDelayed(() -> {
            try { mSelecaoWebView.evaluateJavascript("if(window.fit)fit();", null); } catch (Exception ignored) {}
        }, 250);
    }

    @android.annotation.SuppressLint("SetJavaScriptEnabled")
    private void initSelecaoWebView() {
        if (mSelecaoWebView != null) return;
        mSelecaoWebView = new android.webkit.WebView(this);
        mSelecaoWebView.setBackgroundColor(android.graphics.Color.BLACK);
        mSelecaoWebView.setLayerType(View.LAYER_TYPE_HARDWARE, null);
        mSelecaoWebView.getSettings().setJavaScriptEnabled(true);
        mSelecaoWebView.getSettings().setAllowFileAccess(true);
        mSelecaoWebView.getSettings().setAllowFileAccessFromFileURLs(true);
        mSelecaoWebView.getSettings().setAllowUniversalAccessFromFileURLs(true);
        // Palco fixo 2460x1080: usar a largura real da tela (meta viewport) e
        // impedir zoom manual, para o fit() do HTML encaixar sem distorcer tamanhos
        mSelecaoWebView.getSettings().setUseWideViewPort(true);
        mSelecaoWebView.getSettings().setBuiltInZoomControls(false);
        mSelecaoWebView.getSettings().setDisplayZoomControls(false);
        // Sem cache: atualizacoes da tela (assets/cef) valem na hora, sem pagina antiga presa
        mSelecaoWebView.getSettings().setCacheMode(android.webkit.WebSettings.LOAD_NO_CACHE);
        mSelecaoWebView.clearCache(true);
        // Reencaixa a escala quando a pagina (re)carrega: o fit() do HTML
        // roda com o tamanho real da tela, nunca com a WebView ainda oculta
        mSelecaoWebView.setWebViewClient(new android.webkit.WebViewClient() {
            @Override
            public void onPageFinished(android.webkit.WebView view, String url) {
                super.onPageFinished(view, url);
                ajustarEscalaSelecao();
            }
        });
        // Nao reajustar escala quando o teclado abre/fecha: a WebView nao deve redimensionar
        // (Manifest ja tem adjustNothing), mas blindamos no Java monitorando a raiz da view
        final View rootView = findViewById(android.R.id.content);
        if (rootView != null) {
            rootView.getViewTreeObserver().addOnGlobalLayoutListener(new android.view.ViewTreeObserver.OnGlobalLayoutListener() {
                int lastHeight = -1;
                @Override
                public void onGlobalLayout() {
                    int h = rootView.getHeight();
                    if (lastHeight > 0 && Math.abs(h - lastHeight) > lastHeight * 0.15) {
                        // Mudanca brusca de altura = teclado; ignora
                        return;
                    }
                    lastHeight = h;
                    ajustarEscalaSelecao();
                }
            });
        }

        mSelecaoWebView.addJavascriptInterface(new Object() {
            @android.webkit.JavascriptInterface
            public void selecionar(int slot) {
                Log.d(TAG, "[Selecao] verificando slot " + slot);
                com.nexion.launcher.data.CharacterRepository.getInstance()
                    .slotExiste(slot, new com.nexion.launcher.data.CharacterRepository.Callback<Boolean>() {
                        @Override
                        public void onSuccess(Boolean existe) {
                            if (existe) {
                                Log.d(TAG, "[Selecao] slot " + slot + " tem personagem");
                                runOnUiThread(() -> {
                                    if (mSelecaoWebView != null) mSelecaoWebView.setVisibility(View.GONE);
                                });
                                try { nativeSendChatCommand("/!rp cmd=SELECIONAR_PERSONAGEM&slot=" + slot); } catch (UnsatisfiedLinkError e) {}
                            } else {
                                // Slot vazio: o formulario de criação abre na própria tela (HTML novo)
                                Log.d(TAG, "[Selecao] slot " + slot + " vazio — abrindo formulário");
                                mSlotAtual = slot;
                                runOnUiThread(() -> {
                                    if (mSelecaoWebView != null) {
                                        mSelecaoWebView.setVisibility(View.VISIBLE);
                                        ajustarEscalaSelecao();
                                        mSelecaoWebView.bringToFront();
                                        mSelecaoWebView.evaluateJavascript("if(window.abrirNovoPersonagem)abrirNovoPersonagem();", null);
                                    }
                                });
                            }
                        }
                        @Override
                        public void onFailure(String error) {
                            Log.e(TAG, "[Selecao] erro: " + error + " — assumindo slot vazio");
                            mSlotAtual = slot;
                            runOnUiThread(() -> {
                                if (mSelecaoWebView != null) {
                                    mSelecaoWebView.setVisibility(View.VISIBLE);
                                    ajustarEscalaSelecao();
                                    mSelecaoWebView.bringToFront();
                                    mSelecaoWebView.evaluateJavascript("if(window.abrirNovoPersonagem)abrirNovoPersonagem();", null);
                                }
                            });
                        }
                    });
            }

            /** Retorna o nome do personagem no slot, ou "" se vazio. Chamado pelo JS ao carregar. */
            @android.webkit.JavascriptInterface
            public String getNomeSlot(int slot) {
                try {
                    String json = com.nexion.launcher.data.CharacterRepository.getInstance()
                            .getSlotSync(slot);
                    if (json == null) return "";
                    org.json.JSONObject obj = new org.json.JSONObject(json);
                    return obj.optString("nomeExibir", obj.optString("nome", ""));
                } catch (Exception e) {
                    return "";
                }
            }

            /** Retorna o JSON completo do slot (para a tela montar nome/sobrenascimento), ou "" se vazio. */
            @android.webkit.JavascriptInterface
            public String getSlotJson(int slot) {
                try {
                    String json = com.nexion.launcher.data.CharacterRepository.getInstance()
                            .getSlotSync(slot);
                    return json == null ? "" : json;
                } catch (Exception e) {
                    return "";
                }
            }

            /** Apaga o personagem do slot. Chamado pelo botão Deletar da tela. */
            @android.webkit.JavascriptInterface
            public void deletar(int slot) {
                try {
                    com.nexion.launcher.data.CharacterRepository.getInstance()
                            .deletarPersonagem(slot);
                    Log.d(TAG, "[Selecao] personagem deletado do slot " + slot);
                } catch (Exception e) {
                    Log.e(TAG, "[Selecao] erro ao deletar: " + e.getMessage());
                }
            }
        }, "PersonagemBridge");
        // Tela unificada: a própria seleção também registra o CriacaoBridge
        // (o botão final "Criar personagem" do HTML salva por aqui).
        mSelecaoWebView.addJavascriptInterface(new Object() {
            @android.webkit.JavascriptInterface
            public void finalizar(String dadosJson) {
                criarPersonagemDoJson(dadosJson);
            }
        }, "CriacaoBridge");


        android.widget.FrameLayout.LayoutParams lp = new android.widget.FrameLayout.LayoutParams(
            android.view.ViewGroup.LayoutParams.MATCH_PARENT,
            android.view.ViewGroup.LayoutParams.MATCH_PARENT);
        ViewGroup root = findViewById(android.R.id.content);
        if (root != null) root.addView(mSelecaoWebView, lp);
        mSelecaoWebView.setVisibility(View.GONE);
        mSelecaoWebView.loadUrl(loadCefUrl("selecao-personagem.html"));
    }

    // ── Criação de Personagem ─────────────────────────────────────────────────

    private void showCriacaoPersonagem() {
        // Criação agora é dentro da própria tela de seleção (HTML novo, tela única)
        runOnUiThread(() -> {
            try {
                initSelecaoWebView();
                if (mSelecaoWebView != null) {
                    mSelecaoWebView.setVisibility(View.VISIBLE);
                    ajustarEscalaSelecao();
                    mSelecaoWebView.bringToFront();
                    mSelecaoWebView.evaluateJavascript("if(window.abrirNovoPersonagem)abrirNovoPersonagem();", null);
                }
            } catch (Exception e) {
                Log.e(TAG, "[Criacao] erro ao abrir: " + e.getMessage());
            }
        });
    }

    private void hideCriacaoPersonagem() {
        runOnUiThread(() -> {
            if (mSelecaoWebView != null) mSelecaoWebView.setVisibility(View.GONE);
        });
    }

    // ── Criação unificada (HTML novo): salva, escreve o arquivo da GM e spawna ──

    private void criarPersonagemDoJson(String dadosJson) {
        Log.d(TAG, "[Criacao] dados recebidos: " + dadosJson);

        int slot = mSlotAtual > 0 ? mSlotAtual : 1;

        // 1. Salva localmente
        com.nexion.launcher.data.CharacterRepository.getInstance()
            .salvarPersonagem(slot, dadosJson, new com.nexion.launcher.data.CharacterRepository.Callback<Void>() {
                @Override public void onSuccess(Void unused) {
                    Log.d(TAG, "[Criacao] personagem salvo localmente slot=" + slot);
                }
                @Override public void onFailure(String error) {
                    Log.e(TAG, "[Criacao] falha ao salvar: " + error);
                }
            });

        // 2. Salva JSON em arquivo para a GM ler
        try {
            java.io.File dir = new java.io.File(
                android.os.Environment.getExternalStorageDirectory(),
                "Android/data/com.nexion.online/files/rp");
            dir.mkdirs();
            java.io.File f = new java.io.File(dir, "criar_personagem.json");
            java.io.FileWriter fw = new java.io.FileWriter(f);
            fw.write(dadosJson);
            fw.close();
            Log.d(TAG, "[Criacao] JSON salvo em " + f.getAbsolutePath());
        } catch (Exception e) {
            Log.e(TAG, "[Criacao] erro ao salvar arquivo: " + e.getMessage());
        }

        // 3. Envia comando para a GM via chat (spawna o personagem)
        //    O nome vai no parâmetro "nome" (ismael_oliveira, URL-encoded).
        try {
            String nomeParam = "";
            try {
                org.json.JSONObject obj = new org.json.JSONObject(dadosJson);
                String nome = obj.optString("nome", "");
                if (nome == null || nome.isEmpty())
                    nome = obj.optString("nomeExibir", "");
                nomeParam = android.net.Uri.encode(nome);
            } catch (Exception e) {
                Log.w(TAG, "[Criacao] nao foi possivel extrair o nome: " + e.getMessage());
            }
            nativeSendChatCommand("/!rp cmd=CRIAR_PERSONAGEM&slot=" + slot
                    + "&nome=" + nomeParam);
        } catch (UnsatisfiedLinkError e) {
            Log.e(TAG, "[Criacao] nativeSendChatCommand indisponível");
        }

        // Fecha a tela imediatamente (GM spawna o jogador)
        runOnUiThread(() -> hideCriacaoPersonagem());
    }

    // ── Indicador de Interação ────────────────────────────────────────────────

    /**
     * Inicializa a WebView do indicador (lazy — só cria na primeira chamada).
     * Deve ser chamado na UI thread.
     */
    @android.annotation.SuppressLint("SetJavaScriptEnabled")
    private void initIndicadorWebView() {
        if (mIndicadorWebView != null) return;
        // WebView com pass-through: só captura o toque sobre o botão de interagir.
        com.lurion.rp.ui.TouchPassthroughWebView indicadorPassthrough =
                new com.lurion.rp.ui.TouchPassthroughWebView(this);
        mIndicadorWebView = indicadorPassthrough;
        indicadorPassthrough.addJavascriptInterface(indicadorPassthrough, "Passthrough");
        mIndicadorWebView.setBackgroundColor(0); // transparente
        mIndicadorWebView.setLayerType(View.LAYER_TYPE_HARDWARE, null);
        mIndicadorWebView.getSettings().setJavaScriptEnabled(true);
        mIndicadorWebView.getSettings().setAllowFileAccess(true);
        mIndicadorWebView.getSettings().setAllowFileAccessFromFileURLs(true);
        mIndicadorWebView.getSettings().setAllowUniversalAccessFromFileURLs(true);

        // ── IndicadorBridge: recebe toque no botão de interagir do JS ─────────
        mIndicadorWebView.addJavascriptInterface(new Object() {
            /**
             * Chamado pelo JS quando o jogador toca no botão de interagir.
             * @param elementoId  ID do elemento ativo (registrado via NexionInteracao::Register)
             * @param tipo        Tipo do elemento: "NPC", "VEICULO", "OBJETO", etc.
             */
            @android.webkit.JavascriptInterface
            public void onInteragir(int elementoId, String tipo) {
                Log.d(TAG, "[Indicador] interagir id=" + elementoId + " tipo=" + tipo);
                // Monta JSON de dados e envia ao servidor via comando RP
                String dados = "{\"id\":" + elementoId
                             + ",\"tipo\":\"" + (tipo != null ? tipo.replace("\"","") : "") + "\"}";
                try {
                    nativeSendChatCommand(
                        "/!rp cmd=EVENTO&tipo=interagir&dados="
                        + android.net.Uri.encode(dados));
                } catch (UnsatisfiedLinkError e) {
                    Log.e(TAG, "[Indicador] nativeSendChatCommand indisponível");
                }
            }
        }, "IndicadorBridge");
        // ─────────────────────────────────────────────────────────────────────

        android.widget.FrameLayout.LayoutParams lp = new android.widget.FrameLayout.LayoutParams(
            android.view.ViewGroup.LayoutParams.MATCH_PARENT,
            android.view.ViewGroup.LayoutParams.MATCH_PARENT);
        ViewGroup root = findViewById(android.R.id.content);
        if (root != null) root.addView(mIndicadorWebView, lp);
        mIndicadorWebView.setVisibility(View.VISIBLE); // sempre visível — o HTML controla opacity
        mIndicadorWebView.loadUrl(loadCefUrl("indicador-interacao.html"));
    }

    /**
     * Exibe o indicador de interação numa posição de tela.
     * Chamado pelo C++ via JNI quando um elemento interativo está a <= 3m.
     *
     * @param sx        posição X na tela em pixels
     * @param sy        posição Y na tela em pixels
     * @param tipo      rótulo do elemento: "NPC", "VEÍCULO", "OBJETO", etc. (vazio = sem label)
     * @param elementoId ID único do elemento ativo (passado do NexionInteracao ao Java)
     */
    private void showIndicadorInteracao(final float sx, final float sy, final String tipo) {
        // Sobrecarga sem id — usa -1 para manter compatibilidade com chamadas C++ antigas
        showIndicadorInteracaoComId(sx, sy, tipo, -1);
    }

    /**
     * Versão com ID explícito — chamada pelo C++ quando disponível.
     */
    void showIndicadorInteracaoComId(final float sx, final float sy, final String tipo, final int elementoId) {
        runOnUiThread(() -> {
            try {
                initIndicadorWebView();
                mIndicadorWebView.bringToFront();
                // 1. Atualiza o id e tipo do elemento ativo no JS (para o botão saber o que executar)
                mIndicadorWebView.evaluateJavascript(
                    "setElementoAtivo(" + elementoId + ",'"
                    + (tipo != null ? tipo.replace("'", "\\'") : "") + "');",
                    null);
                // 2. Posiciona o indicador 3D e torna tudo visível
                mIndicadorWebView.evaluateJavascript(
                    "posicionar(" + (int)sx + "," + (int)sy + ");",
                    null);
            } catch (Exception e) {
                Log.e(TAG, "[Indicador] erro ao mostrar: " + e.getMessage());
            }
        });
    }

    /**
     * Esconde o indicador de interação.
     * Chamado pelo C++ via JNI quando o jogador se afasta do elemento.
     */
    private void hideIndicadorInteracao() {
        if (mIndicadorWebView == null) return;
        runOnUiThread(() -> {
            try {
                mIndicadorWebView.evaluateJavascript("esconder();", null);
            } catch (Exception e) {
                Log.e(TAG, "[Indicador] erro ao esconder: " + e.getMessage());
            }
        });
    }

    /**
     * Atualiza o texto de status do carregamento. Chamado pelo código nativo (C++).
     */
    private void updateLoadingStatus(final String status)
    {
        if (mLoadingScreen != null) {
            mLoadingScreen.updateStatus(status);
            // Atualiza percentual baseado no status
            if (status != null) {
                if (status.contains("100")) mLoadingScreen.updatePercent(100);
                else if (status.contains("75")) mLoadingScreen.updatePercent(75);
                else if (status.contains("50")) mLoadingScreen.updatePercent(50);
                else if (status.contains("25")) mLoadingScreen.updatePercent(25);
            }
        }
    }

    /**
     * Inicia a sequência automática de status de carregamento.
     */
    private void startLoadingSequence()
    {
        if (mLoadingScreen != null) {
            mLoadingScreen.startLoadingSequence();
        }
    }

    /**
     * Configura a playlist de música. Chamado pelo código nativo (C++).
     * Ignora a playlist vinda do C++ e usa sempre as músicas reais dos assets.
     */
    private void setMusicPlaylist(final String[] tracks, final String title)
    {
        // Tela antiga removida: nao toca a musica dela (ficaria invisivel).
        mMusicStarted = true;
    }

    /**
     * Para a música da tela de carregamento. Chamado pelo código nativo (C++).
     */
    private void stopLoadingMusic()
    {
        if (mLoadingScreen != null) {
            mLoadingScreen.stopMusic();
        }
    }

    public void setPauseState(boolean pause) {
        runOnUiThread(new Runnable() {
            @Override
            public void run() {
                if (pause) {
                    mDialog.hideWithoutReset();
                }
                else {
                    if(mDialog.isShow)
                        mDialog.showWithOldContent();
                }
            }
        });
    }



    public void exitGame(){
        FirebaseCrashlytics.getInstance().setCrashlyticsCollectionEnabled(false);

        finishAndRemoveTask();
        System.exit(0);
    }

    /**
     * Chamado pelo código nativo (C++) quando o jogador toca em
     * "CLIQUE AQUI PARA REINICIAR" na tela de conexão perdida.
     * Volta para a tela inicial do launcher.
     */
    public void goToLauncher(){
        runOnUiThread(new Runnable() {
            @Override
            public void run() {
                try {
                    // Esconde a superficie do jogo e deixa a janela preta ANTES de
                    // abrir a launcher: impede que o ultimo frame do GTA (ainda
                    // renderizando) apareca atras da tela inicial.
                    try {
                        android.view.SurfaceView surfaceView = GetSurfaceView();
                        if (surfaceView != null) {
                            surfaceView.setVisibility(android.view.View.GONE);
                        }
                        getWindow().setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(android.graphics.Color.BLACK));
                    } catch (Exception ignored) {
                    }

                    // Traz a MainActivity (tela inicial do launcher) para o topo.
                    Intent launcherIntent = new Intent(SAMP.this, com.nexion.launcher.activity.MainActivity.class);
                    launcherIntent.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_NEW_TASK);
                    startActivity(launcherIntent);

                    // Mata o processo IMEDIATAMENTE, antes que o onDestroy rode o
                    // cleanup nativo do GTASA (systemCleanup -> cleanup() destrói o
                    // mutex da fila de eventos EGL enquanto a thread NVEvent ainda
                    // espera eventos -> pthread_mutex_lock on destroyed mutex ->
                    // SIGABRT). O exitGame() original nunca crashava justamente
                    // porque faz System.exit(0) antes do cleanup. O Android
                    // restaura a MainActivity (launcher) quando o processo voltar.
                    finishAndRemoveTask();
                    System.exit(0);
                } catch (Exception e) {
                    Log.e(TAG, "Erro ao voltar para o launcher: " + e.getMessage());
                }
            }
        });
    }

    public void showDialog(int dialogId, int dialogTypeId, byte[] bArr, byte[] bArr2, byte[] bArr3, byte[] bArr4) {
        final String caption = new String(bArr);
        final String content = new String(bArr2);
        final String leftBtnText = new String(bArr3);
        final String rightBtnText = new String(bArr4);
        runOnUiThread(() -> { this.mDialog.show(dialogId, dialogTypeId, caption, content, leftBtnText, rightBtnText); });
    }

    public void showEditObject()
    {
        Log.d("SAMP_JNI_FIX", "showEditObject() called from native code. Doing nothing.");
    }

    public void hideEditObject()
    {
        Log.d("SAMP_JNI_FIX", "hideEditObject() called from native code. Doing nothing.");
    }

    // Native functions that need empty counterparts in Java
    private native void onInputEnd(byte[] str);

    // Empty methods to satisfy native calls
    private void showKeyboard()
    {
        runOnUiThread(new Runnable() {
            @Override
            public void run() {
                Log.d("AXL", "showKeyboard()");
                mKeyboard.ShowInputLayout();
            }
        });
    }

    private void hideKeyboard()
    {
        runOnUiThread(new Runnable() {
            @Override
            public void run() {
                mKeyboard.HideInputLayout();
            }
        });
    }

    public void OnInputEnd(String str) {
        // This function is potentially called by a UI element, which then calls the native onInputEnd
        byte[] toReturn = str.getBytes();

        try {
            onInputEnd(toReturn);
        }
        catch (UnsatisfiedLinkError e5) {
            Log.e(TAG, e5.getMessage());
        }
    }


    @Override
    public void onCreate(Bundle savedInstanceState) {

        Log.i(TAG, "**** onCreate");
        super.onCreate(savedInstanceState);

        //if(!SignatureChecker.isSignatureValid(this, getPackageName()))
        //{
        //Toast.makeText(this, "Use original launcher! No remake", Toast.LENGTH_LONG).show();
        //return;
        //}

        //mHeightProvider = new HeightProvider(this);

        mDialog = new DialogManager(this);

        mKeyboard = new CustomKeyboard(this);

        mLoadingScreen = new LoadingScreen(this);

        // Inicializa o repositório local de personagens com o contexto da Activity
        com.nexion.launcher.data.CharacterRepository.getInstance(this);

        // Exibe a tela de carregamento imediatamente
        showLoadingScreen();

        // A playlist real é carregada automaticamente pelo show() da LoadingScreen.
        // O flag mMusicStarted evita duplicação caso o C++ chame setMusicPlaylist depois.
        mMusicStarted = false;
        if (mLoadingScreen != null) {
            mLoadingScreen.updateStatus(LoadingScreen.STATUS_RESOURCES);
        }

        instance = this;

        try {
            initializeSAMP();
        } catch (UnsatisfiedLinkError e5) {
            Log.e(TAG, e5.getMessage());
        }

        // ── RP Bridge: será inicializado em onGameReady(), após o jogo carregar ──



    }

    private native void initializeSAMP();



    @Override
    public void onStart() {
        Log.i(TAG, "**** onStart");
        super.onStart();
    }

    @Override
    public void onRestart() {
        Log.i(TAG, "**** onRestart");
        super.onRestart();
    }

    @Override
    public void onResume() {
        Log.i(TAG, "**** onResume");
        super.onResume();
        //mHeightProvider.init(view);
    }

    @Override
    public void onPostResume() {
        super.onPostResume();
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
    }

    @Override
    public void onRequestPermissionsResult(
            int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
    }

    @Override
    public void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
    }

    @Override
    public void onUserLeaveHint() {
        super.onUserLeaveHint();
    }

    @Override
    public void onTrimMemory(int level) {
        super.onTrimMemory(level);
    }

    public native void onEventBackPressed();

    @Override
    public void onBackPressed() {
        super.onBackPressed();
        onEventBackPressed();
    }

    @Override
    public boolean onKeyDown(int keyCode, KeyEvent event) {
        if(keyCode == KeyEvent.KEYCODE_BACK)
        {
            onEventBackPressed();
        }
        return super.onKeyDown(keyCode, event);
    }

    @Override
    public void onPause() {
        Log.i(TAG, "**** onPause");
        super.onPause();
    }

    @Override
    public void onStop() {
        Log.i(TAG, "**** onStop");
        super.onStop();
    }

    @Override
    public void onDestroy() {
        Log.i(TAG, "**** onDestroy");
        if (mLoadingScreen != null) {
            mLoadingScreen.releaseMusic();
        }
        // ── RP Bridge cleanup ──────────────────────────────────────────────
        if (mRodaWebView != null) {
            mRodaWebView.destroy();
            mRodaWebView = null;
        }
        if (mInventarioWebView != null) {
            mInventarioWebView.destroy();
            mInventarioWebView = null;
        }
        if (mSelecaoWebView != null) {
            mSelecaoWebView.destroy();
            mSelecaoWebView = null;
        }
        if (mHotbarWebView != null) {
            mHotbarWebView.destroy();
            mHotbarWebView = null;
        }
        mLastInvJson = null;
        mRpData.reset();
        // ──────────────────────────────────────────────────────────────────
        super.onDestroy();
    }

    @Override
    public void onHeightChanged(int orientation, int height) {
        //mDialog.onHeightChanged(height);
    }

    public void setKeyboardOffset(int offset) {
        nativeSetKeyboardOffset(offset);
    }

    private native void nativeSetKeyboardOffset(int offset);

    public void updateKeyboardInput(String text) {
        nativeUpdateKeyboardInput(text);
    }

    private native void nativeUpdateKeyboardInput(String text);

    // =========================================================================
    //  RP BRIDGE — comunicação com o servidor SA-MP
    // =========================================================================

    /**
     * Inicializa o RpSender conectando ao método nativo.
     * Chamado em onGameReady(), após o jogo carregar.
     */
    private void initRpBridge() {
        // Conecta o RpSender ao nativo para enviar comandos ao servidor
        RpSender.getInstance().setNativeSender(cmd -> {
            try {
                nativeSendChatCommand(cmd);
            } catch (UnsatisfiedLinkError e) {
                Log.e(TAG, "[RP] nativeSendChatCommand não disponível: " + e.getMessage());
            }
        });
        Log.i(TAG, "[RP] Bridge inicializado.");

        // Pré-cria os WebViews em background para abrirem instantaneamente
        runOnUiThread(() -> {
            try {
                initRodaWebView();
                initInventarioWebView();
                initNotificacaoWebView();
                Log.i(TAG, "[RP] WebViews pré-criados.");
            } catch (Exception e) {
                Log.e(TAG, "[RP] Erro ao pré-criar WebViews: " + e.getMessage());
            }
        });
    }

    // ── Remontagem de mensagens RP fatiadas ─────────────────────────────────
    // O SA-MP descarta SendClientMessage acima de 144 caracteres, entao o
    // filterscript fatia JSONs longos (ex: inventario) em partes no formato
    // "#RPP#<indice>#<total>#<dados>". Aqui elas sao juntadas de volta.
    private String[] mRpParts;
    private int mRpPartsGot;

    /**
     * Remonta uma mensagem RP fatiada pelo servidor.
     *
     * @return o JSON completo quando todas as partes chegam, ou null enquanto faltar alguma.
     */
    private synchronized String rpRemontar(String message) {
        try {
            int p = message.indexOf("#RPP#");
            if (p < 0) return null;
            String body = message.substring(p + 5);

            int i1 = body.indexOf('#');
            if (i1 < 0) return null;
            int i2 = body.indexOf('#', i1 + 1);
            if (i2 < 0) return null;

            int idx      = Integer.parseInt(body.substring(0, i1).trim());
            int total    = Integer.parseInt(body.substring(i1 + 1, i2).trim());
            String dados = body.substring(i2 + 1);

            if (total <= 0 || idx < 0 || idx >= total) return null;

            if (mRpParts == null || mRpParts.length != total) {
                mRpParts = new String[total];
                mRpPartsGot = 0;
            }
            if (mRpParts[idx] == null) {
                mRpParts[idx] = dados;
                mRpPartsGot++;
            }
            if (mRpPartsGot < total) return null;

            StringBuilder sb = new StringBuilder();
            for (String s : mRpParts) sb.append(s);
            mRpParts = null;
            mRpPartsGot = 0;
            return sb.toString();
        } catch (Exception e) {
            Log.e(TAG, "[RP] Falha ao remontar mensagem: " + e.getMessage());
            mRpParts = null;
            mRpPartsGot = 0;
            return null;
        }
    }

    /**
     * Chamado pelo código nativo (C++) toda vez que o servidor envia uma
     * mensagem ao cliente (equivalente a OnClientMessage no Pawn).
     *
     * Mensagens que começam com "#RP#" são consumidas pelo bridge e
     * NÃO aparecem no chat do jogo.
     *
     * @param color   cor ARGB da mensagem (ignorado para mensagens RP)
     * @param message texto da mensagem
     * @return true se a mensagem foi consumida (suprimir exibição no chat)
     */
    public boolean onServerMessage(int color, String message) {
        if (message == null) return false;

        // Mensagem RP fatiada pelo servidor (#RPP#) — remonta antes de tratar.
        if (message.contains("#RPP#")) {
            String completa = rpRemontar(message);
            if (completa == null) return true; // ainda faltam partes — nao exibir no chat
            message = completa;                // completa → segue o fluxo normal
        }

        boolean consumed = mRpData.intercept(message);
        if (consumed) {
            Log.d(TAG, "[RP] Mensagem RP interceptada.");

            // ── Dados do inventário ──────────────────────────────────────────
            if (message.contains("\"t\":\"inventario\"")) {
                String json = message.replaceFirst("^\\{[0-9A-Fa-f]{6}\\}", "").trim();
                if (json.startsWith("#RP#")) json = json.substring(4);
                final String dadosFinal = json;
                runOnUiThread(() -> {
                    // A hotbar é criada ao receber o primeiro inventário (já in-game)
                    if (mHotbarWebView == null) initHotbarWebView();
                    mLastInvJson = dadosFinal;
                    injectHotbar(dadosFinal);
                    if (mInventarioWebView != null &&
                        mInventarioWebView.getVisibility() == View.VISIBLE) {
                        mInventarioWebView.evaluateJavascript(
                            "if(typeof carregarInventario==='function'){carregarInventario('" +
                            dadosFinal.replace("'", "\\'") + "');}",
                            null);
                    }
                });
            }

            // ── Itens no chão ────────────────────────────────────────────────
            // 1. Registra/atualiza elementos no sistema de interação C++
            // 2. Atualiza a área CHÃO do inventário se estiver aberto
            if (message.contains("\"t\":\"itens_chao\"")) {
                // Extrai JSON limpo
                String raw = message.replaceFirst("^\\{[0-9A-Fa-f]{6}\\}", "").trim();
                if (raw.startsWith("#RP#")) raw = raw.substring(4);
                final String itensJson = raw;

                // Atualiza C++ (NexionInteracao) em background — não precisa de UI thread
                atualizarInteracaoItensChao(itensJson);

                // Atualiza área "chão" no inventário se estiver aberto
                runOnUiThread(() -> {
                    if (mInventarioWebView != null &&
                        mInventarioWebView.getVisibility() == View.VISIBLE) {
                        // Converte itens_chao para o formato ground[] do inventario.html
                        // e injeta via atualizarChaoInventario()
                        mInventarioWebView.evaluateJavascript(
                            "if(typeof atualizarChaoDoServidor==='function'){" +
                            "  atualizarChaoDoServidor(" + itensJson + ");" +
                            "}",
                            null);
                    }
                });
            }

            // ── Notificações (cards HTML em vez de chat) ─────────────────────
            // Tipos: sucesso | erro | aviso | info
            if (message.contains("\"t\":\"notifs\"") ||
                message.contains("\"t\":\"notif\"")  ||
                message.contains("\"t\":\"erro\"")) {
                handleNotificacaoRP(message);
            }
        }
        return consumed;
    }

    /**
     * Converte uma mensagem RP de notificação em um card HTML e injeta na
     * WebView de notificações.
     *
     * Formatos aceitos:
     *   {"t":"notifs","lista":[{"idx":N,"tipo":"sucesso","titulo":"...","msg":"..."}]}
     *   {"t":"erro","tipo":"erro","titulo":"Erro","msg":"..."}
     */
    private void handleNotificacaoRP(String message) {
        try {
            String json = message.replaceFirst("^\\{[0-9A-Fa-f]{6}\\}", "").trim();
            if (json.startsWith("#RP#")) json = json.substring(4);
            org.json.JSONObject o = new org.json.JSONObject(json);

            String t      = o.optString("t", "");
            String tipo   = o.optString("tipo", "");
            String titulo = o.optString("titulo", "");
            String msg;

            if ("notifs".equals(t) || "notif".equals(t)) {
                org.json.JSONArray lista = o.optJSONArray("lista");
                if (lista != null && lista.length() > 0) {
                    org.json.JSONObject n = lista.getJSONObject(0);
                    msg = n.optString("msg", o.optString("msg", ""));
                    if (tipo.isEmpty())   tipo   = n.optString("tipo", "");
                    if (titulo.isEmpty()) titulo = n.optString("titulo", "");
                } else {
                    msg = o.optString("msg", "");
                }
            } else { // erro
                msg = o.optString("msg", "");
                if (tipo.isEmpty()) tipo = "erro";
            }

            if (msg == null || msg.isEmpty()) return;
            if (tipo.isEmpty()) tipo = "info";

            mostrarNotificacao(tipo, titulo, msg);
        } catch (Exception e) {
            Log.e(TAG, "[Notif] parse falhou: " + e.getMessage());
        }
    }

    // ── Notificações ──────────────────────────────────────────────────────────

    /**
     * Cria a WebView de notificações (lazy). É um overlay transparente
     * pass-through: nenhum toque é capturado, tudo passa para o jogo.
     */
    @android.annotation.SuppressLint("SetJavaScriptEnabled")
    private void initNotificacaoWebView() {
        if (mNotificacaoWebView != null) return;
        com.lurion.rp.ui.TouchPassthroughWebView notifPassthrough =
                new com.lurion.rp.ui.TouchPassthroughWebView(this);
        mNotificacaoWebView = notifPassthrough;
        notifPassthrough.addJavascriptInterface(notifPassthrough, "Passthrough");
        mNotificacaoWebView.setBackgroundColor(0); // transparente
        mNotificacaoWebView.setLayerType(View.LAYER_TYPE_HARDWARE, null);
        mNotificacaoWebView.getSettings().setJavaScriptEnabled(true);
        mNotificacaoWebView.getSettings().setAllowFileAccess(true);
        mNotificacaoWebView.getSettings().setAllowFileAccessFromFileURLs(true);
        mNotificacaoWebView.getSettings().setAllowUniversalAccessFromFileURLs(true);

        // Reaplica a notificação que chegou antes da página terminar de carregar
        mNotificacaoWebView.setWebViewClient(new android.webkit.WebViewClient() {
            @Override
            public void onPageFinished(android.webkit.WebView view, String url) {
                mNotifPronta = true;
                if (mNotifPendente != null) {
                    String js = mNotifPendente[0];
                    mNotifPendente = null;
                    view.evaluateJavascript(js, null);
                }
            }
        });

        android.widget.FrameLayout.LayoutParams lp = new android.widget.FrameLayout.LayoutParams(
            android.view.ViewGroup.LayoutParams.MATCH_PARENT,
            android.view.ViewGroup.LayoutParams.MATCH_PARENT);
        ViewGroup root = findViewById(android.R.id.content);
        if (root != null) root.addView(mNotificacaoWebView, lp);
        mNotificacaoWebView.setVisibility(View.VISIBLE); // sempre visível — HTML é transparente
        mNotificacaoWebView.loadUrl(loadCefUrl("notificacao.html"));
    }

    /**
     * Mostra um card de notificação.
     *
     * @param tipo   "sucesso" | "erro" | "aviso" | "info"
     * @param titulo título do card (vazio usa o padrão do tipo)
     * @param msg    texto da notificação
     */
    private void mostrarNotificacao(final String tipo, final String titulo, final String msg) {
        runOnUiThread(() -> {
            try {
                initNotificacaoWebView();
                if (mNotificacaoWebView == null) return;
                mNotificacaoWebView.bringToFront();
                String js = "if(typeof mostrarNotificacao==='function'){mostrarNotificacao('"
                    + jsEsc(tipo) + "','" + jsEsc(titulo) + "','" + jsEsc(msg) + "');}";
                if (!mNotifPronta) { mNotifPendente = new String[]{ js }; return; }
                mNotificacaoWebView.evaluateJavascript(js, null);
            } catch (Exception e) {
                Log.e(TAG, "[Notif] erro ao mostrar: " + e.getMessage());
            }
        });
    }

    /** Escapa uma string para embutir com segurança numa string JS (aspas simples). */
    private static String jsEsc(String s) {
        if (s == null) return "";
        return s.replace("\\", "\\\\")
                .replace("'",  "\\'")
                .replace("\n", "\\n")
                .replace("\r", "\\r")
                .replace("\u2028", "\\u2028")
                .replace("\u2029", "\\u2029");
    }

    /**
     * Lê a lista "itens_chao" do JSON e registra cada item no sistema C++
     * de indicador de interação (NexionInteracao::Register / UnregisterAll).
     *
     * Fluxo: servidor envia #RP#{"t":"itens_chao","lista":[...]}
     *        → Java parseia → chama nativo para registrar posições 3D
     *        → C++ NexionInteracao::Tick() detecta proximidade → mostra indicador
     */
    private void atualizarInteracaoItensChao(String jsonStr) {
        try {
            org.json.JSONObject obj  = new org.json.JSONObject(jsonStr);
            org.json.JSONArray  lista = obj.optJSONArray("lista");

            // Limpa todos os itens do chão registrados anteriormente
            nativeUnregisterAllInteracaoItems();

            if (lista != null) {
                for (int i = 0; i < lista.length(); i++) {
                    org.json.JSONObject it = lista.getJSONObject(i);
                    int    id    = it.optInt("id",    0);
                    float  x     = (float) it.optDouble("x", 0.0);
                    float  y     = (float) it.optDouble("y", 0.0);
                    float  z     = (float) it.optDouble("z", 0.0);
                    String label = it.optString("label", "ITEM");
                    // Registra no C++ para que o indicador apareça quando o jogador se aproximar
                    nativeRegisterInteracaoItem(id, x, y, z, label);
                }
                Log.d(TAG, "[RP] itens_chao registrados: " + lista.length());
            }
        } catch (Exception e) {
            Log.e(TAG, "[RP] atualizarInteracaoItensChao: " + e.getMessage());
        }
    }

    /**
     * Registra um item do chão no sistema C++ de indicador de interação.
     * Implementado em jniutil.cpp / nexion_interacao.cpp.
     *
     * C++ (jniutil.cpp):
     *   JNIEXPORT void JNICALL Java_com_lurion_rp_SAMP_nativeRegisterInteracaoItem(
     *       JNIEnv* env, jobject thiz,
     *       jint id, jfloat x, jfloat y, jfloat z, jstring tipo)
     *   {
     *       const char* t = env->GetStringUTFChars(tipo, nullptr);
     *       NexionInteracao::Register(id, x, y, z, t);
     *       env->ReleaseStringUTFChars(tipo, t);
     *   }
     */
    private native void nativeRegisterInteracaoItem(int id, float x, float y, float z, String tipo);

    /**
     * Remove todos os itens do chão do sistema C++ de indicador de interação.
     *
     * C++ (jniutil.cpp):
     *   JNIEXPORT void JNICALL Java_com_lurion_rp_SAMP_nativeUnregisterAllInteracaoItems(
     *       JNIEnv* env, jobject thiz)
     *   {
     *       NexionInteracao::UnregisterAll();
     *   }
     */
    private native void nativeUnregisterAllInteracaoItems();

    // =========================================================================
    // =========================================================================
    //  RODA DE INTERAÇÃO
    // =========================================================================

    // Pré-cria WebView da roda para abertura instantânea
    @android.annotation.SuppressLint("SetJavaScriptEnabled")
    private void initRodaWebView() {
        if (mRodaWebView != null) return;
        mRodaWebView = new android.webkit.WebView(this);
        mRodaWebView.setBackgroundColor(0);
        mRodaWebView.setLayerType(View.LAYER_TYPE_HARDWARE, null);
        mRodaWebView.getSettings().setJavaScriptEnabled(true);
        mRodaWebView.getSettings().setAllowFileAccess(true);
        mRodaWebView.getSettings().setAllowFileAccessFromFileURLs(true);
        mRodaWebView.getSettings().setAllowUniversalAccessFromFileURLs(true);
        mRodaWebView.addJavascriptInterface(new Object() {
            @android.webkit.JavascriptInterface
            public void onItemSelected(String cmd) {
                Log.d(TAG, "[RodaInteracao] selecionado: " + cmd);
                if ("inventario".equals(cmd)) {
                    try { nativeSendChatCommand("/!rp cmd=GET_INVENTARIO"); } catch (UnsatisfiedLinkError e) {}
                    showInventario(null);
                } else {
                    try { nativeSendChatCommand("/!rp cmd=EVENTO&tipo=" + cmd + "&dados={}"); } catch (UnsatisfiedLinkError e) {}
                }
            }
            @android.webkit.JavascriptInterface
            public void fechar() { hideInteractionWheel(); }
        }, "RodaInteracao");
        android.widget.FrameLayout.LayoutParams lp = new android.widget.FrameLayout.LayoutParams(
            android.view.ViewGroup.LayoutParams.MATCH_PARENT,
            android.view.ViewGroup.LayoutParams.MATCH_PARENT);
        ViewGroup root = findViewById(android.R.id.content);
        if (root != null) root.addView(mRodaWebView, lp);
        mRodaWebView.setVisibility(View.GONE);
        mRodaWebView.loadUrl(loadCefUrl("roda-interacao.html"));
    }

    /**
     * Chamado pelo C++ (radioButton) para abrir a roda de interação.
     */
    public void showInteractionWheel() {
        runOnUiThread(() -> {
            try {
                if (mRodaWebView == null) initRodaWebView();
                mRodaWebView.setVisibility(View.VISIBLE);
                mRodaWebView.bringToFront();
            } catch (Exception e) {
                Log.e(TAG, "[RodaInteracao] erro: " + e.getMessage());
            }
        });
    }

    public void hideInteractionWheel() {
        runOnUiThread(() -> {
            if (mRodaWebView != null) mRodaWebView.setVisibility(View.GONE);
        });
    }

    // =========================================================================
    //  INVENTÁRIO
    // =========================================================================

    // Pré-cria WebView do inventário para abertura instantânea
    @android.annotation.SuppressLint("SetJavaScriptEnabled")
    private void initInventarioWebView() {
        if (mInventarioWebView != null) return;
        mInventarioWebView = new android.webkit.WebView(this);
        mInventarioWebView.setBackgroundColor(0);
        mInventarioWebView.setLayerType(View.LAYER_TYPE_HARDWARE, null);
        mInventarioWebView.getSettings().setJavaScriptEnabled(true);
        mInventarioWebView.getSettings().setAllowFileAccess(true);
        mInventarioWebView.getSettings().setAllowFileAccessFromFileURLs(true);
        mInventarioWebView.getSettings().setAllowUniversalAccessFromFileURLs(true);
        mInventarioWebView.addJavascriptInterface(new Object() {
            @android.webkit.JavascriptInterface
            public void onAction(String evento, String dados) {
                Log.d(TAG, "[Inventario] " + evento + ": " + dados);
                // O comando de chat do SA-MP e limitado a 128 caracteres. O
                // URL-encode do JSON (aspas/chaves viram %22/%7B...) inflava o
                // payload (ex: move = 134 chars) e o comando era truncado, de
                // modo que o destino ("t"/"ts") nunca chegava e a arma nao ia
                // para a hotbar. O JSON compacto nao contem '&' nem '=', entao
                // enviamos SEM encode (fica bem abaixo de 128).
                try { nativeSendChatCommand("/!rp cmd=INV_ACTION&evento=" + evento + "&dados=" + dados); }
                catch (UnsatisfiedLinkError e) {}
            }
            @android.webkit.JavascriptInterface
            public void fechar() { hideInventario(); }
        }, "InventarioBridge");
        android.widget.FrameLayout.LayoutParams lp = new android.widget.FrameLayout.LayoutParams(
            android.view.ViewGroup.LayoutParams.MATCH_PARENT,
            android.view.ViewGroup.LayoutParams.MATCH_PARENT);
        ViewGroup root = findViewById(android.R.id.content);
        if (root != null) root.addView(mInventarioWebView, lp);
        mInventarioWebView.setVisibility(View.GONE);
        mInventarioWebView.loadUrl(loadCefUrl("inventario.html"));
    }

    public void showInventario(final String dadosJson) {
        runOnUiThread(() -> {
            try {
                if (mRodaWebView != null) mRodaWebView.setVisibility(View.GONE);
                // A hotbar flutuante é ocultada — o inventário tem a própria faixa
                if (mHotbarWebView != null) mHotbarWebView.setVisibility(View.GONE);
                if (mInventarioWebView == null) initInventarioWebView();
                mInventarioWebView.setVisibility(View.VISIBLE);
                mInventarioWebView.bringToFront();
                if (dadosJson != null && !dadosJson.isEmpty()) {
                    mInventarioWebView.evaluateJavascript(
                        "if(typeof carregarInventario==='function'){carregarInventario('" +
                        dadosJson.replace("'", "\\'") + "');}",
                        null);
                }
            } catch (Exception e) {
                Log.e(TAG, "[Inventario] erro: " + e.getMessage());
            }
        });
    }

    public void hideInventario() {
        runOnUiThread(() -> {
            if (mInventarioWebView != null) mInventarioWebView.setVisibility(View.GONE);
            // Reexibe a hotbar flutuante ao sair do inventário
            if (mHotbarWebView != null) mHotbarWebView.setVisibility(View.VISIBLE);
        });
    }

    // =========================================================================
    //  HOTBAR — a "mão" do personagem (overlay sempre visível)
    // =========================================================================

    /**
     * Cria a WebView da hotbar (lazy — só na primeira vez que o servidor
     * envia o inventário). Fica SEMPRE visível; o HTML usa
     * pointer-events:none no body e pointer-events:all apenas nos slots,
     * então os toques fora dos slots passam direto para o jogo.
     */
    @android.annotation.SuppressLint("SetJavaScriptEnabled")
    private void initHotbarWebView() {
        if (mHotbarWebView != null) return;
        // WebView com pass-through: só captura o toque sobre os slots da hotbar;
        // os demais toques passam direto para o jogo.
        com.lurion.rp.ui.TouchPassthroughWebView hotbarPassthrough =
                new com.lurion.rp.ui.TouchPassthroughWebView(this);
        mHotbarWebView = hotbarPassthrough;
        hotbarPassthrough.addJavascriptInterface(hotbarPassthrough, "Passthrough");
        mHotbarWebView.setBackgroundColor(0); // transparente
        mHotbarWebView.setLayerType(View.LAYER_TYPE_HARDWARE, null);
        mHotbarWebView.getSettings().setJavaScriptEnabled(true);
        mHotbarWebView.getSettings().setAllowFileAccess(true);
        mHotbarWebView.getSettings().setAllowFileAccessFromFileURLs(true);
        mHotbarWebView.getSettings().setAllowUniversalAccessFromFileURLs(true);

        // ── HotbarBridge: recebe toques nos slots do HTML ────────────────────
        mHotbarWebView.addJavascriptInterface(new Object() {
            @android.webkit.JavascriptInterface
            public void onAction(String evento, String dados) {
                Log.d(TAG, "[Hotbar] " + evento + ": " + dados);
                // Sem URL-encode pelo mesmo motivo do inventario: o limite de 128
                // caracteres do comando cortava o payload JSON e a hotbar nao
                // recebia o destino.
                try {
                    nativeSendChatCommand("/!rp cmd=INV_ACTION&evento=" + evento
                        + "&dados=" + dados);
                } catch (UnsatisfiedLinkError e) {}
            }
        }, "HotbarBridge");
        // ─────────────────────────────────────────────────────────────────────

        // Reaplica o último inventário assim que a página terminar de carregar
        mHotbarWebView.setWebViewClient(new android.webkit.WebViewClient() {
            @Override
            public void onPageFinished(android.webkit.WebView view, String url) {
                if (mLastInvJson != null) injectHotbar(mLastInvJson);
            }
        });

        android.widget.FrameLayout.LayoutParams lp = new android.widget.FrameLayout.LayoutParams(
            android.view.ViewGroup.LayoutParams.MATCH_PARENT,
            android.view.ViewGroup.LayoutParams.MATCH_PARENT);
        ViewGroup root = findViewById(android.R.id.content);
        if (root != null) root.addView(mHotbarWebView, lp);
        mHotbarWebView.setVisibility(View.VISIBLE);
        mHotbarWebView.loadUrl(loadCefUrl("hotbar.html"));
    }

    /** Injeta o JSON do inventário na hotbar (só atualiza os slots). */
    private void injectHotbar(String json) {
        if (mHotbarWebView == null || json == null) return;
        mHotbarWebView.evaluateJavascript(
            "if(typeof carregarHotbar==='function'){carregarHotbar('" +
            json.replace("'", "\\'") + "');}",
            null);
    }

    /**
     * Declaração do método nativo que envia um comando de chat para o
     * servidor SA-MP. Implementado em main.cpp / netgame.cpp.
     *
     * Assinatura C++:
     *   JNIEXPORT void JNICALL Java_com_nexion_online_SAMP_nativeSendChatCommand(
     *       JNIEnv* env, jobject thiz, jstring cmd)
     *   {
     *       if (pNetGame) pNetGame->SendChatCommand(env->GetStringUTFChars(cmd,0));
     *   }
     */
    private native void nativeSendChatCommand(String cmd);
    // nativeRegisterInteracaoItem e nativeUnregisterAllInteracaoItems
    // são declarados junto ao onServerMessage (acima).

    // =========================================================================
    //  CEF — carrega do storage externo se disponível, senão usa assets
    // =========================================================================

    /**
     * Retorna a URL correta para um arquivo CEF.
     *
     * Prioridade (corrigido na auditoria):
     *   1. file:///android_asset/cef/<fileName>  (embutido no APK)
     *   2. /storage/emulated/0/Android/data/com.nexion.online/files/cef/<fileName>
     *      (somente se o arquivo nao existir nos assets do APK)
     *
     * O asset do APK e a fonte de verdade: antes, o arquivo externo baixado
     * (LoadingActivity, do repo realidade-updates) vencia sempre e nunca era
     * atualizado, entao HTML novo embutido no APK nunca aparecia no celular.
     *
     * @param fileName  nome do arquivo, ex: "hotbar.html"
     * @return URL pronta para passar ao WebView.loadUrl()
     */
    private String loadCefUrl(String fileName) {
        // 1) Asset embutido no APK (fonte de verdade)
        try {
            java.io.InputStream asset = getAssets().open("cef/" + fileName);
            asset.close();
            Log.d(TAG, "[CEF] Usando asset interno: cef/" + fileName);
            return "file:///android_asset/cef/" + fileName;
        } catch (Exception ignored) {
            // Nao existe nos assets: tenta o arquivo externo abaixo.
        }
        // 2) Fallback: arquivo externo baixado pelo sistema de update
        try {
            java.io.File external = new java.io.File(
                com.nexion.launcher.api.Api.GAME_CACHE_PATH + "cef/" + fileName);
            if (external.exists() && external.length() > 0) {
                Log.d(TAG, "[CEF] Usando arquivo externo: " + external.getAbsolutePath());
                return "file://" + external.getAbsolutePath();
            }
        } catch (Exception e) {
            Log.w(TAG, "[CEF] Erro ao verificar arquivo externo para " + fileName + ": " + e.getMessage());
        }
        Log.d(TAG, "[CEF] Usando asset interno: cef/" + fileName);
        return "file:///android_asset/cef/" + fileName;
    }

    // =========================================================================
}

