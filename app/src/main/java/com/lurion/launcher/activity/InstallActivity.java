package com.nexion.launcher.activity;

import android.annotation.SuppressLint;
import android.Manifest;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.res.AssetFileDescriptor;
import android.graphics.Color;
import android.graphics.Matrix;
import android.graphics.SurfaceTexture;
import android.media.MediaPlayer;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Surface;
import android.view.TextureView;
import android.view.WindowManager;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.ImageButton;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;
import androidx.core.app.ActivityCompat;
import androidx.core.app.NotificationCompat;
import androidx.core.app.NotificationManagerCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.core.view.WindowInsetsControllerCompat;

import com.nexion.online.R;
import com.nexion.launcher.api.Api;
import com.nexion.launcher.util.Util;

import com.liulishuo.filedownloader.BaseDownloadTask;
import com.liulishuo.filedownloader.FileDownloadSampleListener;
import com.liulishuo.filedownloader.FileDownloader;

import org.json.JSONObject;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

public class InstallActivity extends AppCompatActivity
        implements TextureView.SurfaceTextureListener {

    private static final String CHANNEL_ID = "game_download_channel";
    private static final int NOTIFICATION_ID = 1;

    // Músicas — res/raw/musica1.mp3, musica2.mp3, musica3.mp3
    private static final String[] TRACK_RAW  = {"musica1", "musica2", "musica3"};
    private static final String[] TRACK_NAMES = {
        "Samba de Malandro — MC Paulin da Capital",
        "A Danada Me Ligando — MC Cebezinho",
        "Diário de um Cafajeste — MC Lele JP"
    };

    // Música
    private MediaPlayer musica;
    private int indice = 0;
    private boolean tocando = false;
    private boolean mudo = false;
    private ImageButton btnPlayPause;
    private ImageButton btnVolume;
    private ProgressBar barraMusica;
    private TextView txtTempoAtual, txtTempoTotal, txtStatus;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable atualizador = new Runnable() {
        @Override public void run() {
            if (musica != null && tocando) {
                int total = musica.getDuration();
                if (total > 0) {
                    int pos = musica.getCurrentPosition();
                    if (barraMusica != null) barraMusica.setProgress((int)(pos * 1000L / total));
                    if (txtTempoAtual != null) txtTempoAtual.setText(formatar(pos));
                    if (txtTempoTotal != null) txtTempoTotal.setText(formatar(total));
                }
            }
            handler.postDelayed(this, 250);
        }
    };

    // Vídeo de fundo
    private MediaPlayer video;
    private Surface superficie;
    private boolean videoPronto = false;
    private int videoW = 0, videoH = 0;

    // Download
    File folder;
    private NotificationManagerCompat notificationManager;
    private NotificationCompat.Builder notificationBuilder;
    private Handler mainHandler;
    private boolean isDownloadInProgress = false;
    private static boolean isToastShown = false;

    // ── Tela REALIDADE (interface do zip) sobre a UI nativa ──────────────────
    // A mecanica de download (FileDownloader + extracao) nao muda; so a tela
    // que o usuario ve passa a ser a do zip, alimentada pelo progresso real.
    private WebView zipWeb;
    private volatile boolean zipDestruindo = false;

    @SuppressLint("SetJavaScriptEnabled")
    private void mostrarTelaZip() {
        zipWeb = new WebView(this);
        zipWeb.setBackgroundColor(Color.BLACK);
        WebSettings s = zipWeb.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setAllowFileAccess(true);
        s.setMediaPlaybackRequiresUserGesture(false);
        s.setSupportZoom(false);
        s.setBuiltInZoomControls(false);
        s.setDisplayZoomControls(false);
        s.setTextZoom(100);
        zipWeb.setWebViewClient(new WebViewClient() {
            @Override public void onPageFinished(WebView view, String url) {
                super.onPageFinished(view, url);
                zipJs("window.setModo(\"baixando\")");
            }
        });
        zipWeb.loadUrl("file:///android_asset/index.html#baixando");
        addContentView(zipWeb, new android.view.ViewGroup.LayoutParams(
                android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                android.view.ViewGroup.LayoutParams.MATCH_PARENT));
        zipWeb.bringToFront();
    }

    private void zipJs(String code) {
        runOnUiThread(() -> {
            if (!zipDestruindo && !isFinishing() && zipWeb != null) {
                zipWeb.evaluateJavascript(code, null);
            }
        });
    }

    private void zipProgresso(String nome, int pct) {
        if (nome != null && !nome.trim().isEmpty()) {
            zipJs("window.setArquivo(" + JSONObject.quote(nome) + ")");
        }
        zipJs("window.setProgresso(" + Math.max(0, Math.min(100, pct)) + ")");
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        mainHandler = new Handler(Looper.getMainLooper());
        setContentView(R.layout.activity_install);

        esconderBarras();
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);

        // Vídeo de fundo
        TextureView textureVideo = findViewById(R.id.textureVideo);
        if (textureVideo != null) textureVideo.setSurfaceTextureListener(this);

        // Referências do player
        btnPlayPause  = findViewById(R.id.install_btn_play_pause);
        btnVolume     = findViewById(R.id.install_btn_mute);
        barraMusica   = findViewById(R.id.barraMusica);
        txtTempoAtual = findViewById(R.id.txtTempoAtual);
        txtTempoTotal = findViewById(R.id.txtTempoTotal);
        txtStatus     = findViewById(R.id.txtStatus);

        if (btnPlayPause != null) btnPlayPause.setOnClickListener(v -> alternarPlay());
        ImageButton btnPrev = findViewById(R.id.install_btn_prev);
        ImageButton btnNext = findViewById(R.id.install_btn_next);
        if (btnPrev != null) btnPrev.setOnClickListener(v -> trocarFaixa(-1));
        if (btnNext != null) btnNext.setOnClickListener(v -> trocarFaixa(1));
        if (btnVolume != null) btnVolume.setOnClickListener(v -> alternarMudo());

        carregarFaixa(true);
        handler.post(atualizador);

        // Tela REALIDADE (interface do zip) por cima da UI nativa
        mostrarTelaZip();

        // Download
        createNotificationChannel();
        notificationManager = NotificationManagerCompat.from(this);
        FileDownloader.setup(this);
        showStartNotification();
        startDownload();
    }

    // ── Música ──────────────────────────────────────────────────────────────

    private void carregarFaixa(boolean tocarAgora) {
        if (musica != null) { musica.release(); musica = null; }
        if (barraMusica != null) barraMusica.setProgress(0);
        if (txtTempoAtual != null) txtTempoAtual.setText("0:00");
        if (txtTempoTotal != null) txtTempoTotal.setText("0:00");

        TextView titulo = findViewById(R.id.install_music_title);
        if (titulo != null) titulo.setText(TRACK_NAMES[indice]);

        int id = getResources().getIdentifier(TRACK_RAW[indice], "raw", getPackageName());
        if (id != 0) {
            musica = MediaPlayer.create(this, id);
            if (musica != null) {
                musica.setVolume(mudo ? 0f : 1f, mudo ? 0f : 1f);
                musica.setOnCompletionListener(mp -> trocarFaixa(1));
                if (tocarAgora) musica.start();
            }
        }
        tocando = tocarAgora && musica != null;
        atualizarBotoes();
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
        if (txtStatus != null)
            txtStatus.setText(tocando ? "Reproduzindo" : "Pausado");
    }

    private String formatar(int ms) {
        int s = ms / 1000;
        return String.format(Locale.getDefault(), "%d:%02d", s / 60, s % 60);
    }

    private void releaseInstallMusic() {
        handler.removeCallbacks(atualizador);
        if (musica != null) { try { musica.release(); } catch (Exception ignored) {} musica = null; }
    }

    // ── Vídeo de fundo ───────────────────────────────────────────────────────

    @Override
    public void onSurfaceTextureAvailable(SurfaceTexture st, int width, int height) {
        try {
            AssetFileDescriptor afd = getResources().openRawResourceFd(R.raw.fundo);
            superficie = new Surface(st);
            video = new MediaPlayer();
            video.setDataSource(afd.getFileDescriptor(), afd.getStartOffset(), afd.getLength());
            afd.close();
            video.setSurface(superficie);
            video.setLooping(true);
            video.setVolume(0f, 0f);
            video.setOnVideoSizeChangedListener((mp, w, h) -> { videoW = w; videoH = h; ajustarCorte(width, height); });
            video.setOnPreparedListener(mp -> { videoPronto = true; mp.start(); });
            video.prepareAsync();
        } catch (Exception e) { android.util.Log.w("InstallActivity", "Vídeo indisponível: " + e.getMessage()); }
    }

    @Override
    public void onSurfaceTextureSizeChanged(SurfaceTexture st, int w, int h) { ajustarCorte(w, h); }

    @Override
    public boolean onSurfaceTextureDestroyed(SurfaceTexture st) {
        videoPronto = false;
        if (video != null) { video.release(); video = null; }
        if (superficie != null) { superficie.release(); superficie = null; }
        return true;
    }

    @Override public void onSurfaceTextureUpdated(SurfaceTexture st) {}

    private void ajustarCorte(int vw, int vh) {
        TextureView tv = findViewById(R.id.textureVideo);
        if (tv == null || videoW == 0 || videoH == 0 || vw == 0 || vh == 0) return;
        float escala = Math.max((float) vw / videoW, (float) vh / videoH);
        Matrix m = new Matrix();
        m.setScale(videoW * escala / vw, videoH * escala / vh, vw / 2f, vh / 2f);
        tv.setTransform(m);
    }

    private void esconderBarras() {
        WindowCompat.setDecorFitsSystemWindows(getWindow(), false);
        WindowInsetsControllerCompat c =
            new WindowInsetsControllerCompat(getWindow(), getWindow().getDecorView());
        c.hide(WindowInsetsCompat.Type.systemBars());
        c.setSystemBarsBehavior(WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
    }

    // ── Notificações ─────────────────────────────────────────────────────────

    private void createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationChannel channel = new NotificationChannel(
                CHANNEL_ID, "Baixando jogo", NotificationManager.IMPORTANCE_LOW);
            channel.setDescription("Notificações de download e instalação do jogo");
            NotificationManager manager = getSystemService(NotificationManager.class);
            if (manager != null) manager.createNotificationChannel(channel);
        }
    }

    private void showStartNotification() {
        Intent intent = new Intent(this, InstallActivity.class);
        intent.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK);
        PendingIntent pi = PendingIntent.getActivity(this, 0, intent,
            PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        notificationBuilder = new NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("Baixando jogo")
            .setContentText("Preparando o download...")
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentIntent(pi)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setOngoing(true).setOnlyAlertOnce(true)
            .setProgress(0, 0, true);
        if (notificationManager.areNotificationsEnabled())
            notificationManager.notify(NOTIFICATION_ID, notificationBuilder.build());
    }

    private void updateNotification(String title, String text, int progress, int max, boolean indet) {
        if (notificationBuilder != null) {
            notificationBuilder.setContentTitle(title).setContentText(text)
                .setProgress(max, progress, indet);
            if (notificationManager.areNotificationsEnabled())
                notificationManager.notify(NOTIFICATION_ID, notificationBuilder.build());
        }
    }

    private void showCompletionNotification() {
        Intent intent = new Intent(this, MainActivity.class);
        intent.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK);
        PendingIntent pi = PendingIntent.getActivity(this, 0, intent,
            PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        NotificationCompat.Builder b = new NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("Instalação concluída")
            .setContentText("Jogo instalado com sucesso!")
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentIntent(pi)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setAutoCancel(true);
        if (notificationManager.areNotificationsEnabled())
            notificationManager.notify(NOTIFICATION_ID + 1, b.build());
    }

    // ── Download ─────────────────────────────────────────────────────────────

    private String formatBytes(long bytes) {
        return bytes <= 0 ? "0 MB" : Util.bytesIntoHumanReadable(bytes);
    }

    private void updateInstallProgress(String stage, String fileName, int progress,
                                        long downloadedBytes, long totalBytes) {
        mainHandler.post(() -> {
            TextView stageView = findViewById(R.id.loading_text);
            TextView fileView  = findViewById(R.id.loading_file);
            TextView sizeView  = findViewById(R.id.loading_percent);
            ProgressBar bar    = findViewById(R.id.barraCarregamento);

            if (stageView != null) stageView.setText(stage);
            if (fileView != null) {
                String name = fileName == null || fileName.trim().isEmpty() ? "preparando..." : fileName;
                fileView.setText(name + " (" + Math.max(0, Math.min(100, progress)) + "%)");
            }
            if (sizeView != null) sizeView.setText(formatBytes(downloadedBytes) + " / " + formatBytes(totalBytes));
            if (bar != null) bar.setProgress(Math.max(0, Math.min(100, progress)));
            zipProgresso(fileName, progress);
        });
    }

    private void returnToMainActivity() {
        releaseInstallMusic();
        startActivity(new Intent(this, MainActivity.class));
        finish();
    }

    public void startDownload() {
        if (isDownloadInProgress) return;
        isDownloadInProgress = true;

        if (!Api.isStorageAvailable()) { safeShowToast("Armazenamento externo indisponível"); returnToMainActivity(); return; }

        folder = new File(Api.GAME_CACHE_PATH);
        if (!folder.exists() && !folder.mkdirs()) { safeShowToast("Não foi possível criar a pasta de download"); returnToMainActivity(); return; }

        updateInstallProgress("Baixando arquivos", "cache.zip", 0, 0, 0);
        updateNotification("Baixando jogo", "Iniciando download...", 0, 100, true);
        createDownloadTask(Api.GAME_CACHE_ZIP, folder.getPath()).start();
    }

    private BaseDownloadTask createDownloadTask(String url, String path) {
        return FileDownloader.getImpl().create(url)
            .setPath(path + "/cache.zip")
            .setCallbackProgressTimes(100).setMinIntervalUpdateSpeed(100)
            .setListener(new FileDownloadSampleListener() {
                @Override protected void pending(BaseDownloadTask t, int s, int tot) {
                    updateNotification("Baixando jogo", "Preparando o download...", 0, 100, true); }
                @Override protected void progress(BaseDownloadTask t, int s, int tot) {
                    if (tot <= 0) return;
                    int pct = (int)(s * 100L / tot);
                    updateInstallProgress("Baixando arquivos", "cache.zip", pct, s, tot);
                    updateNotification("Baixando jogo", formatBytes(s) + " / " + formatBytes(tot), pct, 100, false); }
                @Override protected void error(BaseDownloadTask t, Throwable e) {
                    isDownloadInProgress = false;
                    safeShowToast("Erro no download. Tente novamente.");
                    updateNotification("Erro", "Erro no download", 0, 100, false);
                    returnToMainActivity(); }
                @Override protected void connected(BaseDownloadTask t, String e, boolean c, int s, int tot) {
                    updateNotification("Baixando jogo", "Conectado ao servidor", 0, 100, true); }
                @Override protected void completed(BaseDownloadTask t) {
                    isDownloadInProgress = false;
                    updateInstallProgress("Extraindo arquivos", "preparando...", 0, 0, 0);
                    updateNotification("Baixando jogo", "Download concluído, extraindo...", 100, 100, false);
                    UnZipCache(); }
            });
    }

    public void UnZipCache() {
        final String inputFilePath = Api.GAME_CACHE_PATH + "/cache.zip";
        final String outputPath = Api.GAME_CACHE_PATH;
        new Thread(() -> {
            try {
                File zipFile = new File(inputFilePath);
                if (!zipFile.exists()) throw new Exception("ZIP não encontrado: " + inputFilePath);
                File outputDir = new File(outputPath);
                if (!outputDir.exists() && !outputDir.mkdirs()) throw new Exception("Não foi possível criar o diretório de destino");
                long total = extractZipWithProgress(zipFile, outputDir);
                createFteamFile(outputPath); createVersionFile(outputPath);
                if (zipFile.exists()) zipFile.delete();
                mainHandler.post(() -> {
                    updateInstallProgress("Concluído", "Download concluído", 100, total, total);
                    updateNotification("Sucesso", "Extração concluída", 100, 100, false);
                    afterDownload();
                });
            } catch (Exception e) {
                mainHandler.post(() -> {
                    safeShowToast("Erro na extração: " + e.getMessage());
                    updateNotification("Erro", "Erro na extração", 0, 100, false);
                    returnToMainActivity();
                });
            }
        }, "NexionCacheExtraction").start();
    }

    private long extractZipWithProgress(File zipFile, File outputDir) throws Exception {
        String outputRoot = outputDir.getCanonicalPath() + File.separator;
        List<ZipEntry> entries = new ArrayList<>();
        long totalBytes = 0L;
        try (ZipFile archive = new ZipFile(zipFile)) {
            java.util.Enumeration<? extends ZipEntry> en = archive.entries();
            while (en.hasMoreElements()) {
                ZipEntry e = en.nextElement(); entries.add(e);
                if (!e.isDirectory() && e.getSize() > 0) totalBytes += e.getSize();
            }
            long extracted = 0L; int lastPct = -1;
            for (ZipEntry entry : entries) {
                File target = new File(outputDir, entry.getName());
                if (!target.getCanonicalPath().startsWith(outputRoot))
                    throw new IOException("ZIP path traversal: " + entry.getName());
                if (entry.isDirectory()) { target.mkdirs(); continue; }
                File parent = target.getParentFile(); if (parent != null) parent.mkdirs();
                try (InputStream in = new BufferedInputStream(archive.getInputStream(entry));
                     OutputStream out = new BufferedOutputStream(new FileOutputStream(target))) {
                    byte[] buf = new byte[64 * 1024]; int n;
                    while ((n = in.read(buf)) != -1) {
                        out.write(buf, 0, n); extracted += n;
                        int pct = totalBytes > 0 ? (int) Math.min(99, extracted * 100 / totalBytes) : 0;
                        if (pct != lastPct) {
                            lastPct = pct;
                            String name = entry.getName().replace('\\', '/');
                            updateInstallProgress("Extraindo arquivos", name, pct, extracted, totalBytes);
                            updateNotification("Extração", name, pct, 100, false);
                        }
                    }
                }
            }
            return totalBytes;
        }
    }

    private void createFteamFile(String p) {
        try { new java.io.FileWriter(new File(p, "fteam.txt")).close(); } catch (Exception ignored) {}
    }
    private void createVersionFile(String p) {
        try { java.io.FileWriter w = new java.io.FileWriter(new File(p, "version.txt")); w.write("1.0.0"); w.close(); } catch (Exception ignored) {}
    }

    public void afterDownload() {
        createFteamFile(Api.GAME_CACHE_PATH); createVersionFile(Api.GAME_CACHE_PATH);
        showCompletionNotification(); safeShowToast("Jogo instalado com sucesso!");
        setResult(RESULT_OK); returnToMainActivity();
    }

    private void safeShowToast(String msg) {
        if (isToastShown) return; isToastShown = true;
        mainHandler.post(() -> {
            try {
                Toast.makeText(InstallActivity.this, msg, Toast.LENGTH_SHORT).show();
                mainHandler.postDelayed(() -> isToastShown = false, 2000);
            } catch (Exception e) { isToastShown = false; }
        });
    }

    // ── Ciclo de vida ─────────────────────────────────────────────────────────

    @Override protected void onPause() {
        super.onPause();
        if (zipWeb != null) zipWeb.onPause();
        if (musica != null && musica.isPlaying()) { musica.pause(); tocando = false; atualizarBotoes(); }
    }

    @Override protected void onResume() {
        super.onResume();
        if (zipWeb != null) zipWeb.onResume();
        if (tocando && musica != null && !musica.isPlaying()) musica.start();
    }

    @Override protected void onDestroy() {
        super.onDestroy();
        zipDestruindo = true;
        if (zipWeb != null) { zipWeb.destroy(); zipWeb = null; }
        releaseInstallMusic();
        if (isDownloadInProgress) FileDownloader.getImpl().pauseAll();
        if (notificationManager != null) notificationManager.cancel(NOTIFICATION_ID);
        if (mainHandler != null) mainHandler.removeCallbacksAndMessages(null);
        if (video != null) { video.release(); video = null; }
    }
}
