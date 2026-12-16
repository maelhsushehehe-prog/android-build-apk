package com.nexion.launcher.activity;

import android.Manifest;
import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.view.WindowManager;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.app.ActivityCompat;
import androidx.core.content.ContextCompat;

import com.akexorcist.roundcornerprogressbar.RoundCornerProgressBar;
import com.lurion.launcher.api.Api;
import com.nexion.launcher.api.DifferentialUpdateManager;
import com.nexion.online.R;

import java.io.File;
import java.text.DecimalFormat;
import java.util.List;
import java.util.Locale;

public class UpdateActivity extends AppCompatActivity {

    private static final String TAG = "UpdateActivity";
    private static final int PERMISSION_REQUEST_CODE = 1004;

    private RoundCornerProgressBar progressBar;
    private TextView tvStatus;
    private TextView tvFileName;
    private TextView tvProgress;
    private TextView tvSpeed;
    private TextView tvTotalSize;
    private View btnCancel;

    private DifferentialUpdateManager updateManager;
    private List<DifferentialUpdateManager.FileEntry> pendingFiles;
    private long totalBytes;
    private long downloadedBytes = 0;
    private long fileStartBytes = 0;
    private long lastProgressTime = 0;
    private boolean isDownloading = false;
    private boolean isCancelled = false;
    private boolean isFinished = false;

    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final DecimalFormat df = new DecimalFormat("0.0");
    private final DecimalFormat dfInt = new DecimalFormat("#,###");

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_update);

        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);

        progressBar = findViewById(R.id.progressBar);
        tvStatus = findViewById(R.id.tvStatus);
        tvFileName = findViewById(R.id.tvFileName);
        tvProgress = findViewById(R.id.tvProgress);
        tvSpeed = findViewById(R.id.tvSpeed);
        tvTotalSize = findViewById(R.id.tvTotalSize);
        btnCancel = findViewById(R.id.btnCancel);

        btnCancel.setOnClickListener(v -> cancelUpdate());

        updateManager = new DifferentialUpdateManager(this);
        updateManager.setCallback(new DifferentialUpdateManager.Callback() {
            @Override
            public void onCheckComplete(boolean hasUpdate, int remoteVersionCode, String remoteVersionName,
                                        List<DifferentialUpdateManager.FileEntry> toDownload, long totalBytes) {
                runOnUiThread(() -> {
                    UpdateActivity.this.totalBytes = totalBytes;
                    UpdateActivity.this.pendingFiles = toDownload;

                    if (!hasUpdate || toDownload == null || toDownload.isEmpty()) {
                        tvStatus.setText("Já está atualizado!");
                        tvProgress.setText("Versão " + remoteVersionName);
                        mainHandler.postDelayed(() -> finishUpdate(true), 1500);
                        return;
                    }

                    tvStatus.setText("Baixando atualização...");
                    tvTotalSize.setText("Total: " + formatBytes(totalBytes));
                    startDownload();
                });
            }

            @Override
            public void onProgress(DifferentialUpdateManager.FileEntry entry, long downloadedBytes, long totalBytes,
                                   int filesDone, int filesTotal) {
                runOnUiThread(() -> {
                    if (isCancelled || isFinished) return;

                    UpdateActivity.this.downloadedBytes = fileStartBytes + downloadedBytes;
                    long fileProgress = totalBytes > 0 ? (downloadedBytes * 100 / totalBytes) : 0;
                    int overallProgress = totalBytes > 0 ? (int) (UpdateActivity.this.downloadedBytes * 100 / totalBytes) : 0;

                    progressBar.setProgress(overallProgress);
                    tvFileName.setText(entry.relativePath);
                    tvProgress.setText(String.format(Locale.getDefault(), "%d/%d arquivos (%d%%)", filesDone + 1, filesTotal, overallProgress));

                    // Velocidade
                    long now = System.currentTimeMillis();
                    if (now - lastProgressTime >= 500) {
                        long deltaBytes = downloadedBytes - (fileStartBytes > 0 ? fileStartBytes : 0);
                        long deltaMs = now - lastProgressTime;
                        if (deltaMs > 0) {
                            double speedKBps = (deltaBytes / 1024.0) / (deltaMs / 1000.0);
                            tvSpeed.setText(formatSpeed(speedKBps));
                        }
                        lastProgressTime = now;
                        fileStartBytes = UpdateActivity.this.downloadedBytes;
                    }
                });
            }

            @Override
            public void onFileComplete(DifferentialUpdateManager.FileEntry entry, boolean success) {
                runOnUiThread(() -> {
                    if (isCancelled) return;
                    fileStartBytes = UpdateActivity.this.downloadedBytes;
                    lastProgressTime = System.currentTimeMillis();
                });
            }

            @Override
            public void onAllComplete(boolean success) {
                runOnUiThread(() -> {
                    isFinished = true;
                    isDownloading = false;
                    if (success) {
                        tvStatus.setText("Atualização concluída!");
                        progressBar.setProgress(100);
                        tvProgress.setText("100%");
                        tvSpeed.setText("");
                        // Salva versionCode remoto para próxima verificação
                        updateManager.commitRemoteVersionCode();
                        finishUpdate(true);
                    } else {
                        tvStatus.setText("Falha na atualização");
                        btnCancel.setVisibility(View.VISIBLE);
                        btnCancel.setEnabled(true);
                    }
                });
            }

            @Override
            public void onError(String error) {
                runOnUiThread(() -> {
                    isDownloading = false;
                    tvStatus.setText("Erro: " + error);
                    btnCancel.setVisibility(View.VISIBLE);
                    btnCancel.setEnabled(true);
                    Toast.makeText(UpdateActivity.this, error, Toast.LENGTH_LONG).show();
                });
            }
        });

        // Verifica permissão de armazenamento
        if (Build.VERSION.SDK_INT <= Build.VERSION_CODES.Q) {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.WRITE_EXTERNAL_STORAGE)
                    != PackageManager.PERMISSION_GRANTED) {
                ActivityCompat.requestPermissions(this,
                        new String[]{Manifest.permission.WRITE_EXTERNAL_STORAGE}, PERMISSION_REQUEST_CODE);
                return;
            }
        }

        startCheck();
    }

    private void startCheck() {
        tvStatus.setText("Verificando atualizações...");
        tvFileName.setText("");
        tvProgress.setText("");
        tvSpeed.setText("");
        tvTotalSize.setText("");
        progressBar.setProgress(0);
        btnCancel.setVisibility(View.GONE);

        updateManager.checkForUpdate();
    }

    private void startDownload() {
        isDownloading = true;
        isCancelled = false;
        isFinished = false;
        downloadedBytes = 0;
        fileStartBytes = 0;
        lastProgressTime = System.currentTimeMillis();
        btnCancel.setVisibility(View.VISIBLE);
        btnCancel.setEnabled(true);

        updateManager.downloadUpdate(pendingFiles);
    }

    private void cancelUpdate() {
        if (isDownloading && !isFinished) {
            isCancelled = true;
            tvStatus.setText("Cancelando...");
            btnCancel.setEnabled(false);
            // O executor do manager vai ver Thread.interrupted() no loop
        } else {
            finishUpdate(false);
        }
    }

    private void finishUpdate(boolean success) {
        isFinished = true;
        mainHandler.postDelayed(() -> {
            Intent result = new Intent();
            result.putExtra("update_success", success);
            setResult(success ? Activity.RESULT_OK : Activity.RESULT_CANCELED, result);
            finish();
        }, success ? 1000 : 500);
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, @NonNull String[] permissions, @NonNull int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == PERMISSION_REQUEST_CODE) {
            if (grantResults.length > 0 && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
                startCheck();
            } else {
                Toast.makeText(this, "Permissão de armazenamento necessária", Toast.LENGTH_LONG).show();
                finishUpdate(false);
            }
        }
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        mainHandler.removeCallbacksAndMessages(null);
    }

    private String formatBytes(long bytes) {
        if (bytes < 1024) return bytes + " B";
        if (bytes < 1024 * 1024) return df.format(bytes / 1024.0) + " KB";
        if (bytes < 1024 * 1024 * 1024) return df.format(bytes / (1024.0 * 1024.0)) + " MB";
        return df.format(bytes / (1024.0 * 1024.0 * 1024.0)) + " GB";
    }

    private String formatSpeed(double kbps) {
        if (kbps < 1024) return df.format(kbps) + " KB/s";
        return df.format(kbps / 1024.0) + " MB/s";
    }
}
