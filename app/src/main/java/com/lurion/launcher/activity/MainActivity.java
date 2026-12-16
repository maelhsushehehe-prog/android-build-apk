package com.nexion.launcher.activity;

import android.Manifest;
import android.app.AlertDialog;
import android.os.Bundle;
import android.os.Environment;
import android.os.Build;
import android.content.pm.PackageManager;
import android.os.Handler;

import android.util.Log;
import android.widget.*;

import androidx.appcompat.widget.AppCompatButton;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.app.ActivityCompat;
import androidx.core.content.ContextCompat;
import androidx.core.content.FileProvider;

import android.content.Intent;
import android.net.Uri;

import android.view.View.OnClickListener;
import android.view.View;
import android.view.WindowManager;
import android.animation.ArgbEvaluator;
import android.animation.Keyframe;
import android.animation.ObjectAnimator;
import android.animation.PropertyValuesHolder;
import android.animation.ValueAnimator;
import android.view.LayoutInflater;
import android.view.animation.OvershootInterpolator;

import com.google.firebase.auth.FirebaseUser;
import com.nexion.launcher.data.PlayerAccountCloud;
import com.nexion.online.R;
import com.nexion.launcher.api.Api;
import com.nexion.launcher.other.Preferences;
import com.nexion.launcher.update.LauncherUpdateChecker;
import com.nexion.launcher.update.UpdateInfo;
import com.nexion.launcher.util.Util;

import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.regex.Pattern;

/**
 * Launcher "Realidade RP" (conversão do HTML). Duas telas: início e seleção de servidor.
 * O layout é um palco fixo de 2460x1080dp, escalado para caber na tela.
 */
public class MainActivity extends AppCompatActivity {

    // Login Google DESATIVADO (codigo mantido, nao apagado):
    // false = APK abre direto na MainActivity, card de conta Google some
    // e a GoogleLoginActivity nunca e aberta. Para reativar, voltar para
    // true e devolver o MAIN/LAUNCHER a GoogleLoginActivity no Manifest.
    private static final boolean GOOGLE_LOGIN_ENABLED = false;

    // Campo de nick removido da UI — nick é salvo pelo sistema RP via Preferences
    private String selectedServer = "179.198.105.167";
    private String serverPort = "7803";
    private static final int PERMISSION_REQUEST_CODE = 1000;
    private boolean permissionsGranted = false;
    private boolean isInitialLoad = true;
    private static final int LOADER_REQUEST_CODE = 1001;
    private static final int UPDATE_REQUEST_CODE = 1003;
    private static final int LAUNCHER_UPDATE_REQUEST_CODE = 1004;
    private static final int DIFFERENTIAL_UPDATE_REQUEST_CODE = 1005;
    private static boolean isToastShown = false;
    private boolean isClientLocked = false;
    private int lastServerPlayers = -1;
    private int lastServerMax = -1;
    private boolean lastServerQueryDone = false;
    private boolean isCheckingUpdate = false;
    // Estado do update verificado automaticamente ao abrir
    private boolean gameUpdateAvailable = false;
    private String pendingGameUpdateUrl = null;
    private String pendingGameUpdateVersion = null;
    private String pendingGameUpdateFiles = "[]";
    private String currentVersion = "1.0.0";
    private boolean isCheckingLauncherUpdate = false;
    private View launcherLoadingOverlay;
    private ProgressBar launcherLoadingProgress;
    private final android.os.Handler launcherLoadingHandler =
            new android.os.Handler(android.os.Looper.getMainLooper());
    private android.animation.ValueAnimator launcherLoadingProgressAnimator;
    private long launcherLoadingStartedAt;
    private boolean launcherLoadingFinishing;
    private boolean launcherUpdatePromptVisible;
    private boolean launcherUpdateDownloading;
    private boolean launcherInstallStarted;
    private UpdateInfo pendingLauncherUpdate;
    private Thread launcherUpdateThread;
    private File downloadedLauncherApk;
    private static final long MIN_LAUNCHER_LOADING_MILLIS = 4800L;
    private static final long LAUNCHER_DOWNLOAD_UI_INTERVAL_MILLIS = 150L;

    // --- Palco fixo (2460x1080dp) ---
    private static final int STAGE_W = 2460;
    private static final int STAGE_H = 1080;
    private static final int MAX_PLAYERS = 1000;

    private static final int OVERLAY_HOME = 0x85000000;     // rgba(0,0,0,.52)
    private static final int OVERLAY_SERVERS = 0xF0040406;  // rgba(4,4,6,.94)

    private static final String KEY_CURRENT = "current";
    private static final String KEY_IN_SERVERS = "in_servers";

    // Views do palco (tela do ZIP: palco fixo 2460x1080dp escalado para caber na tela)
    private static final ServerInfo[] SERVERS = {
            new ServerInfo("Realidade RP - #1", "Aberto", 1000, false),
            new ServerInfo("Desenvolvimento - #2", "Aberto", 946, false),
            new ServerInfo("Desenvolvimento - #3", "Aberto", 885, false),
            new ServerInfo("Desenvolvimento - #4", "Aberto", 914, false),
            new ServerInfo("Desenvolvimento - #5", "Whitelist", 0, true),
            new ServerInfo("Desenvolvimento - #6", "Aberto", 487, false),
    };

    /** Posição (x, y) de cada cartão na tela de servidores (igual ao ZIP). */
    private static final int[][] POS = {
            {176, 256}, {892, 256}, {1607, 256},
            {176, 520}, {892, 520}, {1607, 520},
    };

    private final Handler handler = new Handler(android.os.Looper.getMainLooper());
    private final List<View> cards = new ArrayList<>();

    private int current = 0;
    private boolean inServers = false;
    private int overlayColor = OVERLAY_HOME;

    private View root;
    private View stage;
    private View overlay;
    private View home;
    private View serversScreen;
    private FrameLayout grid;
    private TextView curName;
    private TextView curCount;
    private View curBar;
    private TextView playText;
    private View toast;
    private TextView toastName;
    private ObjectAnimator toastSlide;
    private View btnDiscord;
    private View btnInstagram;
    private View btnYoutube;

    private final Runnable hideToast = new Runnable() {
        @Override
        public void run() {
            toast.animate().cancel();
            toast.animate().alpha(0f).setDuration(300).start();
            slideToast(-dp(220), null);
        }
    };

    private final Runnable resetPlayText = new Runnable() {
        @Override
        public void run() {
            if (playText != null) playText.setText(R.string.play_now);
        }
    };

    /** Dados de um servidor exibido no launcher (mesmo modelo do ZIP). */
    private static final class ServerInfo {
        final String name;
        final String status;
        final int count;
        final boolean whitelist;

        ServerInfo(String name, String status, int count, boolean whitelist) {
            this.name = name;
            this.status = status;
            this.count = count;
            this.whitelist = whitelist;
        }

        /** Mesmo comportamento do fmt() do HTML: 1000 vira "1.000". */
        String countLabel() {
            return count == 1000 ? "1.000" : String.valueOf(count);
        }
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            android.view.WindowManager.LayoutParams lp = getWindow().getAttributes();
            lp.layoutInDisplayCutoutMode =
                    android.view.WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
            getWindow().setAttributes(lp);
        }

        setContentView(R.layout.activity_main);
        bindViews();

        if (savedInstanceState != null) {
            current = savedInstanceState.getInt(KEY_CURRENT, 0);
            inServers = savedInstanceState.getBoolean(KEY_IN_SERVERS, false);
        }

        buildServerGrid();
        bindActions();
        paintCurrent();
        showScreen(inServers, false);

        root.addOnLayoutChangeListener(new View.OnLayoutChangeListener() {
            @Override
            public void onLayoutChange(View v, int l, int t, int r, int b,
                                       int ol, int ot, int or, int ob) {
                fitStage();
            }
        });
        root.post(new Runnable() {
            @Override
            public void run() {
                fitStage();
            }
        });
        hideSystemBars();

        launcherLoadingOverlay = findViewById(R.id.launcher_loading_overlay);
        if (launcherLoadingOverlay != null) {
            launcherLoadingOverlay.setVisibility(View.GONE);
        }
        launcherLoadingProgress = findViewById(R.id.launcher_loading_progress);

        startLauncherLoadingScreen();
        checkClientLockStatus();
    }

    @Override
    protected void onSaveInstanceState(Bundle outState) {
        super.onSaveInstanceState(outState);
        outState.putInt(KEY_CURRENT, current);
        outState.putBoolean(KEY_IN_SERVERS, inServers);
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) {
            hideSystemBars();
            fitStage();
        }
    }

    /** Escala o palco 2460x1080dp para caber na tela (equivale ao fit() do HTML). */
    private void fitStage() {
        float density = getResources().getDisplayMetrics().density;
        float scale = Math.min(
                root.getWidth() / (STAGE_W * density),
                root.getHeight() / (STAGE_H * density));
        if (scale <= 0f || Float.isInfinite(scale) || Float.isNaN(scale)) {
            return;
        }
        stage.setScaleX(scale);
        stage.setScaleY(scale);
    }

    /** Tela cheia imersiva (equivale ao requestFullscreen() do HTML). */
    @SuppressWarnings("deprecation")
    private void hideSystemBars() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            getWindow().setDecorFitsSystemWindows(false);
            android.view.WindowInsetsController controller = getWindow().getInsetsController();
            if (controller != null) {
                controller.hide(android.view.WindowInsets.Type.systemBars());
                controller.setSystemBarsBehavior(
                        android.view.WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
            }
        } else {
            getWindow().getDecorView().setSystemUiVisibility(
                    View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                            | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                            | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                            | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                            | View.SYSTEM_UI_FLAG_FULLSCREEN
                            | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY);
        }
    }

    // ─── Loading overlay (compatibilidade) ──────────────────────────────────

    private void startLauncherLoadingScreen() {
        // Tela de carregamento antiga removida: overlay invisível, sem bloquear a home
        if (launcherLoadingOverlay != null) {
            launcherLoadingOverlay.setVisibility(View.GONE);
        }
    }

    private void setLauncherLoadingProgress(int progress) {
        if (launcherLoadingProgress == null)
            return;
        int target = Math.max(0, Math.min(100, progress));
        if (launcherLoadingProgressAnimator != null)
            launcherLoadingProgressAnimator.cancel();
        launcherLoadingProgressAnimator = android.animation.ValueAnimator.ofInt(
                launcherLoadingProgress.getProgress(), target);
        launcherLoadingProgressAnimator.setDuration(650L);
        launcherLoadingProgressAnimator.setInterpolator(new android.view.animation.DecelerateInterpolator());
        launcherLoadingProgressAnimator.addUpdateListener(animation ->
                launcherLoadingProgress.setProgress((Integer) animation.getAnimatedValue()));
        launcherLoadingProgressAnimator.start();
    }

    private void finishLauncherLoadingScreen() {
        // Overlay removido — mostra a home diretamente
        showLauncherHome();
    }

    private void checkClientLockStatus() {
        new Thread(() -> {
            try {
                String jsonString = downloadLockData();
                if (jsonString != null) {
                    JSONObject lockData = new JSONObject(jsonString);
                    isClientLocked = lockData.getBoolean("locked");

                    runOnUiThread(() -> {
                        setLauncherLoadingProgress(38);
                        if (isClientLocked) {
                            Intent lockIntent = new Intent(MainActivity.this, ClientActivity.class);
                            startActivity(lockIntent);
                            finish();
                        } else {
                            initializeMainActivity();
                        }
                    });
                } else {
                    runOnUiThread(() -> {
                        setLauncherLoadingProgress(38);
                        initializeMainActivity();
                    });
                }
            } catch (Exception e) {
                runOnUiThread(() -> {
                    setLauncherLoadingProgress(38);
                    initializeMainActivity();
                });
            }
        }).start();
    }

    private String downloadLockData() {
        try {
            java.net.URL url = new java.net.URL(Api.CLIENT_LOCK_URL);
            java.net.HttpURLConnection connection = (java.net.HttpURLConnection) url.openConnection();
            connection.setRequestMethod("GET");
            connection.setConnectTimeout(5000);
            connection.setReadTimeout(5000);

            InputStream inputStream = connection.getInputStream();
            java.util.Scanner scanner = new java.util.Scanner(inputStream, StandardCharsets.UTF_8.name());
            scanner.useDelimiter("\\A");
            String result = scanner.hasNext() ? scanner.next() : "";
            scanner.close();
            return result;

        } catch (Exception e) {
            return null;
        }
    }

    private void initializeMainActivity() {
        setLauncherLoadingProgress(52);
        getWindow().setFlags(
                android.view.WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
                android.view.WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED
        );

        loadCurrentVersion();
        createNecessaryDirectories();
        loadServerFromIni();
        replaceTestServerWithMoscow();
        checkAndRequestPermissions();
        loadServerSelection();
        refreshHomeServerCard();
        setLauncherLoadingProgress(82);

        LoadNick();
        setLauncherLoadingProgress(88);
        checkLauncherUpdate();
        checkGameUpdateOnOpen();
    }

    private void showLauncherHome() {
        // A home já está visível; o overlay de loading (se houver) some
        if (launcherLoadingOverlay != null) {
            launcherLoadingOverlay.setVisibility(View.GONE);
        }
    }

    private void checkLauncherUpdate() {
        if (isCheckingLauncherUpdate) return;
        isCheckingLauncherUpdate = true;

        LauncherUpdateChecker.checkForUpdate(this, new LauncherUpdateChecker.UpdateCheckListener() {
            @Override
            public void onUpdateAvailable(UpdateInfo updateInfo) {
                isCheckingLauncherUpdate = false;
                runOnUiThread(() -> {
                    pendingLauncherUpdate = updateInfo;
                    launcherUpdatePromptVisible = true;
                    setLauncherLoadingProgress(96);
                    setLauncherLoadingText(
                            "Atualização disponível",
                            "Nova versão: " + updateInfo.getVersion());
                    showLauncherUpdateDialog(updateInfo);
                });
            }

            @Override
            public void onNoUpdateAvailable() {
                isCheckingLauncherUpdate = false;
                runOnUiThread(() -> {
                    launcherUpdatePromptVisible = false;
                    pendingLauncherUpdate = null;
                    setLauncherLoadingProgress(100);
                    restoreLauncherLoadingText();
                    finishLauncherLoadingScreen();
                });
            }

            @Override
            public void onError(String errorMessage) {
                isCheckingLauncherUpdate = false;
                runOnUiThread(() -> {
                    launcherUpdatePromptVisible = false;
                    pendingLauncherUpdate = null;
                    setLauncherLoadingProgress(100);
                    restoreLauncherLoadingText();
                    finishLauncherLoadingScreen();
                });
            }
        });
    }

    /**
     * Verifica automaticamente ao abrir o APK se há update do jogo disponível.
     * Atualiza o botão para ATUALIZAR ou JOGAR sem o usuário precisar clicar.
     */
    private void checkGameUpdateOnOpen() {
        if (!IsGameInstalled()) {
            // Jogo não instalado — botão já está ATUALIZAR, não precisa verificar update
            return;
        }
        new Thread(() -> {
            try {
                java.net.URL url = new java.net.URL(Api.UPDATE_JSON);
                java.net.HttpURLConnection connection = (java.net.HttpURLConnection) url.openConnection();
                connection.setRequestMethod("GET");
                connection.setConnectTimeout(5000);
                connection.setReadTimeout(5000);

                java.io.InputStream inputStream = connection.getInputStream();
                java.util.Scanner scanner = new java.util.Scanner(inputStream, java.nio.charset.StandardCharsets.UTF_8.name());
                scanner.useDelimiter("\\A");
                String result = scanner.hasNext() ? scanner.next() : "";
                scanner.close();

                org.json.JSONObject jsonObject = new org.json.JSONObject(result);
                boolean updateAvailable = jsonObject.getBoolean("update");
                String updateUrl = jsonObject.getString("update_url");
                String newVersion = jsonObject.getString("version");
                // Lê o array "files" para download individual
                String filesJson = jsonObject.has("files")
                        ? jsonObject.getJSONArray("files").toString()
                        : "[]";

                runOnUiThread(() -> {
                    if (updateAvailable && !currentVersion.equals(newVersion)) {
                        // Atualização disponível — salva o estado e muda o botão
                        gameUpdateAvailable = true;
                        pendingGameUpdateUrl = updateUrl;
                        pendingGameUpdateVersion = newVersion;
                        pendingGameUpdateFiles = filesJson;
                        // Muda o botão para ATUALIZAR
                        if (playText != null) playText.setText("ATUALIZAR");
                    } else {
                        // Sem atualização — garante que o botão mostra JOGAR
                        gameUpdateAvailable = false;
                        pendingGameUpdateUrl = null;
                        pendingGameUpdateVersion = null;
                        pendingGameUpdateFiles = "[]";
                        if (playText != null) playText.setText(getString(R.string.play_now));
                    }
                });

            } catch (Exception e) {
                // Sem internet ou erro — mantém o estado atual sem alterar o botão
                runOnUiThread(() -> {
                    gameUpdateAvailable = false;
                    if (playText != null) playText.setText(getString(R.string.play_now));
                });
            }
        }, "GameUpdateCheck").start();
    }

    private void showLauncherUpdateDialog(UpdateInfo updateInfo) {
        AlertDialog.Builder builder = new AlertDialog.Builder(this);
        builder.setTitle("Atualização do launcher disponível")
                .setMessage("Uma nova versão do launcher está disponível: " + updateInfo.getVersion() +
                        "\nAtualize para receber novos recursos e correções.")
                .setPositiveButton("Atualizar", (dialog, which) -> {
                    startLauncherUpdateActivity(updateInfo);
                })
                .setNegativeButton("Mais tarde", (dialog, which) -> {
                    launcherUpdatePromptVisible = false;
                    pendingLauncherUpdate = null;
                    restoreLauncherLoadingText();
                    finishLauncherLoadingScreen();
                })
                .setCancelable(false)
                .show();
    }

    private void startLauncherUpdateActivity(UpdateInfo updateInfo) {
        if (updateInfo == null || updateInfo.getUpdateUrl() == null ||
                updateInfo.getUpdateUrl().trim().isEmpty()) {
            launcherUpdatePromptVisible = false;
            safeShowToast("URL da atualização não configurada");
            restoreLauncherLoadingText();
            finishLauncherLoadingScreen();
            return;
        }

        launcherUpdatePromptVisible = false;
        launcherUpdateDownloading = true;
        pendingLauncherUpdate = updateInfo;
        setLauncherLoadingProgressDirect(0);
        setLauncherLoadingText("Baixando atualização... 0%", "0 B / tamanho desconhecido");

        File updateDirectory = new File(getFilesDir(), "launcher_updates");
        if (!updateDirectory.exists() && !updateDirectory.mkdirs()) {
            onLauncherDownloadFailed("Não foi possível preparar o armazenamento da atualização");
            return;
        }

        String safeVersion = updateInfo.getVersion() == null ? "latest" :
                updateInfo.getVersion().replaceAll("[^A-Za-z0-9_.-]", "_");
        downloadedLauncherApk = new File(updateDirectory, "launcher_" + safeVersion + ".apk");
        if (downloadedLauncherApk.exists() && !downloadedLauncherApk.delete()) {
            onLauncherDownloadFailed("Não foi possível substituir o APK antigo");
            return;
        }

        final File targetApk = downloadedLauncherApk;
        launcherUpdateThread = new Thread(() -> downloadLauncherApk(updateInfo.getUpdateUrl(), targetApk),
                "NexionLauncherUpdate");
        launcherUpdateThread.start();
    }

    private void downloadLauncherApk(String updateUrl, File targetApk) {
        java.net.HttpURLConnection connection = null;
        long downloadedBytes = 0L;
        long totalBytes = -1L;
        long lastUiUpdate = 0L;

        try {
            java.net.URL url = new java.net.URL(updateUrl);
            connection = (java.net.HttpURLConnection) url.openConnection();
            connection.setRequestMethod("GET");
            connection.setConnectTimeout(15000);
            connection.setReadTimeout(30000);
            connection.setInstanceFollowRedirects(true);
            connection.setRequestProperty("User-Agent", "Nexion-Online-Launcher");

            int responseCode = connection.getResponseCode();
            if (responseCode < 200 || responseCode >= 300) {
                throw new IOException("HTTP " + responseCode);
            }

            totalBytes = connection.getContentLengthLong();
            try (InputStream input = connection.getInputStream();
                 FileOutputStream output = new FileOutputStream(targetApk)) {
                byte[] buffer = new byte[64 * 1024];
                int count;
                while ((count = input.read(buffer)) != -1) {
                    output.write(buffer, 0, count);
                    downloadedBytes += count;

                    long now = android.os.SystemClock.uptimeMillis();
                    if (now - lastUiUpdate >= LAUNCHER_DOWNLOAD_UI_INTERVAL_MILLIS) {
                        lastUiUpdate = now;
                        int progress = totalBytes > 0
                                ? (int) Math.min(99L, downloadedBytes * 100L / totalBytes)
                                : 0;
                        long currentDownloaded = downloadedBytes;
                        long currentTotal = totalBytes;
                        runOnUiThread(() -> updateLauncherDownloadStatus(
                                progress, currentDownloaded, currentTotal));
                    }
                }
                output.flush();
            }

            final long completedBytes = downloadedBytes;
            final long completedTotal = totalBytes;
            runOnUiThread(() -> onLauncherDownloadCompleted(targetApk, completedBytes, completedTotal));
        } catch (Exception e) {
            try {
                if (targetApk.exists())
                    targetApk.delete();
            } catch (Exception ignored) {
            }
            String detail = e.getMessage() == null ? "erro desconhecido" : e.getMessage();
            runOnUiThread(() -> onLauncherDownloadFailed(detail));
        } finally {
            if (connection != null)
                connection.disconnect();
        }
    }

    private void updateLauncherDownloadStatus(int progress, long downloadedBytes, long totalBytes) {
        if (!launcherUpdateDownloading)
            return;
        String percent = totalBytes > 0 ? progress + "%" : "...";
        String total = totalBytes > 0 ? Util.bytesIntoHumanReadable(totalBytes) : "tamanho desconhecido";
        setLauncherLoadingProgressDirect(progress);
        setLauncherLoadingText(
                "Baixando atualização... " + percent,
                formatLauncherBytes(downloadedBytes) + " / " + total);
    }

    private void onLauncherDownloadCompleted(File apkFile, long downloadedBytes, long totalBytes) {
        if (!launcherUpdateDownloading)
            return;
        launcherUpdateDownloading = false;
        launcherInstallStarted = true;
        setLauncherLoadingProgressDirect(100);
        long displayTotal = totalBytes > 0 ? totalBytes : downloadedBytes;
        setLauncherLoadingText(
                "Download concluído",
                formatLauncherBytes(downloadedBytes) + " / " +
                        formatLauncherBytes(displayTotal));
        launchLauncherApkInstaller(apkFile);
    }

    private void onLauncherDownloadFailed(String detail) {
        launcherUpdateDownloading = false;
        launcherInstallStarted = false;
        launcherUpdatePromptVisible = false;
        setLauncherLoadingText("Falha no download", "Tente novamente mais tarde");
        safeShowToast("Não foi possível baixar a atualização: " + detail);
        restoreLauncherLoadingText();
        finishLauncherLoadingScreen();
    }

    private void launchLauncherApkInstaller(File apkFile) {
        if (apkFile == null || !apkFile.exists()) {
            onLauncherDownloadFailed("Arquivo APK não encontrado");
            return;
        }

        try {
            Intent installIntent = new Intent(Intent.ACTION_VIEW);
            Uri apkUri;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                apkUri = FileProvider.getUriForFile(this, getPackageName() + ".provider", apkFile);
            } else {
                apkUri = Uri.fromFile(apkFile);
            }
            installIntent.setDataAndType(apkUri, "application/vnd.android.package-archive");
            installIntent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION |
                    Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
            launcherInstallStarted = true;
            startActivityForResult(installIntent, LAUNCHER_UPDATE_REQUEST_CODE);
        } catch (Exception e) {
            launcherInstallStarted = false;
            onLauncherDownloadFailed("não foi possível abrir a instalação");
        }
    }

    private String formatLauncherBytes(long bytes) {
        return bytes <= 0 ? "0 B" : Util.bytesIntoHumanReadable(bytes);
    }

    private void setLauncherLoadingText(String title, String info) {
        TextView titleView = findViewById(R.id.launcher_loading_title);
        TextView infoView = findViewById(R.id.launcher_loading_terms);
        if (titleView != null)
            titleView.setText(title);
        if (infoView != null) {
            infoView.setText(info);
            infoView.setTextSize(9f);
            infoView.setVisibility(View.VISIBLE);
        }
    }

    private void restoreLauncherLoadingText() {
        TextView titleView = findViewById(R.id.launcher_loading_title);
        TextView infoView = findViewById(R.id.launcher_loading_terms);
        if (titleView != null)
            titleView.setText("Carregando o jogo");
        if (infoView != null) {
            infoView.setText("Eu já li e concordo com os Termos e Política de Privacidade");
            infoView.setTextSize(6f);
            infoView.setVisibility(View.VISIBLE);
        }
    }

    private void setLauncherLoadingProgressDirect(int progress) {
        if (launcherLoadingProgress == null)
            return;
        if (launcherLoadingProgressAnimator != null)
            launcherLoadingProgressAnimator.cancel();
        launcherLoadingProgress.setProgress(Math.max(0, Math.min(100, progress)));
    }

    private void loadCurrentVersion() {
        try {
            File versionFile = new File(Api.VERSION_FILE);
            if (versionFile.exists()) {
                Scanner scanner = new Scanner(versionFile);
                if (scanner.hasNextLine()) {
                    currentVersion = scanner.nextLine().trim();
                }
                scanner.close();
            } else {
                createVersionFile();
            }
        } catch (Exception e) {
            currentVersion = "1.0.0";
            createVersionFile();
        }
    }

    private void createVersionFile() {
        try {
            File versionFile = new File(Api.VERSION_FILE);
            if (!versionFile.getParentFile().exists()) {
                versionFile.getParentFile().mkdirs();
            }
            java.io.FileWriter writer = new java.io.FileWriter(versionFile);
            writer.write(currentVersion);
            writer.close();
        } catch (Exception e) {
            e.printStackTrace();
        }
    }

    private void checkAndRequestPermissions() {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO)
                != PackageManager.PERMISSION_GRANTED) {
            ActivityCompat.requestPermissions(this,
                    new String[]{Manifest.permission.RECORD_AUDIO},
                    PERMISSION_REQUEST_CODE);
            return;
        }

        permissionsGranted = true;
        initializeApp();
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == PERMISSION_REQUEST_CODE) {
            boolean allGranted = true;
            for (int result : grantResults) {
                if (result != PackageManager.PERMISSION_GRANTED) {
                    allGranted = false;
                    break;
                }
            }

            permissionsGranted = allGranted;

            if (!allGranted) {
                safeShowToast("Разрешение на микрофон не предоставлено. Голосовой чат будет недоступен.");
            }
            initializeApp();
        }
    }

    private void initializeApp() {
        isInitialLoad = false;
    }

    // ───bindViews/bindActions e telas doZIP (home/servidores) ───────────────

    private void bindViews() {
        root = findViewById(R.id.root);
        stage = findViewById(R.id.stage);
        overlay = findViewById(R.id.overlay);
        home = findViewById(R.id.home);
        serversScreen = findViewById(R.id.servers);
        grid = findViewById(R.id.grid);
        curName = findViewById(R.id.cur_name);
        curCount = findViewById(R.id.cur_count);
        curBar = findViewById(R.id.cur_bar);
        playText = findViewById(R.id.play_text);
        toast = findViewById(R.id.toast);
        toastName = findViewById(R.id.toast_name);
        btnDiscord = findViewById(R.id.btn_discord);
        btnInstagram = findViewById(R.id.btn_instagram);
        btnYoutube = findViewById(R.id.btn_youtube);
    }

    private void bindActions() {
        View cur = findViewById(R.id.cur);
        if (cur != null) {
            cur.setOnClickListener(v -> showScreen(true, true));
        }
        View back = findViewById(R.id.back);
        if (back != null) {
            back.setOnClickListener(v -> showScreen(false, true));
        }
        View play = findViewById(R.id.play);
        if (play != null) {
            play.setOnClickListener(v -> onClickPlay());
        }
        if (btnDiscord != null) {
            btnDiscord.setOnClickListener(v -> openSocialLink(Api.DISCORD_URL));
        }
        if (btnInstagram != null) {
            btnInstagram.setOnClickListener(v -> openSocialLink(Api.INSTAGRAM_URL));
        }
        if (btnYoutube != null) {
            btnYoutube.setOnClickListener(v -> openSocialLink(Api.YOUTUBE_URL));
        }
    }

    private void buildServerGrid() {
        if (grid == null) return;
        cards.clear();
        LayoutInflater inflater = LayoutInflater.from(this);
        for (int i = 0; i < SERVERS.length; i++) {
            final int index = i;
            View card = inflater.inflate(R.layout.item_server, grid, false);
            FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(dp(676), dp(225));
            lp.leftMargin = dp(POS[i][0]);
            lp.topMargin = dp(POS[i][1]);
            card.setLayoutParams(lp);

            TextView name = card.findViewById(R.id.server_name);
            TextView status = card.findViewById(R.id.server_status);
            TextView count = card.findViewById(R.id.server_count);
            View bar = card.findViewById(R.id.server_bar);
            View lock = card.findViewById(R.id.server_lock);

            name.setText(SERVERS[i].name);
            status.setText(SERVERS[i].status);
            count.setText(SERVERS[i].countLabel());
            if (lock != null) {
                lock.setVisibility(SERVERS[i].whitelist ? View.VISIBLE : View.GONE);
            }
            applyBar(bar, 612, SERVERS[i].count);

            card.setOnClickListener(v -> onServerTapped(index));
            grid.addView(card);
            cards.add(card);
        }
    }

    private void onServerTapped(int index) {
        if (SERVERS[index].whitelist) {
            shake(cards.get(index));
            return;
        }
        current = index;
        paintCurrent();
        showScreen(false, true);
        showToast();
        // Servidor real configurado em serv.ini continua sendo o destino do JOGAR
        saveServerSelection();
        if (index == 0) {
            refreshHomeServerCard();
        }
    }

    private void paintCurrent() {
        if (curName == null || curCount == null || curBar == null) return;
        ServerInfo v = SERVERS[current];
        curName.setText(v.name);
        curCount.setText(v.countLabel());
        applyBar(curBar, 526, v.count);
        for (int i = 0; i < cards.size(); i++) {
            cards.get(i).setActivated(i == current);
        }
    }

    /** Barra de lotação: verde abaixo de 600 jogadores, vermelha a partir daí. */
    private void applyBar(View fill, int trackWidthDp, int count) {
        if (fill == null) return;
        android.view.ViewGroup.LayoutParams lp = fill.getLayoutParams();
        if (lp == null) return;
        lp.width = Math.round(dp(trackWidthDp) * (count / (float) MAX_PLAYERS));
        fill.setLayoutParams(lp);
        fill.setBackgroundResource(count < 600 ? R.drawable.bar_fill_green : R.drawable.bar_fill_red);
    }

    private void showScreen(boolean servers, boolean animate) {
        inServers = servers;
        if (home != null) home.setVisibility(servers ? View.GONE : View.VISIBLE);
        if (serversScreen != null) serversScreen.setVisibility(servers ? View.VISIBLE : View.GONE);

        final int target = servers ? OVERLAY_SERVERS : OVERLAY_HOME;
        if (!animate) {
            overlayColor = target;
            if (overlay != null) overlay.setBackgroundColor(target);
            return;
        }
        ValueAnimator animator = ValueAnimator.ofObject(new ArgbEvaluator(), overlayColor, target);
        animator.setDuration(300);
        animator.addUpdateListener(new ValueAnimator.AnimatorUpdateListener() {
            @Override
            public void onAnimationUpdate(ValueAnimator a) {
                overlayColor = (Integer) a.getAnimatedValue();
                if (overlay != null) overlay.setBackgroundColor(overlayColor);
            }
        });
        animator.start();
    }

    private void showToast() {
        if (toast == null || toastName == null) return;
        handler.removeCallbacks(hideToast);
        toastName.setText(SERVERS[current].name);
        toast.animate().cancel();
        toast.animate().alpha(1f).setDuration(300).start();
        slideToast(0f, new OvershootInterpolator(1.0f));
        handler.postDelayed(hideToast, 3200);
    }

    private void slideToast(float toY, OvershootInterpolator overshoot) {
        if (toast == null) return;
        if (toastSlide != null) {
            toastSlide.cancel();
        }
        toastSlide = ObjectAnimator.ofFloat(toast, View.TRANSLATION_Y, toast.getTranslationY(), toY);
        toastSlide.setDuration(500);
        if (overshoot != null) {
            toastSlide.setInterpolator(overshoot);
        }
        toastSlide.start();
    }

    private void shake(View v) {
        if (v == null) return;
        float d = dp(8);
        PropertyValuesHolder holder = PropertyValuesHolder.ofKeyframe(
                View.TRANSLATION_X,
                Keyframe.ofFloat(0f, 0f),
                Keyframe.ofFloat(0.25f, -d),
                Keyframe.ofFloat(0.75f, d),
                Keyframe.ofFloat(1f, 0f));
        ObjectAnimator.ofPropertyValuesHolder(v, holder).setDuration(350).start();
    }

    /** Consulta o servidor real (serv.ini) e atualiza card atual + cartão #1 da grade. */
    private void refreshHomeServerCard() {
        queryServerStatusAsync(selectedServer + ":" + (serverPort == null || serverPort.isEmpty() ? "7803" : serverPort));
    }

    /**
     * Consulta jogadores do servidor via query UDP do SA-MP ('i').
     * Best-effort: se o servidor nao responder, mantem os valores exibidos.
     */
    private void queryServerStatusAsync(String endpoint) {
        final String host = selectedServer;
        final String portStr = (serverPort == null || serverPort.isEmpty()) ? "7803" : serverPort;
        new Thread(() -> {
            int players = -1;
            int max = -1;
            java.net.DatagramSocket socket = null;
            try {
                int port = Integer.parseInt(portStr);
                java.net.InetAddress address = java.net.InetAddress.getByName(host);
                byte[] send = new byte[11];
                send[0] = 'S'; send[1] = 'A'; send[2] = 'M'; send[3] = 'P';
                byte[] ipBytes = address.getAddress();
                if (ipBytes.length == 4) {
                    System.arraycopy(ipBytes, 0, send, 4, 4);
                }
                send[8] = (byte) (port & 0xFF);
                send[9] = (byte) ((port >> 8) & 0xFF);
                send[10] = 'i';
                socket = new java.net.DatagramSocket();
                socket.setSoTimeout(2500);
                socket.connect(address, port);
                socket.send(new java.net.DatagramPacket(send, send.length, address, port));
                byte[] recv = new byte[1024];
                java.net.DatagramPacket packet = new java.net.DatagramPacket(recv, recv.length);
                socket.receive(packet);
                byte[] d = packet.getData();
                int len = packet.getLength();
                if (len >= 13 && d[0] == 'S' && d[1] == 'A' && d[2] == 'M' && d[3] == 'P' && d[10] == 'i') {
                    int motdLen = (d[11] & 0xFF) | ((d[12] & 0xFF) << 8);
                    int off = 13 + motdLen;
                    if (len >= off + 10) {
                        int p = (d[off] & 0xFF) | ((d[off + 1] & 0xFF) << 8)
                                | ((d[off + 2] & 0xFF) << 16) | ((d[off + 3] & 0xFF) << 24);
                        int m = (d[off + 4] & 0xFF) | ((d[off + 5] & 0xFF) << 8)
                                | ((d[off + 6] & 0xFF) << 16) | ((d[off + 7] & 0xFF) << 24);
                        if (p >= 0 && p <= 100000 && m > 0 && m <= 100000 && p <= m) {
                            players = p;
                            max = m;
                        }
                    }
                }
            } catch (Exception ignored) {
                // Servidor nao respondeu a query: mantem o que esta na tela.
            } finally {
                if (socket != null) socket.close();
            }
            final int fPlayers = players;
            final int fMax = max;
            runOnUiThread(() -> {
                lastServerPlayers = fPlayers;
                lastServerMax = fMax;
                lastServerQueryDone = true;
                if (fPlayers < 0) return;
                if (curCount != null) curCount.setText(String.valueOf(fPlayers));
                applyBar(curBar, 526, fPlayers);
                if (!cards.isEmpty()) {
                    View first = cards.get(0);
                    TextView c = first.findViewById(R.id.server_count);
                    if (c != null) c.setText(String.valueOf(fPlayers));
                    applyBar(first.findViewById(R.id.server_bar), 612, fPlayers);
                }
            });
        }, "RpServerQuery").start();
    }

    private void openSocialLink(String url) {
        try {
            Intent intent = new Intent(Intent.ACTION_VIEW, Uri.parse(url));
            startActivity(intent);
        } catch (Exception e) {
            safeShowToast("Не удалось открыть ссылку");
        }
    }

    private void createNecessaryDirectories() {
        File gameDir = new File(Api.GAME_CACHE_PATH);
        if (!gameDir.exists()) {
            gameDir.mkdirs();
        }

        File sampDir = new File(Api.GAME_CACHE_PATH, "SAMP");
        if (!sampDir.exists()) {
            sampDir.mkdirs();
        }

        File texdbDir = new File(Api.GAME_TEXDB_PATH);
        if (!texdbDir.exists()) {
            texdbDir.mkdirs();
        }

        File filesDir = new File(Api.GAME_INSTALL_PATH);
        if (!filesDir.exists()) {
            filesDir.mkdirs();
        }

        File settingsFile = new File(sampDir, "settings.ini");
        if (!settingsFile.exists()) {
            try {
                writeIniValue(settingsFile, "client", "name", "");
                writeIniValue(settingsFile, "client", "server", "ТЕСТ");
            } catch (Exception e) {
                e.printStackTrace();
            }
        }

        File serverIniFile = new File(sampDir, "serv.ini");
        if (!serverIniFile.exists()) {
            try {
                writeIniValue(serverIniFile, "server", "name", "179.198.105.167");
                writeIniValue(serverIniFile, "server", "port", "7803");
            } catch (Exception e) {
                e.printStackTrace();
            }
        }
    }

    private void loadServerFromIni() {
        try {
            File serverIniFile = new File(Api.GAME_CACHE_PATH, "SAMP/serv.ini");
            if (serverIniFile.exists()) {
                String serverName = readIniValue(serverIniFile, "server", "name");
                String serverPortFromIni = readIniValue(serverIniFile, "server", "port");

                if (serverName != null && !serverName.isEmpty()) {
                    selectedServer = serverName;
                }
                if (serverPortFromIni != null && !serverPortFromIni.isEmpty()) {
                    serverPort = serverPortFromIni;
                }
            }

        } catch (Exception e) {
            selectedServer = "179.198.105.167";
            serverPort = "7803";
        }
    }

    private void loadServerSelection() {
        try {
            File serverIniFile = new File(Api.GAME_CACHE_PATH, "SAMP/serv.ini");
            if (serverIniFile.exists()) {
                String serverName = readIniValue(serverIniFile, "server", "name");
                String serverPortFromIni = readIniValue(serverIniFile, "server", "port");

                if (serverName != null && !serverName.isEmpty()) {
                    selectedServer = serverName;
                }
                if (serverPortFromIni != null && !serverPortFromIni.isEmpty()) {
                    serverPort = serverPortFromIni;
                }
            }

            File settingsFile = new File(Api.GAME_CACHE_PATH, "SAMP/settings.ini");
            if (settingsFile.exists()) {
                String savedServer = readIniValue(settingsFile, "client", "server");
                if (savedServer != null && !savedServer.isEmpty() && selectedServer == null) {
                    selectedServer = savedServer;
                }
            }

        } catch (Exception e) {
            selectedServer = "179.198.105.167";
            serverPort = "7803";
        }
    }

    private void replaceTestServerWithMoscow() {
        try {
            File settingsFile = new File(Api.GAME_CACHE_PATH, "SAMP/settings.ini");
            if (settingsFile.exists()) {
                String savedServer = readIniValue(settingsFile, "client", "server");
                if (savedServer == null || savedServer.isEmpty() || savedServer.equals("ТЕСТ") || savedServer.equals("190.102.40.7")) {
                    writeIniValue(settingsFile, "client", "server", "179.198.105.167");
                    writeIniValue(settingsFile, "client", "host",   "179.198.105.167");
                    writeIniValue(settingsFile, "client", "port",   "7803");
                    selectedServer = "179.198.105.167";
                    serverPort     = "7803";
                }
            }

            File serverIniFile = new File(Api.GAME_CACHE_PATH, "SAMP/serv.ini");
            if (serverIniFile.exists()) {
                String serverName = readIniValue(serverIniFile, "server", "name");
                if (serverName == null || serverName.isEmpty() || serverName.equals("ТЕСТ") || serverName.equals("190.102.40.7")) {
                    writeIniValue(serverIniFile, "server", "name", "179.198.105.167");
                    writeIniValue(serverIniFile, "server", "port", "7803");
                    selectedServer = "179.198.105.167";
                    serverPort     = "7803";
                }
            }

            if (selectedServer == null || selectedServer.isEmpty() || selectedServer.equals("ТЕСТ") || selectedServer.equals("190.102.40.7")) {
                selectedServer = "179.198.105.167";
                serverPort     = "7803";
            }

        } catch (Exception e) {
            e.printStackTrace();
        }
    }

    private void saveServerSelection() {
        try {
            File settingsDir = new File(Api.GAME_CACHE_PATH, "SAMP");
            if (!settingsDir.exists()) {
                settingsDir.mkdirs();
            }

            File f = new File(settingsDir, "settings.ini");
            writeIniValue(f, "client", "server", selectedServer);
            // Campos lidos diretamente pelo C++ (settings.cpp)
            writeIniValue(f, "client", "host", selectedServer);
            writeIniValue(f, "client", "port", serverPort);
        } catch (Exception e) {
            safeShowToast("Ошибка сохранения сервера: " + e.getMessage());
        }
    }

    public void onClickPlay() {
        if (playText != null) playText.setText(R.string.connecting);
        handler.removeCallbacks(resetPlayText);
        handler.postDelayed(resetPlayText, 2200);
        // fecha teclado se aberto
        View focus = getCurrentFocus();
        if (focus != null) {
            android.view.inputmethod.InputMethodManager imm = (android.view.inputmethod.InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
            if (imm != null) imm.hideSoftInputFromWindow(focus.getWindowToken(), 0);
            focus.clearFocus();
        }

        if (isCheckingUpdate) {
            return;
        }

        if (!permissionsGranted) {
            checkAndRequestPermissions();
            return;
        }

        if (selectedServer == null || selectedServer.isEmpty()) {
            return;
        }

        if (!IsGameInstalled()) {
            ToLoad();
            return;
        }

        String nickText = Preferences.getNick();
        if (!checkValidNick(nickText)) {
            return;
        }

        saveServerSelection();

        checkForUpdatesBeforePlay();
    }

    private void checkForUpdatesBeforePlay() {
        // Se o estado já foi verificado automaticamente ao abrir, usa-o diretamente
        if (gameUpdateAvailable && pendingGameUpdateUrl != null) {
            startUpdateActivity(pendingGameUpdateUrl, pendingGameUpdateVersion, pendingGameUpdateFiles);
            return;
        }

        // Caso contrário (ex: verificação ainda não terminou), faz a requisição normalmente
        isCheckingUpdate = true;

        new Thread(() -> {
            try {
                java.net.URL url = new java.net.URL(Api.UPDATE_JSON);
                java.net.HttpURLConnection connection = (java.net.HttpURLConnection) url.openConnection();
                connection.setRequestMethod("GET");
                connection.setConnectTimeout(5000);
                connection.setReadTimeout(5000);

                InputStream inputStream = connection.getInputStream();
                java.util.Scanner scanner = new java.util.Scanner(inputStream, StandardCharsets.UTF_8.name());
                scanner.useDelimiter("\\A");
                String result = scanner.hasNext() ? scanner.next() : "";
                scanner.close();

                JSONObject jsonObject = new JSONObject(result);
                boolean updateAvailable = jsonObject.getBoolean("update");
                String updateUrl = jsonObject.getString("update_url");
                String newVersion = jsonObject.getString("version");
                String filesJson = jsonObject.has("files")
                        ? jsonObject.getJSONArray("files").toString()
                        : "[]";

                runOnUiThread(() -> {
                    isCheckingUpdate = false;
                    if (updateAvailable && !currentVersion.equals(newVersion)) {
                        gameUpdateAvailable = true;
                        pendingGameUpdateUrl = updateUrl;
                        pendingGameUpdateVersion = newVersion;
                        pendingGameUpdateFiles = filesJson;
                        startUpdateActivity(updateUrl, newVersion, filesJson);
                    } else {
                        gameUpdateAvailable = false;
                        startGame();
                    }
                });

            } catch (Exception e) {
                runOnUiThread(() -> {
                    isCheckingUpdate = false;
                    startGame();
                });
            }
        }).start();
    }

    private void startUpdateActivity(String updateUrl, String newVersion, String filesJson) {
        try {
            Intent updateIntent = new Intent(MainActivity.this, UpdateActivity.class);
            updateIntent.putExtra("update_url", updateUrl);
            updateIntent.putExtra("new_version", newVersion);
            updateIntent.putExtra("update_files", filesJson != null ? filesJson : "[]");
            startActivityForResult(updateIntent, UPDATE_REQUEST_CODE);
        } catch (Exception e) {
            safeShowToast("Ошибка запуска обновления: " + e.getMessage());
            startGame();
        }
    }

    /** Critério "dados baixados": flag "dados_baixados" + arquivos cef em GAME_CACHE_PATH. */
    private boolean cacheJaBaixado() {
        if (!getSharedPreferences("realidade_loading", MODE_PRIVATE).getBoolean("dados_baixados", false)) {
            return false;
        }
        File dir = new File(Api.GAME_CACHE_PATH, "cef");
        if (!dir.isDirectory()) return false;
        File inv = new File(dir, "inventario.html");
        File hot = new File(dir, "hotbar.html");
        return inv.isFile() && inv.length() > 0 && hot.isFile() && hot.length() > 0;
    }

    private void startGame() {
        // Primeiro verifica update diferencial (arquivos CEF/assets modificados)
        // Se houver, abre UpdateActivity; ao terminar, chama startGameReal()
        com.nexion.launcher.api.DifferentialUpdateManager diffUpdate =
                new com.nexion.launcher.api.DifferentialUpdateManager(this);
        diffUpdate.setCallback(new com.nexion.launcher.api.DifferentialUpdateManager.Callback() {
            @Override
            public void onCheckComplete(boolean hasUpdate, int remoteVersionCode, String remoteVersionName,
                                        List<com.nexion.launcher.api.DifferentialUpdateManager.FileEntry> toDownload, long totalBytes) {
                runOnUiThread(() -> {
                    if (hasUpdate && toDownload != null && !toDownload.isEmpty()) {
                        // Tem update diferencial: abre tela de download
                        Intent updateIntent = new Intent(MainActivity.this, com.nexion.launcher.activity.UpdateActivity.class);
                        startActivityForResult(updateIntent, DIFFERENTIAL_UPDATE_REQUEST_CODE);
                    } else {
                        // Sem update ou erro: inicia o jogo direto
                        startGameReal();
                    }
                });
            }
            @Override public void onProgress(com.nexion.launcher.api.DifferentialUpdateManager.FileEntry entry, long d, long t, int fd, int ft) {}
            @Override public void onFileComplete(com.nexion.launcher.api.DifferentialUpdateManager.FileEntry entry, boolean success) {}
            @Override public void onAllComplete(boolean success) {}
            @Override public void onError(String error) {
                runOnUiThread(() -> startGameReal()); // Em erro, tenta jogar mesmo assim
            }
        });
        diffUpdate.checkForUpdate();
    }

    /** Inicia o jogo de verdade (LoadingActivity → SAMP) */
    private void startGameReal() {
        Intent loading = new Intent(MainActivity.this, com.nexion.loading.LoadingActivity.class);
        loading.putExtra("modo", cacheJaBaixado() ? "rapido" : "baixando");
        loading.putExtra("destino", "com.nexion.online.SAMP");
        startActivity(loading);
    }

    private boolean IsGameInstalled() {
        File fteamFile = new File(Api.FTEAM_FILE);
        if (fteamFile.exists() && checkFteamFile(fteamFile)) {
            return true;
        }

        File gameFile = new File(Api.GAME_TEXDB_PATH, "gta3.img");
        if (gameFile.exists() && gameFile.length() > 1000000) {
            return true;
        }

        return false;
    }

    private boolean checkFteamFile(File fteamFile) {
        try {
            if (fteamFile.exists() && fteamFile.length() > 0) {
                Scanner scanner = new Scanner(fteamFile);
                if (scanner.hasNextLine()) {
                    String firstLine = scanner.nextLine().trim();
                    scanner.close();
                    return firstLine.equals("created by fteam (ferkus team)");
                }
                scanner.close();
            }
        } catch (Exception e) {
            e.printStackTrace();
        }
        return false;
    }

    private void ToLoad() {
        try {
            Intent loaderIntent = new Intent(this, InstallActivity.class);
            startActivityForResult(loaderIntent, LOADER_REQUEST_CODE);
        } catch (Exception e) {
            safeShowToast("Ошибка запуска загрузчика: " + e.getMessage());
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);

        if (requestCode == LOADER_REQUEST_CODE) {
            if (resultCode == RESULT_OK) {
                safeShowToast("Игра успешно установлена!");
                loadCurrentVersion();
                if (playText != null) playText.setText(getString(R.string.play_now));
                if (IsGameInstalled()) {
                    safeShowToast("Игра готова к запуску!");
                }
            } else {
                safeShowToast("Установка не завершена");
            }
        }

        if (requestCode == UPDATE_REQUEST_CODE) {
            if (resultCode == RESULT_OK) {
                // Update instalado — limpa o estado de update pendente
                gameUpdateAvailable = false;
                pendingGameUpdateUrl = null;
                pendingGameUpdateVersion = null;
                loadCurrentVersion();
                if (playText != null) playText.setText(getString(R.string.play_now));
                safeShowToast("Atualização instalada com sucesso!");
            } else {
                safeShowToast("Atualização não instalada. Iniciando a versão atual...");
                startGame();
            }
        }

        if (requestCode == DIFFERENTIAL_UPDATE_REQUEST_CODE) {
            if (resultCode == RESULT_OK) {
                safeShowToast("Atualização aplicada!");
            } else {
                safeShowToast("Atualização cancelada ou falhou. Iniciando versão atual...");
            }
            startGameReal();
        }

        if (requestCode == LAUNCHER_UPDATE_REQUEST_CODE) {
            launcherInstallStarted = false;
            final String expectedVersion = pendingLauncherUpdate == null ? null :
                    pendingLauncherUpdate.getVersion();
            if (expectedVersion != null && isLauncherVersionInstalled(expectedVersion)) {
                safeShowToast("Launcher atualizado. O aplicativo será reiniciado.");
                restartApp();
            } else {
                safeShowToast("Instalação cancelada. O launcher atual continuará aberto.");
                restoreLauncherLoadingText();
                finishLauncherLoadingScreen();
            }
        }
    }

    private boolean isLauncherVersionInstalled(String expectedVersion) {
        try {
            android.content.pm.PackageInfo packageInfo = getPackageManager()
                    .getPackageInfo(getPackageName(), 0);
            String installedVersion = packageInfo.versionName;
            if (installedVersion == null || expectedVersion == null)
                return false;
            return installedVersion.equals(expectedVersion) ||
                    installedVersion.replace("build_", "").equals(expectedVersion.replace("build_", ""));
        } catch (Exception e) {
            return false;
        }
    }

    private void restartApp() {
        Intent intent = getPackageManager().getLaunchIntentForPackage(getPackageName());
        if (intent != null) {
            intent.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP);
            startActivity(intent);
            finish();
        }
    }

    public void InitLogic() {
        try {
            File f = new File(Api.GAME_CACHE_PATH, "SAMP/settings.ini");
            if (f.exists()) {
                String savedServer = readIniValue(f, "client", "server");
                if (savedServer != null && !savedServer.isEmpty()) {
                    selectedServer = savedServer;
                }
            }
        } catch (Exception e) {
            e.printStackTrace();
        }
    }

    public void LoadNick() {
        try {
            File f = new File(Api.GAME_CACHE_PATH, "SAMP/settings.ini");
            if (f.exists()) {
                String savedNick = readIniValue(f, "client", "name");
                if (savedNick != null && !savedNick.isEmpty()) {
                    Preferences.setNick(savedNick);
                } else {
                    Preferences.setNick("Name_Surname");
                    saveNickname();
                }
            } else {
                Preferences.setNick("Name_Surname");
                saveNickname();
            }
        } catch (Exception e) {
            e.printStackTrace();
            Preferences.setNick("Name_Surname");
            saveNickname();
        }
    }

    private void saveNickname() {
        try {
            String nickText = Preferences.getNick();
            if (nickText == null || nickText.trim().isEmpty()) nickText = "Name_Surname";
            File settingsDir = new File(Api.GAME_CACHE_PATH, "SAMP");
            if (!settingsDir.exists()) settingsDir.mkdirs();
            File f = new File(settingsDir, "settings.ini");
            writeIniValue(f, "client", "name", nickText);
            Preferences.setNick(nickText);
        } catch (Exception e) {
            e.printStackTrace();
        }
    }

    private boolean checkValidNick(String nick) {
        if (nick == null || nick.trim().isEmpty()) {
            // Nick não definido ainda — deixa entrar mesmo assim
            return true;
        }
        if (nick.length() < 3 || nick.length() > 24) {
            safeShowToast("Nick inválido.");
            return false;
        }
        return true;
    }

    private void safeShowToast(String message) {
        if (isToastShown) return;
        isToastShown = true;

        runOnUiThread(new Runnable() {
            @Override
            public void run() {
                try {
                    Toast.makeText(MainActivity.this, message, Toast.LENGTH_SHORT).show();
                    new Handler().postDelayed(() -> isToastShown = false, 2000);
                } catch (Exception e) {
                    isToastShown = false;
                }
            }
        });
    }

    public void setSelectedServer(String serverName, String port) {
        this.selectedServer = serverName;
        this.serverPort = port;

        try {
            File serverIniFile = new File(Api.GAME_CACHE_PATH, "SAMP/serv.ini");
            writeIniValue(serverIniFile, "server", "name", serverName);
            writeIniValue(serverIniFile, "server", "port", port);

            File settingsFile = new File(Api.GAME_CACHE_PATH, "SAMP/settings.ini");
            writeIniValue(settingsFile, "client", "server", serverName);

            safeShowToast("Сервер изменен на: " + serverName);

        } catch (Exception e) {
            safeShowToast("Ошибка сохранения сервера");
        }
    }

    private void writeIniValue(File iniFile, String section, String key, String value) throws IOException {
        if (!iniFile.exists()) {
            iniFile.getParentFile().mkdirs();
            iniFile.createNewFile();
        }

        List<String> lines = new ArrayList<>();
        boolean fileExists = iniFile.exists();

        if (fileExists) {
            try (Scanner scanner = new Scanner(iniFile)) {
                while (scanner.hasNextLine()) {
                    lines.add(scanner.nextLine());
                }
            }
        }

        boolean sectionFound = false;
        boolean keyFound = false;
        List<String> newLines = new ArrayList<>();

        for (int i = 0; i < lines.size(); i++) {
            String line = lines.get(i).trim();

            if (line.equals("[" + section + "]")) {
                sectionFound = true;
                newLines.add(line);

                boolean keyAdded = false;
                for (int j = i + 1; j < lines.size(); j++) {
                    String nextLine = lines.get(j).trim();
                    if (nextLine.startsWith("[") && nextLine.endsWith("]")) {
                        if (!keyAdded) {
                            newLines.add(key + " = " + value);
                            keyFound = true;
                            keyAdded = true;
                        }
                        newLines.add(nextLine);
                        i = j;
                        break;
                    } else if (nextLine.startsWith(key + " =")) {
                        newLines.add(key + " = " + value);
                        keyFound = true;
                        keyAdded = true;
                        i = j;
                    } else if (j == lines.size() - 1) {
                        newLines.add(nextLine);
                        if (!keyAdded) {
                            newLines.add(key + " = " + value);
                            keyFound = true;
                        }
                        i = j;
                    } else {
                        newLines.add(nextLine);
                        i = j;
                    }
                }
            } else {
                newLines.add(lines.get(i));
            }
        }

        if (!sectionFound) {
            newLines.add("[" + section + "]");
            newLines.add(key + " = " + value);
            keyFound = true;
        } else if (!keyFound) {
            List<String> finalLines = new ArrayList<>();
            boolean inTargetSection = false;
            boolean keyAdded = false;

            for (String line : newLines) {
                finalLines.add(line);
                if (line.equals("[" + section + "]")) {
                    inTargetSection = true;
                } else if (inTargetSection && !keyAdded) {
                    if (line.startsWith("[") && line.endsWith("]")) {
                        finalLines.add(finalLines.size() - 1, key + " = " + value);
                        keyAdded = true;
                    }
                }
            }

            if (!keyAdded) {
                finalLines.add(key + " = " + value);
            }

            newLines = finalLines;
        }

        try (FileOutputStream fos = new FileOutputStream(iniFile)) {
            for (String line : newLines) {
                fos.write((line + "\n").getBytes());
            }
        }
    }

    private String readIniValue(File iniFile, String section, String key) throws IOException {
        if (!iniFile.exists()) {
            return null;
        }

        try (Scanner scanner = new Scanner(iniFile)) {
            boolean inTargetSection = false;

            while (scanner.hasNextLine()) {
                String line = scanner.nextLine().trim();

                if (line.startsWith("[") && line.endsWith("]")) {
                    String currentSection = line.substring(1, line.length() - 1);
                    inTargetSection = currentSection.equals(section);
                } else if (inTargetSection && line.startsWith(key + " =")) {
                    return line.substring(key.length() + 3).trim();
                }
            }
        }

        return null;
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (!isInitialLoad) {
            LoadNick();
            loadServerSelection();
            refreshHomeServerCard();
        }
    }

    @Override
    protected void onDestroy() {
        handler.removeCallbacksAndMessages(null);
        super.onDestroy();
    }

    @Override
    protected void onPause() {
        super.onPause();
    }

    @Override
    protected void onStop() {
        super.onStop();
    }

    private int dp(float value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }
}
