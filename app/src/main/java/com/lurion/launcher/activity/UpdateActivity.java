package com.nexion.launcher.activity;

import android.annotation.SuppressLint;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Intent;
import android.content.res.AssetFileDescriptor;
import android.graphics.Color;
import android.graphics.Matrix;
import android.graphics.SurfaceTexture;
import android.media.MediaPlayer;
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
import androidx.core.app.NotificationCompat;
import androidx.core.app.NotificationManagerCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.core.view.WindowInsetsControllerCompat;

import com.akexorcist.roundcornerprogressbar.RoundCornerProgressBar;
import com.nexion.online.R;
import com.nexion.launcher.api.Api;
import com.nexion.launcher.util.Util;

import com.liulishuo.filedownloader.BaseDownloadTask;
import com.liulishuo.filedownloader.FileDownloadSampleListener;
import com.liulishuo.filedownloader.FileDownloader;

import org.json.JSONArray;
import org.json.JSONObject;

import com.nexion.launcher.update.UpdateFileEntry;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

public class UpdateActivity extends AppCompatActivity
        implements TextureView.SurfaceTextureListener {

    private static final String CHANNEL_ID = "game_update_channel";
    private static final int NOTIFICATION_ID = 2;

    // ── Músicas (res/raw) ────────────────────────────────────────────────────
    private static final String[] TRACK_RAW   = {"musica1", "musica2", "musica3"};
    private static final String[] TRACK_NAMES = {
        "Samba de Malandro — MC Paulin da Capital",
        "A Danada Me Ligando — MC Cebezinho",
        "Diário de um Cafajeste — MC Lele JP"
    };

    // Player de música
    private MediaPlayer musica;
    private int indice   = 0;
    private boolean tocando = false;
    private boolean mudo    = false;
    private ImageButton btnPlayPause;
    private ImageButton btnVolume;
    private ProgressBar barraMusica;
    private TextView txtTempoAtual, txtTempoTotal, txtStatusMusica;

    private final Handler musicHandler = new Handler(Looper.getMainLooper());
    private final Runnable atualizador = new Runnable() {
        @Override public void run() {
            if (musica != null && tocando) {
                int total = musica.getDuration();
                if (total > 0) {
                    int pos = musica.getCurrentPosition();
                    if (barraMusica   != null) barraMusica.setProgress((int)(pos * 1000L / total));
                    if (txtTempoAtual != null) txtTempoAtual.setText(formatar(pos));
                    if (txtTempoTotal != null) txtTempoTotal.setText(formatar(total));
                }
            }
            musicHandler.postDelayed(this, 250);
        }
    };

    // Vídeo de fundo
    private MediaPlayer video;
    private Surface superficie;
    private boolean videoPronto = false;
    private int videoW = 0, videoH = 0;

    // Download
    RoundCornerProgressBar progressbar;
    File folder;
    private NotificationManagerCompat notificationManager;
    private NotificationCompat.Builder notificationBuilder;
    private Handler mainHandler;
    private boolean isDownloadInProgress = false;
    private static boolean isToastShown = false;

    private String updateUrl;
    private String newVersion;
    private String pendingFilesJson = "[]";

    // ── Tela REALIDADE (interface do zip) sobre a UI nativa ──────────────────
    // A mecanica de download nao muda; so a tela que o usuario ve passa a ser
    // a do zip, alimentada pelo progresso real (nome + % em tempo real).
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

        Intent intent = getIntent();
        if (intent != null && intent.hasExtra("update_url") && intent.hasExtra("new_version")) {
            updateUrl = intent.getStringExtra("update_url");
            newVersion = intent.getStringExtra("new_version");
            String extra = intent.getStringExtra("update_files");
            pendingFilesJson = (extra != null && !extra.isEmpty()) ? extra : "[]";
        } else {
            safeShowToast("Erro: dados de atualização não recebidos");
            returnToMainActivity();
            return;
        }

        createNotificationChannel();
        notificationManager = NotificationManagerCompat.from(this);

        initializeUI();
    }

    private void initializeUI() {
        setContentView(R.layout.activity_update);
        progressbar = findViewById(R.id.progress_bar);

        esconderBarras();
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);

        // Vídeo de fundo
        TextureView textureVideo = findViewById(R.id.textureVideo);
        if (textureVideo != null) textureVideo.setSurfaceTextureListener(this);

        // Referências do player de música
        btnPlayPause  = findViewById(R.id.update_btn_play_pause);
        btnVolume     = findViewById(R.id.update_btn_mute);
        barraMusica   = findViewById(R.id.update_barra_musica);
        txtTempoAtual = findViewById(R.id.update_txt_tempo_atual);
        txtTempoTotal = findViewById(R.id.update_txt_tempo_total);
        txtStatusMusica = findViewById(R.id.update_txt_status);

        if (btnPlayPause != null) btnPlayPause.setOnClickListener(v -> alternarPlay());
        ImageButton btnPrev = findViewById(R.id.update_btn_prev);
        ImageButton btnNext = findViewById(R.id.update_btn_next);
        if (btnPrev != null) btnPrev.setOnClickListener(v -> trocarFaixa(-1));
        if (btnNext != null) btnNext.setOnClickListener(v -> trocarFaixa(1));
        if (btnVolume != null) btnVolume.setOnClickListener(v -> alternarMudo());

        carregarFaixa(true);
        musicHandler.post(atualizador);

        // Tela REALIDADE (interface do zip) por cima da UI nativa
        mostrarTelaZip();

        FileDownloader.setup(this);
        showStartNotification();
        startDownload();
    }

    // ── Música ───────────────────────────────────────────────────────────────

    private void carregarFaixa(boolean tocarAgora) {
        if (musica != null) { musica.release(); musica = null; }
        if (barraMusica   != null) barraMusica.setProgress(0);
        if (txtTempoAtual != null) txtTempoAtual.setText("0:00");
        if (txtTempoTotal != null) txtTempoTotal.setText("0:00");

        TextView titulo = findViewById(R.id.update_music_title);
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
        atualizarBotoesMusica();
    }

    private void alternarPlay() {
        if (musica == null) return;
        if (tocando) musica.pause(); else musica.start();
        tocando = !tocando;
        atualizarBotoesMusica();
    }

    private void trocarFaixa(int passo) {
        indice = (indice + passo + TRACK_RAW.length) % TRACK_RAW.length;
        carregarFaixa(tocando);
    }

    private void alternarMudo() {
        mudo = !mudo;
        if (musica != null) musica.setVolume(mudo ? 0f : 1f, mudo ? 0f : 1f);
        atualizarBotoesMusica();
    }

    private void atualizarBotoesMusica() {
        if (btnPlayPause != null)
            btnPlayPause.setImageResource(tocando ? R.drawable.ld_ic_pause : R.drawable.ld_ic_play);
        if (btnVolume != null)
            btnVolume.setImageResource(mudo ? R.drawable.ld_ic_volume_off : R.drawable.ld_ic_volume);
        if (txtStatusMusica != null)
            txtStatusMusica.setText(tocando ? "Reproduzindo" : "Pausado");
    }

    private String formatar(int ms) {
        int s = ms / 1000;
        return String.format(Locale.getDefault(), "%d:%02d", s / 60, s % 60);
    }

    private void releaseMusic() {
        musicHandler.removeCallbacks(atualizador);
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
            video.setOnVideoSizeChangedListener((mp, w, h) -> {
                videoW = w; videoH = h; ajustarCorte(width, height);
            });
            video.setOnPreparedListener(mp -> { videoPronto = true; mp.start(); });
            video.prepareAsync();
        } catch (Exception e) {
            android.util.Log.w("UpdateActivity", "Vídeo indisponível: " + e.getMessage());
        }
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

    private void createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationChannel channel = new NotificationChannel(
                    CHANNEL_ID,
                    "Atualização do jogo",
                    NotificationManager.IMPORTANCE_LOW
            );
            channel.setDescription("Notificações de download de atualizações do jogo");

            NotificationManager manager = getSystemService(NotificationManager.class);
            if (manager != null) {
                manager.createNotificationChannel(channel);
            }
        }
    }

    private void showStartNotification() {
        Intent intent = new Intent(this, UpdateActivity.class);
        intent.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK);
        PendingIntent pendingIntent = PendingIntent.getActivity(this, 0, intent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        notificationBuilder = new NotificationCompat.Builder(this, CHANNEL_ID)
                .setContentTitle("Atualização do jogo")
                .setContentText("Preparando o download...")
                .setSmallIcon(R.mipmap.ic_launcher)
                .setContentIntent(pendingIntent)
                .setPriority(NotificationCompat.PRIORITY_LOW)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setProgress(0, 0, true);

        if (notificationManager.areNotificationsEnabled()) {
            notificationManager.notify(NOTIFICATION_ID, notificationBuilder.build());
        }
    }

    private void updateNotification(String title, String text, int progress, int maxProgress, boolean indeterminate) {
        if (notificationBuilder != null) {
            notificationBuilder
                    .setContentTitle(title)
                    .setContentText(text)
                    .setProgress(maxProgress, progress, indeterminate);

            if (notificationManager.areNotificationsEnabled()) {
                notificationManager.notify(NOTIFICATION_ID, notificationBuilder.build());
            }
        }
    }

    private void showCompletionNotification() {
        Intent intent = new Intent(this, MainActivity.class);
        intent.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK);
        PendingIntent pendingIntent = PendingIntent.getActivity(this, 0, intent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        NotificationCompat.Builder builder = new NotificationCompat.Builder(this, CHANNEL_ID)
                .setContentTitle("Atualização concluída")
                .setContentText("Jogo atualizado com sucesso!")
                .setSmallIcon(R.mipmap.ic_launcher)
                .setContentIntent(pendingIntent)
                .setPriority(NotificationCompat.PRIORITY_DEFAULT)
                .setAutoCancel(true);

        if (notificationManager.areNotificationsEnabled()) {
            notificationManager.notify(NOTIFICATION_ID + 1, builder.build());
        }
    }

    private void returnToMainActivity() {
        setResult(RESULT_CANCELED);
        finish();
    }

    private void returnToMainActivityWithSuccess() {
        setResult(RESULT_OK);
        finish();
    }

    private String formatBytes(long bytes) {
        return bytes <= 0 ? "0 MB" : Util.bytesIntoHumanReadable(bytes);
    }

    private void updateInstallProgress(String stage, String fileName, int progress,
                                       long downloadedBytes, long totalBytes) {
        mainHandler.post(() -> {
            TextView stageView = findViewById(R.id.loading_text);
            TextView fileView = findViewById(R.id.loading_file);
            TextView sizeView = findViewById(R.id.loading_percent);
            RoundCornerProgressBar bar = findViewById(R.id.progress_bar);

            if (stageView != null)
                stageView.setText(stage);
            if (fileView != null) {
                String visibleName = fileName == null || fileName.trim().isEmpty()
                        ? "preparando..." : fileName;
                fileView.setText("Baixando: " + visibleName + " (" +
                        Math.max(0, Math.min(100, progress)) + "%)");
            }
            if (sizeView != null) {
                sizeView.setText(formatBytes(downloadedBytes) + " de " +
                        formatBytes(totalBytes));
            }
            if (bar != null)
                bar.setProgress(Math.max(0, Math.min(100, progress)));
            zipProgresso(fileName, progress);
        });
    }

    private void updateExtractionProgress(String fileName, int progress,
                                          long extractedBytes, long totalBytes) {
        updateInstallProgress("Atualizando arquivos", fileName, progress,
                extractedBytes, totalBytes);
    }

    public void startDownload() {
        if (isDownloadInProgress) {
            return;
        }
        isDownloadInProgress = true;

        if (!Api.isStorageAvailable()) {
            safeShowToast("Armazenamento externo indisponível");
            returnToMainActivity();
            return;
        }

        folder = new File(Api.GAME_CACHE_PATH);
        if (!folder.exists() && !folder.mkdirs()) {
            safeShowToast("Não foi possível criar a pasta de download");
            returnToMainActivity();
            return;
        }

        // Se o version.json forneceu arquivos individuais, baixa só eles (sem update.zip)
        if (!parseFileEntries(pendingFilesJson).isEmpty()) {
            isDownloadInProgress = false; // libera flag antes de entrar no novo fluxo
            updateInstallProgress("Baixando arquivos", "", 0, 0, 0);
            updateNotification("Baixando atualização", "Iniciando download...", 0, 100, true);
            downloadIndividualFiles(() -> {
                updateVersionFile(Api.GAME_CACHE_PATH);
                mainHandler.post(this::afterUpdate);
            });
            return;
        }

        updateInstallProgress("Atualizando arquivos", "update.zip", 0, 0, 0);
        updateNotification("Baixando atualização", "Iniciando download...", 0, 100, true);

        createDownloadTask(updateUrl, folder.getPath()).start();
    }

    private BaseDownloadTask createDownloadTask(String url, String path) {
        return FileDownloader.getImpl().create(url)
                .setPath(path + "/update.zip")
                .setCallbackProgressTimes(100)
                .setMinIntervalUpdateSpeed(100)
                .setListener(new FileDownloadSampleListener() {

                    @Override
                    protected void pending(BaseDownloadTask task, int soFarBytes, int totalBytes) {
                        updateNotification("Baixando atualização", "Preparando o download...", 0, 100, true);
                    }

                    @Override
                    protected void progress(BaseDownloadTask task, int soFarBytes, int totalBytes) {
                        if (totalBytes <= 0) return;

                        long progressPercent = soFarBytes * 100L / totalBytes;
                        updateInstallProgress("Atualizando arquivos", "update.zip",
                                (int) progressPercent, soFarBytes, totalBytes);

                        updateNotification("Baixando atualização",
                                "Download: " + formatBytes(soFarBytes) + " / " + formatBytes(totalBytes),
                                (int) progressPercent, 100, false);
                    }

                    @Override
                    protected void error(BaseDownloadTask task, Throwable e) {
                        isDownloadInProgress = false;
                        safeShowToast("Ocorreu um erro ao baixar a atualização");
                        updateNotification("Erro", "Erro no download", 0, 100, false);
                        returnToMainActivity();
                    }

                    @Override
                    protected void connected(BaseDownloadTask task, String etag, boolean isContinue, int soFarBytes, int totalBytes) {
                        updateNotification("Baixando atualização", "Conectado ao servidor", 0, 100, true);
                    }

                    @Override
                    protected void completed(BaseDownloadTask task) {
                        isDownloadInProgress = false;
                        updateInstallProgress("Atualizando arquivos", "preparando arquivos", 0, 0, 0);
                        updateNotification("Atualização do jogo", "Download concluído, instalando...", 100, 100, false);
                        installUpdate();
                    }
                });
    }

    public void installUpdate(){
        final String inputFilePath = Api.GAME_CACHE_PATH + "/update.zip";
        final String outputPath = Api.GAME_CACHE_PATH;

        new Thread(() -> {
            try {
                File zipFile = new File(inputFilePath);
                if (!zipFile.exists()) {
                    throw new Exception("Arquivo ZIP não encontrado: " + inputFilePath);
                }

                File outputDir = new File(outputPath);
                if (!outputDir.exists() && !outputDir.mkdirs()) {
                    throw new Exception("Não foi possível criar o diretório de destino: " + outputPath);
                }

                long extractedTotalBytes = extractZipWithProgress(zipFile, outputDir);
                updateVersionFile(outputPath);
                if (zipFile.exists() && !zipFile.delete()) {
                    android.util.Log.w("UpdateActivity", "Não foi possível remover o update.zip após a extração");
                }

                mainHandler.post(() -> {
                    updateInstallProgress("Atualização concluída", "Download concluído", 100,
                            extractedTotalBytes, extractedTotalBytes);
                    updateNotification("Sucesso", "Atualização instalada", 100, 100, false);
                    downloadIndividualFiles(this::afterUpdate);
                });
            } catch (Exception e) {
                mainHandler.post(() -> {
                    safeShowToast("Erro ao instalar a atualização: " + e.getMessage());
                    updateNotification("Erro", "Erro na instalação", 0, 100, false);
                    returnToMainActivity();
                });
            }
        }, "NexionCacheUpdateExtraction").start();
    }

    private long extractZipWithProgress(File zipFile, File outputDir) throws Exception {
        String outputRoot = outputDir.getCanonicalPath() + File.separator;
        List<ZipEntry> entries = new ArrayList<>();
        long totalBytes = 0L;

        try (ZipFile archive = new ZipFile(zipFile)) {
            java.util.Enumeration<? extends ZipEntry> enumeration = archive.entries();
            while (enumeration.hasMoreElements()) {
                ZipEntry entry = enumeration.nextElement();
                entries.add(entry);
                if (!entry.isDirectory() && entry.getSize() > 0)
                    totalBytes += entry.getSize();
            }

            long extractedBytes = 0L;
            int lastProgress = -1;
            for (ZipEntry entry : entries) {
                String entryName = entry.getName();
                File target = new File(outputDir, entryName);
                String targetPath = target.getCanonicalPath();
                if (!targetPath.equals(outputDir.getCanonicalPath()) &&
                        !targetPath.startsWith(outputRoot)) {
                    throw new IOException("Entrada ZIP inválida: " + entryName);
                }

                if (entry.isDirectory()) {
                    if (!target.exists() && !target.mkdirs())
                        throw new IOException("Não foi possível criar: " + targetPath);
                    continue;
                }

                File parent = target.getParentFile();
                if (parent != null && !parent.exists() && !parent.mkdirs())
                    throw new IOException("Não foi possível criar: " + parent.getAbsolutePath());

                try (InputStream input = new BufferedInputStream(archive.getInputStream(entry));
                     OutputStream output = new BufferedOutputStream(new FileOutputStream(target))) {
                    byte[] buffer = new byte[64 * 1024];
                    int count;
                    while ((count = input.read(buffer)) != -1) {
                        output.write(buffer, 0, count);
                        extractedBytes += count;
                        int progress = totalBytes > 0
                                ? (int) Math.min(99L, extractedBytes * 100L / totalBytes)
                                : 0;
                        if (progress != lastProgress) {
                            lastProgress = progress;
                            String visibleName = entryName.replace('\\', '/');
                            updateExtractionProgress(visibleName, progress,
                                    extractedBytes, totalBytes);
                            updateNotification("Extração", "Baixando: " + visibleName,
                                    progress, 100, false);
                        }
                    }
                    output.flush();
                }
            }

            updateExtractionProgress("concluindo arquivos", 100, totalBytes, totalBytes);
            updateNotification("Extração", "Arquivos extraídos", 100, 100, false);
            return totalBytes;
        }
    }

    private void updateVersionFile(String outputPath) {
        try {
            File versionFile = new File(outputPath, "version.txt");
            java.io.FileWriter writer = new java.io.FileWriter(versionFile);
            writer.write(newVersion);
            writer.close();
        } catch (Exception e) {
            e.printStackTrace();
        }
    }

    /**
     * Baixa cada arquivo listado no array "files" do version.json.
     * Os arquivos são salvos em caminhos relativos a {@link Api#GAME_CACHE_PATH}.
     * Entradas inválidas (path absoluto, traversal, url vazia) são ignoradas com aviso.
     * Ao término — com ou sem erros por arquivo — chama {@code onComplete} na thread principal.
     */
    private void downloadIndividualFiles(Runnable onComplete) {
        List<UpdateFileEntry> entries = parseFileEntries(pendingFilesJson);

        if (entries.isEmpty()) {
            mainHandler.post(onComplete);
            return;
        }

        new Thread(() -> {
            int total = entries.size();
            for (int i = 0; i < total; i++) {
                UpdateFileEntry entry = entries.get(i);

                if (!entry.isSafe()) {
                    android.util.Log.w("UpdateActivity",
                            "Entrada ignorada (caminho inválido): " + entry);
                    continue;
                }

                String relativePath = entry.getPath();
                String fileUrl      = entry.getUrl();
                int    fileIndex    = i + 1;

                // UI: exibe nome do arquivo e progresso global da lista
                int globalProgress = (int) ((fileIndex - 1) * 100L / total);
                mainHandler.post(() -> updateInstallProgress(
                        "Baixando arquivos (" + fileIndex + "/" + total + ")",
                        relativePath, globalProgress, 0, 0));
                updateNotification("Baixando arquivos",
                        relativePath + " (" + fileIndex + "/" + total + ")",
                        globalProgress, 100, false);

                try {
                    downloadSingleFile(fileUrl, relativePath);
                } catch (Exception e) {
                    android.util.Log.e("UpdateActivity",
                            "Falha ao baixar arquivo: " + relativePath + " — " + e.getMessage(), e);
                    // Continua para o próximo arquivo sem abortar todo o update
                }
            }

            mainHandler.post(() -> {
                updateInstallProgress("Arquivos adicionais prontos", "", 100, 0, 0);
                updateNotification("Arquivos prontos", "Todos os arquivos baixados", 100, 100, false);
                onComplete.run();
            });
        }, "NexionFilesDownload").start();
    }

    /**
     * Baixa um único arquivo de {@code fileUrl} e salva em
     * {@code Api.GAME_CACHE_PATH/relativePath}, criando diretórios intermediários.
     */
    private void downloadSingleFile(String fileUrl, String relativePath) throws Exception {
        File destFile   = new File(Api.GAME_CACHE_PATH, relativePath);
        String rootPath = new File(Api.GAME_CACHE_PATH).getCanonicalPath() + File.separator;

        // Verificação de path traversal pós-resolve
        if (!destFile.getCanonicalPath().startsWith(rootPath)) {
            throw new IOException("Caminho destino fora da raiz permitida: " + relativePath);
        }

        File parentDir = destFile.getParentFile();
        if (parentDir != null && !parentDir.exists() && !parentDir.mkdirs()) {
            throw new IOException("Não foi possível criar diretório: " + parentDir.getAbsolutePath());
        }

        URL url = new URL(fileUrl);
        HttpURLConnection connection = (HttpURLConnection) url.openConnection();
        connection.setRequestMethod("GET");
        connection.setConnectTimeout(15000);
        connection.setReadTimeout(30000);
        connection.setInstanceFollowRedirects(true);
        connection.connect();

        int responseCode = connection.getResponseCode();
        if (responseCode != HttpURLConnection.HTTP_OK) {
            throw new IOException("HTTP " + responseCode + " ao baixar: " + fileUrl);
        }

        try (InputStream  in  = new BufferedInputStream(connection.getInputStream());
             OutputStream out = new BufferedOutputStream(new FileOutputStream(destFile))) {
            byte[] buffer = new byte[64 * 1024];
            int count;
            while ((count = in.read(buffer)) != -1) {
                out.write(buffer, 0, count);
            }
            out.flush();
        } finally {
            connection.disconnect();
        }

        android.util.Log.d("UpdateActivity", "Arquivo salvo: " + destFile.getAbsolutePath());
    }

    /**
     * Parseia o JSON do array "files" em uma lista de {@link UpdateFileEntry}.
     * Retorna lista vazia em caso de JSON inválido ou array vazio.
     */
    private List<UpdateFileEntry> parseFileEntries(String json) {
        List<UpdateFileEntry> list = new ArrayList<>();
        if (json == null || json.trim().equals("[]") || json.trim().isEmpty()) {
            return list;
        }
        try {
            JSONArray array = new JSONArray(json);
            for (int i = 0; i < array.length(); i++) {
                JSONObject obj  = array.getJSONObject(i);
                String     path = obj.optString("path", "").trim();
                String     url  = obj.optString("url",  "").trim();
                if (!path.isEmpty() && !url.isEmpty()) {
                    list.add(new UpdateFileEntry(path, url));
                }
            }
        } catch (Exception e) {
            android.util.Log.e("UpdateActivity", "Erro ao parsear array files: " + e.getMessage(), e);
        }
        return list;
    }

    public void afterUpdate(){
        showCompletionNotification();
        safeShowToast("Jogo atualizado com sucesso!");
        returnToMainActivityWithSuccess();
    }

    private void safeShowToast(String message) {
        if (isToastShown) return;
        isToastShown = true;

        mainHandler.post(() -> {
            try {
                Toast.makeText(UpdateActivity.this, message, Toast.LENGTH_SHORT).show();
                mainHandler.postDelayed(() -> isToastShown = false, 2000);
            } catch (Exception e) {
                isToastShown = false;
            }
        });
    }

    @Override
    protected void onPause() {
        super.onPause();
        // Vídeo de fundo não pausa — continua em loop sem interação do usuário.
        // Apenas a música pausa para não tocar em background.
        if (zipWeb != null) zipWeb.onPause();
        if (musica != null && musica.isPlaying()) { musica.pause(); tocando = false; atualizarBotoesMusica(); }
    }

    @Override
    protected void onResume() {
        super.onResume();
        // Retoma só a música; o vídeo já está rodando continuamente.
        if (zipWeb != null) zipWeb.onResume();
        if (tocando && musica != null && !musica.isPlaying()) musica.start();
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        zipDestruindo = true;
        if (zipWeb != null) { zipWeb.destroy(); zipWeb = null; }
        releaseMusic();
        if (isDownloadInProgress) {
            FileDownloader.getImpl().pauseAll();
        }
        if (notificationManager != null) {
            notificationManager.cancel(NOTIFICATION_ID);
        }
        if (mainHandler != null) {
            mainHandler.removeCallbacksAndMessages(null);
        }
        if (video != null) { video.release(); video = null; }
    }
}