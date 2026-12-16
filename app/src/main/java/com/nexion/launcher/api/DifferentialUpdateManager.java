package com.nexion.launcher.api;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONObject;

import com.nexion.launcher.api.Api;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Gerenciador de atualização diferencial (download só do que mudou).
 *
 * Fluxo:
 * 1. Baixa manifest remoto (JSON com versionCode + mapa arquivo→SHA256)
 * 2. Lê manifest local (SharedPreferences "differential_manifest")
 * 3. Compara: arquivos novos, modificados (hash difere) ou removidos
 * 4. Baixa só os modificados/novos para GAME_CACHE_PATH
 * 5. Atualiza manifest local e grava version.txt
 */
public class DifferentialUpdateManager {

    private static final String TAG = "DifferentialUpdate";
    private static final String PREFS_NAME = "differential_update";
    private static final String KEY_LOCAL_MANIFEST = "local_manifest_json";
    private static final String KEY_CURRENT_VERSION_CODE = "current_version_code";

    public interface Callback {
        void onCheckComplete(boolean hasUpdate, int remoteVersionCode, String remoteVersionName, List<FileEntry> toDownload, long totalBytes);
        void onProgress(FileEntry entry, long downloadedBytes, long totalBytes, int filesDone, int filesTotal);
        void onFileComplete(FileEntry entry, boolean success);
        void onAllComplete(boolean success);
        void onError(String error);
    }

    public static class FileEntry {
        public final String relativePath;   // ex: "cef/selecao-personagem.html"
        public final String remoteUrl;      // URL completa para download
        public final String expectedHash;   // SHA-256 hex
        public final long sizeBytes;        // tamanho em bytes
        public final boolean isNew;         // true se não existe localmente
        public final boolean isModified;    // true se hash difere

        public FileEntry(String relativePath, String remoteUrl, String expectedHash, long sizeBytes, boolean isNew, boolean isModified) {
            this.relativePath = relativePath;
            this.remoteUrl = remoteUrl;
            this.expectedHash = expectedHash;
            this.sizeBytes = sizeBytes;
            this.isNew = isNew;
            this.isModified = isModified;
        }

        public File getDestFile() {
            return new File(Api.GAME_CACHE_PATH + relativePath);
        }
    }

    private final Context context;
    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private Callback callback;
    private int remoteVersionCode = 0;

    public DifferentialUpdateManager(Context context) {
        this.context = context.getApplicationContext();
    }

    public void setCallback(Callback callback) {
        this.callback = callback;
    }

    /**
     * Verifica se há atualização diferencial disponível.
     * Chama callback.onCheckComplete() com a lista de arquivos a baixar.
     */
    public void checkForUpdate() {
        executor.execute(() -> {
            try {
                // 1. Baixa manifest remoto
                String manifestJson = httpGet(Api.UPDATE_JSON.replace("version.json", "manifest.json"));
                if (manifestJson == null) {
                    // Fallback: tenta o version.json antigo
                    manifestJson = httpGet(Api.UPDATE_JSON);
                    if (manifestJson == null) {
                        postError("Falha ao baixar manifest remoto");
                        return;
                    }
                }
                JSONObject remoteManifest = new JSONObject(manifestJson);
                int remoteVersionCode = remoteManifest.optInt("versionCode", 0);
                String remoteVersionName = remoteManifest.optString("versionName", "unknown");
                String baseUrl = remoteManifest.optString("baseUrl", Api.BASE_URL + "/updates/files/");
                if (!baseUrl.endsWith("/")) baseUrl += "/";

                // 2. Lê manifest local salvo
                SharedPreferences prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
                String localManifestJson = prefs.getString(KEY_LOCAL_MANIFEST, "{}");
                int localVersionCode = prefs.getInt(KEY_CURRENT_VERSION_CODE, 0);
                JSONObject localManifest = new JSONObject(localManifestJson);

                // 3. Se versão não mudou, não há update
                if (remoteVersionCode <= localVersionCode) {
                    postCheckComplete(false, remoteVersionCode, remoteVersionName, null, 0);
                    return;
                }

                // 4. Compara arquivos
                JSONObject remoteFiles = remoteManifest.optJSONObject("files");
                if (remoteFiles == null) {
                    postError("Manifest remoto sem campo 'files'");
                    return;
                }

                List<FileEntry> toDownload = new ArrayList<>();
                long totalBytes = 0;

                java.util.Iterator<String> keys = remoteFiles.keys();
                while (keys.hasNext()) {
                    String relPath = keys.next();
                    JSONObject fileInfo = remoteFiles.optJSONObject(relPath);
                    if (fileInfo == null) continue;

                    String expectedHash = fileInfo.optString("hash", "");
                    long sizeBytes = fileInfo.optLong("size", 0);

                    // Hash local (se existe)
                    String localHash = localManifest.optString(relPath, "");
                    File destFile = new File(Api.GAME_CACHE_PATH + relPath);
                    boolean exists = destFile.exists() && destFile.length() > 0;
                    boolean hashMatches = exists && expectedHash.equals(localHash);

                    if (!exists || !hashMatches) {
                        String remoteUrl = baseUrl + relPath;
                        boolean isNew = !exists;
                        boolean isModified = exists && !hashMatches;
                        FileEntry entry = new FileEntry(relPath, remoteUrl, expectedHash, sizeBytes, isNew, isModified);
                        toDownload.add(entry);
                        totalBytes += sizeBytes;
                    }
                }

                // Salva versionCode remoto para commit posterior
                this.remoteVersionCode = remoteVersionCode;
                postCheckComplete(true, remoteVersionCode, remoteVersionName, toDownload, totalBytes);

            } catch (Exception e) {
                Log.e(TAG, "Erro ao verificar update diferencial", e);
                postError("Erro ao verificar atualização: " + e.getMessage());
            }
        });
    }

    /**
     * Executa o download dos arquivos pendentes.
     * Deve ser chamado após onCheckComplete com hasUpdate=true.
     */
    public void downloadUpdate(List<FileEntry> files) {
        executor.execute(() -> {
            try {
                final int total = files.size();
                int done = 0;

                for (FileEntry entry : files) {
                    if (Thread.currentThread().isInterrupted()) return;

                    final int currentDone = done;
                    File destFile = entry.getDestFile();
                    destFile.getParentFile().mkdirs();

                    boolean ok = downloadFile(entry.remoteUrl, destFile, entry.expectedHash,
                            (downloaded, totalFile) -> postProgress(entry, downloaded, totalFile, currentDone, total));

                    postFileComplete(entry, ok);

                    if (!ok) {
                        postError("Falha ao baixar: " + entry.relativePath);
                        postAllComplete(false);
                        return;
                    }

                    // Salva hash no manifest local imediatamente
                    saveFileHash(entry.relativePath, entry.expectedHash);
                    done++;
                }

                // Atualiza versionCode salvo
                SharedPreferences prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
                // Precisa saber o versionCode remoto — passa via callback ou salva no check
                // Por simplicidade, o checkForUpdate já salvou no prefs se quiser
                postAllComplete(true);

            } catch (Exception e) {
                Log.e(TAG, "Erro no download diferencial", e);
                postError("Erro no download: " + e.getMessage());
            }
        });
    }

    /**
     * Salva hash de um arquivo no manifest local (SharedPreferences).
     */
    private void saveFileHash(String relPath, String hash) {
        SharedPreferences prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
        try {
            String json = prefs.getString(KEY_LOCAL_MANIFEST, "{}");
            JSONObject manifest = new JSONObject(json);
            manifest.put(relPath, hash);
            prefs.edit().putString(KEY_LOCAL_MANIFEST, manifest.toString()).apply();
        } catch (Exception e) {
            Log.w(TAG, "Falha ao salvar hash local: " + relPath, e);
        }
    }

    /**
     * Baixa um arquivo com verificação de hash SHA-256.
     */
    private boolean downloadFile(String urlString, File destFile, String expectedHash, ProgressListener listener) {
        HttpURLConnection conn = null;
        InputStream in = null;
        FileOutputStream out = null;
        try {
            URL url = new URL(urlString);
            conn = (HttpURLConnection) url.openConnection();
            conn.setConnectTimeout(15000);
            conn.setReadTimeout(30000);
            conn.setRequestMethod("GET");
            conn.setInstanceFollowRedirects(true);

            int responseCode = conn.getResponseCode();
            if (responseCode != HttpURLConnection.HTTP_OK) {
                Log.e(TAG, "HTTP " + responseCode + " para " + urlString);
                return false;
            }

            long totalBytes = conn.getContentLengthLong();
            in = conn.getInputStream();
            out = new FileOutputStream(destFile);

            byte[] buffer = new byte[8192];
            int len;
            long downloaded = 0;
            MessageDigest digest = MessageDigest.getInstance("SHA-256");

            while ((len = in.read(buffer)) != -1) {
                if (Thread.currentThread().isInterrupted()) return false;
                out.write(buffer, 0, len);
                digest.update(buffer, 0, len);
                downloaded += len;
                if (listener != null) listener.onProgress(downloaded, totalBytes > 0 ? totalBytes : downloaded);
            }
            out.flush();

            // Verifica hash
            byte[] hashBytes = digest.digest();
            StringBuilder sb = new StringBuilder();
            for (byte b : hashBytes) sb.append(String.format("%02x", b));
            String actualHash = sb.toString();

            if (!expectedHash.isEmpty() && !expectedHash.equalsIgnoreCase(actualHash)) {
                Log.e(TAG, "Hash mismatch: esperado=" + expectedHash + " real=" + actualHash + " arquivo=" + destFile.getName());
                destFile.delete();
                return false;
            }

            return true;

        } catch (Exception e) {
            Log.e(TAG, "Erro baixando " + urlString, e);
            if (destFile.exists()) destFile.delete();
            return false;
        } finally {
            try { if (in != null) in.close(); } catch (Exception ignored) {}
            try { if (out != null) out.close(); } catch (Exception ignored) {}
            if (conn != null) conn.disconnect();
        }
    }

    private String httpGet(String urlString) {
        HttpURLConnection conn = null;
        InputStream in = null;
        try {
            URL url = new URL(urlString);
            conn = (HttpURLConnection) url.openConnection();
            conn.setConnectTimeout(10000);
            conn.setReadTimeout(15000);
            conn.setRequestMethod("GET");
            int code = conn.getResponseCode();
            if (code != HttpURLConnection.HTTP_OK) return null;
            in = conn.getInputStream();
            byte[] bytes = in.readAllBytes();
            return new String(bytes, StandardCharsets.UTF_8);
        } catch (Exception e) {
            Log.e(TAG, "HTTP GET falhou: " + urlString, e);
            return null;
        } finally {
            try { if (in != null) in.close(); } catch (Exception ignored) {}
            if (conn != null) conn.disconnect();
        }
    }

    private void postCheckComplete(boolean hasUpdate, int versionCode, String versionName, List<FileEntry> files, long totalBytes) {
        if (callback != null) {
            new android.os.Handler(android.os.Looper.getMainLooper()).post(() ->
                    callback.onCheckComplete(hasUpdate, versionCode, versionName, files, totalBytes));
        }
    }

    private void postProgress(FileEntry entry, long downloaded, long total, int filesDone, int filesTotal) {
        if (callback != null) {
            new android.os.Handler(android.os.Looper.getMainLooper()).post(() ->
                    callback.onProgress(entry, downloaded, total, filesDone, filesTotal));
        }
    }

    private void postFileComplete(FileEntry entry, boolean success) {
        if (callback != null) {
            new android.os.Handler(android.os.Looper.getMainLooper()).post(() ->
                    callback.onFileComplete(entry, success));
        }
    }

    private void postAllComplete(boolean success) {
        if (callback != null) {
            new android.os.Handler(android.os.Looper.getMainLooper()).post(() ->
                    callback.onAllComplete(success));
        }
    }

    private void postError(String error) {
        if (callback != null) {
            new android.os.Handler(android.os.Looper.getMainLooper()).post(() ->
                    callback.onError(error));
        }
    }

    public interface ProgressListener {
        void onProgress(long downloaded, long total);
    }

    /**
     * Limpa manifest local (útil para forçar re-download completo).
     */
    public void clearLocalManifest() {
        SharedPreferences prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
        prefs.edit().clear().apply();
    }

    /**
     * Retorna o versionCode salvo localmente.
     */
    public int getLocalVersionCode() {
        SharedPreferences prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
        return prefs.getInt(KEY_CURRENT_VERSION_CODE, 0);
    }

    /**
     * Atualiza o versionCode local manualmente (após update full do APK).
     */
    public void setLocalVersionCode(int versionCode) {
        SharedPreferences prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
        prefs.edit().putInt(KEY_CURRENT_VERSION_CODE, versionCode).apply();
    }

    /**
     * Confirma o versionCode remoto após download diferencial bem-sucedido.
     * Chame isso no callback onAllComplete(success=true).
     */
    public void commitRemoteVersionCode() {
        if (remoteVersionCode > 0) {
            setLocalVersionCode(remoteVersionCode);
            remoteVersionCode = 0;
        }
    }
}
