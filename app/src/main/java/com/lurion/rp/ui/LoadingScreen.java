package com.nexion.online.ui;

import android.app.Activity;
import android.content.res.AssetFileDescriptor;
import android.graphics.Matrix;
import android.graphics.SurfaceTexture;
import android.media.MediaPlayer;
import android.os.Handler;
import android.os.Looper;
import android.view.Surface;
import android.view.TextureView;
import android.view.View;
import android.widget.ImageButton;
import android.widget.ProgressBar;
import android.widget.TextView;

import androidx.constraintlayout.widget.ConstraintLayout;

import com.nexion.online.R;

import java.util.Locale;

/**
 * Tela de carregamento in-game.
 *
 * - Fundo: vídeo res/raw/fundo.mp4 em loop, sem som, NUNCA pausa/resume.
 * - Músicas: res/raw/musica1-3.mp3 (iguais às outras telas do launcher).
 * - Vídeo e overlay são completamente não-interativos (clickable=false no XML).
 * - A API pública permanece compatível com SAMP.java (show, hide, updateStatus,
 *   updatePercent, setPlaylist, playMusic, pauseMusic, stopMusic, releaseMusic,
 *   startLoadingSequence, onGameReady, onNetworkReady, skipToAuthenticating).
 */
public class LoadingScreen implements TextureView.SurfaceTextureListener {

    // ── Músicas (res/raw) ────────────────────────────────────────────────────
    private static final String[] TRACK_RAW = {"musica1", "musica2", "musica3"};
    private static final String[] TRACK_NAMES = {
        "Samba de Malandro — MC Paulin da Capital",
        "A Danada Me Ligando — MC Cebezinho",
        "Diário de um Cafajeste — MC Lele JP"
    };

    // Status públicos (compatibilidade com SAMP.java)
    public static final String STATUS_RESOURCES    = "Carregando Recursos...";
    public static final String STATUS_CONNECTING   = "Conectando ao Servidor...";
    public static final String STATUS_AUTHENTICATING = "Autenticando...";

    private static final long MIN_RESOURCES_TIME  = 3000L;
    private static final long MIN_CONNECTING_TIME = 2500L;

    // ── Referências de Activity e View ───────────────────────────────────────
    private final Activity activity;
    private final View mainLayout;
    private final Handler handler = new Handler(Looper.getMainLooper());

    // Views do layout
    private final TextView  tvTitle;
    private final TextView  tvStatus;
    private final TextView  tvTempoAtual;
    private final TextView  tvTempoTotal;
    private final TextView  tvLoadingStatus;
    private final TextView  tvLoadingPercent;
    private final ProgressBar barraMusica;
    private final ImageButton btnPlayPause;
    private final ImageButton btnVolume;

    // ── Música ───────────────────────────────────────────────────────────────
    private MediaPlayer musica;
    private int    indice  = 0;
    private boolean tocando = false;
    private boolean mudo    = false;

    private final Runnable atualizador = new Runnable() {
        @Override public void run() {
            if (musica != null && tocando) {
                int total = musica.getDuration();
                if (total > 0) {
                    int pos = musica.getCurrentPosition();
                    barraMusica.setProgress((int)(pos * 1000L / total));
                    tvTempoAtual.setText(formatar(pos));
                    tvTempoTotal.setText(formatar(total));
                }
            }
            handler.postDelayed(this, 250);
        }
    };

    // ── Vídeo de fundo ───────────────────────────────────────────────────────
    private MediaPlayer video;
    private Surface superficie;
    private boolean videoPronto = false;
    private int videoW = 0, videoH = 0;
    // TextureView guardado para poder ajustar o corte depois
    private TextureView textureVideo;

    // ── Estado de loading ────────────────────────────────────────────────────
    private boolean loadingStarted  = false;
    private boolean gameReady       = false;
    private boolean networkReady    = false;
    private int     loadingState    = 0;
    private long    stateStartTime  = 0;

    // ─────────────────────────────────────────────────────────────────────────

    public LoadingScreen(Activity activity) {
        this.activity = activity;

        mainLayout = activity.getLayoutInflater().inflate(R.layout.loadingscreen, null);
        activity.addContentView(mainLayout,
                new ConstraintLayout.LayoutParams(
                        ConstraintLayout.LayoutParams.MATCH_PARENT,
                        ConstraintLayout.LayoutParams.MATCH_PARENT));

        // Bind views
        tvTitle         = mainLayout.findViewById(R.id.musicTitle);
        tvStatus        = mainLayout.findViewById(R.id.txtStatus);
        tvTempoAtual    = mainLayout.findViewById(R.id.txtTempoAtual);
        tvTempoTotal    = mainLayout.findViewById(R.id.txtTempoTotal);
        tvLoadingStatus = mainLayout.findViewById(R.id.loadingStatusText);
        tvLoadingPercent= mainLayout.findViewById(R.id.loadingPercentText);
        barraMusica     = mainLayout.findViewById(R.id.barraMusica);
        btnPlayPause    = mainLayout.findViewById(R.id.btnPlayPause);
        btnVolume       = mainLayout.findViewById(R.id.btnMute);

        // Controles de música
        if (btnPlayPause != null)
            btnPlayPause.setOnClickListener(v -> alternarPlay());
        ImageButton btnPrev = mainLayout.findViewById(R.id.btnPrev);
        ImageButton btnNext = mainLayout.findViewById(R.id.btnNext);
        if (btnPrev != null) btnPrev.setOnClickListener(v -> trocarFaixa(-1));
        if (btnNext != null) btnNext.setOnClickListener(v -> trocarFaixa(1));
        if (btnVolume != null) btnVolume.setOnClickListener(v -> alternarMudo());

        // Vídeo de fundo — o TextureView tem clickable=false no XML,
        // então o usuário não consegue interagir com ele.
        textureVideo = mainLayout.findViewById(R.id.loadingTextureVideo);
        if (textureVideo != null) textureVideo.setSurfaceTextureListener(this);

        mainLayout.setVisibility(View.INVISIBLE);
    }

    // ── API pública ──────────────────────────────────────────────────────────

    /** Exibe a tela e inicia música + sequência de loading. */
    public void show() {
        if (mainLayout == null) return;
        mainLayout.setVisibility(View.VISIBLE);
        // Garante que o vídeo continua rodando ao reexibir
        if (videoPronto && video != null && !video.isPlaying()) {
            video.start();
        }
        if (!tocando) carregarFaixa(true);
        startLoadingSequence();
    }

    /** Oculta a tela sem liberar recursos. */
    public void hide() {
        if (mainLayout != null) mainLayout.setVisibility(View.INVISIBLE);
    }

    public View getView() { return mainLayout; }

    // ── Música — métodos públicos de compatibilidade ─────────────────────────

    public void playMusic() {
        if (!tocando) carregarFaixa(true);
    }

    public void pauseMusic() {
        if (musica != null && tocando) {
            musica.pause();
            tocando = false;
            atualizarBotoes();
        }
    }

    public void stopMusic() {
        if (musica != null) {
            try { if (tocando) musica.stop(); } catch (Exception ignored) {}
            tocando = false;
            atualizarBotoes();
        }
    }

    public void releaseMusic() {
        handler.removeCallbacks(atualizador);
        if (musica != null) {
            try { musica.release(); } catch (Exception ignored) {}
            musica = null;
            tocando = false;
        }
        // Também libera o vídeo
        if (video != null) {
            try { video.release(); } catch (Exception ignored) {}
            video = null;
            videoPronto = false;
        }
    }

    /**
     * Compatibilidade com SAMP.java — ignoramos a playlist externa e
     * usamos sempre as músicas reais de res/raw.
     */
    public void setPlaylist(String[] tracks, String title) {
        if (!tocando) carregarFaixa(true);
    }

    public void setMusicTitle(String title) {
        activity.runOnUiThread(() -> { if (tvTitle != null) tvTitle.setText(title); });
    }

    // ── Status de carregamento ────────────────────────────────────────────────

    public void updateStatus(String status) {
        activity.runOnUiThread(() -> { if (tvLoadingStatus != null) tvLoadingStatus.setText(status); });
    }

    public void updatePercent(int percent) {
        activity.runOnUiThread(() -> {
            if (tvLoadingPercent != null) tvLoadingPercent.setText(percent + "%");
        });
    }

    public void startLoadingSequence() {
        if (loadingStarted) return;
        loadingStarted  = true;
        loadingState    = 0;
        stateStartTime  = System.currentTimeMillis();
        gameReady       = false;
        networkReady    = false;
        updateStatus(STATUS_RESOURCES);

        handler.postDelayed(() -> {
            if (loadingState == 0) {
                loadingState   = 1;
                stateStartTime = System.currentTimeMillis();
                updateStatus(STATUS_CONNECTING);
                handler.postDelayed(() -> {
                    if (loadingState == 1) {
                        loadingState   = 2;
                        stateStartTime = System.currentTimeMillis();
                        updateStatus(STATUS_AUTHENTICATING);
                    }
                }, MIN_CONNECTING_TIME);
            }
        }, MIN_RESOURCES_TIME);
    }

    public void onGameReady() {
        gameReady = true;
        if (loadingState == 0) {
            long elapsed = System.currentTimeMillis() - stateStartTime;
            long wait    = Math.max(0L, MIN_RESOURCES_TIME - elapsed);
            handler.postDelayed(() -> { if (loadingState == 0) advanceToConnecting(); }, wait);
        }
    }

    public void onNetworkReady() {
        networkReady = true;
        if (loadingState == 1) {
            long elapsed = System.currentTimeMillis() - stateStartTime;
            long wait    = Math.max(0L, MIN_CONNECTING_TIME - elapsed);
            handler.postDelayed(() -> { if (loadingState == 1) advanceToAuthenticating(); }, wait);
        }
    }

    /** Mantido para compatibilidade com SAMP.java. */
    public void skipToAuthenticating() { onNetworkReady(); }

    // ── Internos de loading ───────────────────────────────────────────────────

    private void advanceToConnecting() {
        if (loadingState != 0) return;
        loadingState   = 1;
        stateStartTime = System.currentTimeMillis();
        updateStatus(STATUS_CONNECTING);
        handler.postDelayed(() -> { if (loadingState == 1) advanceToAuthenticating(); }, MIN_CONNECTING_TIME);
        if (networkReady) {
            long wait = Math.max(0L, MIN_CONNECTING_TIME - (System.currentTimeMillis() - stateStartTime));
            handler.postDelayed(() -> { if (loadingState == 1) advanceToAuthenticating(); }, wait);
        }
    }

    private void advanceToAuthenticating() {
        if (loadingState != 1) return;
        loadingState   = 2;
        stateStartTime = System.currentTimeMillis();
        updateStatus(STATUS_AUTHENTICATING);
    }

    // ── Música — internos ────────────────────────────────────────────────────

    private void carregarFaixa(boolean tocarAgora) {
        if (musica != null) { musica.release(); musica = null; }
        if (barraMusica   != null) barraMusica.setProgress(0);
        if (tvTempoAtual  != null) tvTempoAtual.setText("0:00");
        if (tvTempoTotal  != null) tvTempoTotal.setText("0:00");
        if (tvTitle       != null) tvTitle.setText(TRACK_NAMES[indice]);

        int resId = activity.getResources().getIdentifier(
                TRACK_RAW[indice], "raw", activity.getPackageName());
        if (resId != 0) {
            musica = MediaPlayer.create(activity, resId);
            if (musica != null) {
                musica.setVolume(mudo ? 0f : 1f, mudo ? 0f : 1f);
                musica.setOnCompletionListener(mp -> {
                    activity.runOnUiThread(() -> trocarFaixa(1));
                });
                if (tocarAgora) musica.start();
            }
        }
        tocando = tocarAgora && musica != null;
        atualizarBotoes();
        // Inicia o ticker de progresso
        handler.removeCallbacks(atualizador);
        handler.post(atualizador);
    }

    private void alternarPlay() {
        if (musica == null) return;
        if (tocando) musica.pause(); else musica.start();
        tocando = !tocando;
        atualizarBotoes();
    }

    private void trocarFaixa(int passo) {
        indice = (indice + passo + TRACK_RAW.length) % TRACK_RAW.length;
        carregarFaixa(tocando);
    }

    private void alternarMudo() {
        mudo = !mudo;
        if (musica != null) musica.setVolume(mudo ? 0f : 1f, mudo ? 0f : 1f);
        atualizarBotoes();
    }

    private void atualizarBotoes() {
        if (btnPlayPause != null)
            btnPlayPause.setImageResource(tocando ? R.drawable.ld_ic_pause : R.drawable.ld_ic_play);
        if (btnVolume != null)
            btnVolume.setImageResource(mudo ? R.drawable.ld_ic_volume_off : R.drawable.ld_ic_volume);
        if (tvStatus != null)
            tvStatus.setText(tocando ? "Reproduzindo" : "Pausado");
    }

    private String formatar(int ms) {
        int s = ms / 1000;
        return String.format(Locale.getDefault(), "%d:%02d", s / 60, s % 60);
    }

    // ── Vídeo de fundo (TextureView.SurfaceTextureListener) ──────────────────
    // O vídeo NUNCA é pausado/resumido — roda continuamente enquanto a Activity existe.

    @Override
    public void onSurfaceTextureAvailable(SurfaceTexture st, int width, int height) {
        try {
            AssetFileDescriptor afd = activity.getResources().openRawResourceFd(R.raw.fundo);
            superficie = new Surface(st);
            video = new MediaPlayer();
            video.setDataSource(afd.getFileDescriptor(), afd.getStartOffset(), afd.getLength());
            afd.close();
            video.setSurface(superficie);
            video.setLooping(true);
            video.setVolume(0f, 0f);
            video.setOnVideoSizeChangedListener((mp, w, h) -> {
                videoW = w;
                videoH = h;
                ajustarCorte(width, height);
            });
            video.setOnPreparedListener(mp -> {
                videoPronto = true;
                mp.start();
            });
            video.prepareAsync();
        } catch (Exception e) {
            android.util.Log.w("LoadingScreen", "Vídeo indisponível: " + e.getMessage());
        }
    }

    @Override
    public void onSurfaceTextureSizeChanged(SurfaceTexture st, int w, int h) {
        ajustarCorte(w, h);
    }

    @Override
    public boolean onSurfaceTextureDestroyed(SurfaceTexture st) {
        // Libera apenas o Surface/MediaPlayer do vídeo — a música continua
        videoPronto = false;
        if (video != null) { video.release(); video = null; }
        if (superficie != null) { superficie.release(); superficie = null; }
        return true;
    }

    @Override
    public void onSurfaceTextureUpdated(SurfaceTexture st) {}

    /** Redimensiona o vídeo para cobrir toda a tela (centerCrop). */
    private void ajustarCorte(int vw, int vh) {
        if (textureVideo == null || videoW == 0 || videoH == 0 || vw == 0 || vh == 0) return;
        float escala = Math.max((float) vw / videoW, (float) vh / videoH);
        Matrix m = new Matrix();
        m.setScale(videoW * escala / vw, videoH * escala / vh, vw / 2f, vh / 2f);
        textureVideo.setTransform(m);
    }
}
