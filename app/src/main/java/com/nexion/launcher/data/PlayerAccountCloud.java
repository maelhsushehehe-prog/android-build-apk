package com.nexion.launcher.data;

import android.content.Context;
import android.util.Log;

import com.google.firebase.auth.FirebaseAuth;
import com.google.firebase.auth.FirebaseUser;
import com.google.firebase.firestore.DocumentSnapshot;
import com.google.firebase.firestore.FirebaseFirestore;
import com.google.firebase.firestore.SetOptions;
import com.nexion.launcher.api.Api;
import com.nexion.launcher.other.Preferences;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Salva/restaura a conta do jogador na nuvem (Firebase Firestore), ligada ao
 * login com Google (Firebase Auth).
 *
 * Documento: players/{uid}
 *   email, displayName, photoUrl, updatedAt,
 *   nick (settings.ini [client] name),
 *   slot_1 .. slot_4 (JSON de cada personagem, igual ao CharacterRepository)
 *
 * Assim, se o jogador desinstalar o APK e instalar de novo, basta entrar com
 * o mesmo e-mail Google: os personagens e o nick sao restaurados.
 *
 * Sem login Google, nada muda: tudo continua local como antes.
 */
public final class PlayerAccountCloud {

    private static final String TAG = "PlayerAccountCloud";
    private static final String MARKER_PREFS = "player_account_cloud";
    private static final String KEY_LAST_UID = "last_uid";

    private PlayerAccountCloud() {
    }

    public interface SyncCallback {
        void onSynced();
        void onError(String message);
    }

    // ─── Acesso ───────────────────────────────────────────────────────────────

    public static FirebaseUser currentUser() {
        try {
            return FirebaseAuth.getInstance().getCurrentUser();
        } catch (Exception e) {
            return null;
        }
    }

    private static FirebaseFirestore db() {
        return FirebaseFirestore.getInstance();
    }

    private static String lastUid(Context context) {
        return context.getSharedPreferences(MARKER_PREFS, Context.MODE_PRIVATE)
                .getString(KEY_LAST_UID, null);
    }

    private static void saveLastUid(Context context, String uid) {
        context.getSharedPreferences(MARKER_PREFS, Context.MODE_PRIVATE)
                .edit().putString(KEY_LAST_UID, uid).apply();
    }

    /** Marca que o jogador desconectou; mantem o ultimo uid p/ detectar troca de conta. */
    public static void forgetSession(Context context) {
        // Nao apaga last_uid de proposito: e assim que detectamos "outro e-mail
        // entrou neste aparelho" e limpamos os dados locais da conta anterior.
        Log.d(TAG, "Sessao encerrada (marcador de ultima conta mantido)");
    }

    // ─── Nick valido? ─────────────────────────────────────────────────────────

    public static boolean isValidNick(String nick) {
        if (nick == null) return false;
        String n = nick.trim();
        return n.length() >= 3 && n.length() <= 24 && !"Name_Surname".equals(n);
    }

    // ─── Push (local -> nuvem) ────────────────────────────────────────────────

    private static Map<String, Object> profileFields(FirebaseUser user) {
        Map<String, Object> fields = new HashMap<>();
        fields.put("email", user.getEmail() != null ? user.getEmail() : "");
        fields.put("displayName", user.getDisplayName() != null ? user.getDisplayName() : "");
        fields.put("photoUrl", user.getPhotoUrl() != null ? user.getPhotoUrl().toString() : "");
        fields.put("updatedAt", System.currentTimeMillis());
        return fields;
    }

    /** Chamado pelo CharacterRepository a cada salvar/atualizar/deletar personagem. */
    public static void pushSlot(Context context, int slot, String dadosJson) {
        FirebaseUser user = currentUser();
        if (user == null) return;
        try {
            Map<String, Object> fields = new HashMap<>();
            fields.put("slot_" + slot,
                    dadosJson != null ? dadosJson : com.google.firebase.firestore.FieldValue.delete());
            fields.put("updatedAt", System.currentTimeMillis());
            db().collection("players").document(user.getUid())
                    .set(fields, SetOptions.merge())
                    .addOnFailureListener(e -> Log.w(TAG, "pushSlot falhou: " + e.getMessage()));
        } catch (Exception e) {
            Log.w(TAG, "pushSlot erro: " + e.getMessage());
        }
    }

    /** Chamado pelo Preferences.setNick a cada troca de nick. */
    public static void pushNick(String nick) {
        FirebaseUser user = currentUser();
        if (user == null || !isValidNick(nick)) return;
        try {
            Map<String, Object> fields = new HashMap<>();
            fields.put("nick", nick.trim());
            fields.put("updatedAt", System.currentTimeMillis());
            db().collection("players").document(user.getUid())
                    .set(fields, SetOptions.merge())
                    .addOnFailureListener(e -> Log.w(TAG, "pushNick falhou: " + e.getMessage()));
        } catch (Exception e) {
            Log.w(TAG, "pushNick erro: " + e.getMessage());
        }
    }

    /** Sobe perfil + todos os slots locais + nick do settings.ini. */
    private static void pushAll(Context context, FirebaseUser user, Runnable done) {
        CharacterRepository repo = CharacterRepository.getInstance(context);
        Map<String, Object> fields = profileFields(user);
        Map<Integer, String> slots = repo.getAllSlotsSync();
        for (Map.Entry<Integer, String> e : slots.entrySet()) {
            if (e.getValue() != null) fields.put("slot_" + e.getKey(), e.getValue());
        }
        String nick = readIniNick();
        if (isValidNick(nick)) fields.put("nick", nick.trim());

        db().collection("players").document(user.getUid())
                .set(fields, SetOptions.merge())
                .addOnSuccessListener(r -> done.run())
                .addOnFailureListener(e -> {
                    Log.w(TAG, "pushAll falhou: " + e.getMessage());
                    done.run(); // nao trava o jogador por causa da nuvem
                });
    }

    // ─── Sync apos login (nuvem -> local, ou cria a copia local na nuvem) ────

    /**
     * Depois de entrar com o Google:
     *  - se ja existe conta salva na nuvem para esse e-mail: restaura personagens
     *    e nick (caso da reinstalacao);
     *  - se e a primeira vez: sobe o que ja existe no aparelho (jogador antigo
     *    que nunca tinha login Google);
     *  - se o e-mail e diferente do ultimo desta instalacao: limpa os dados
     *    locais da conta anterior antes de restaurar/subir.
     */
    public static void syncAfterLogin(Context context, FirebaseUser user, SyncCallback callback) {
        final Context appContext = context.getApplicationContext();
        final String previousUid = lastUid(appContext);
        final boolean switchedAccount = previousUid != null && !previousUid.equals(user.getUid());

        try {
            db().collection("players").document(user.getUid()).get()
                    .addOnSuccessListener((DocumentSnapshot snapshot) -> {
                        CharacterRepository repo = CharacterRepository.getInstance(appContext);
                        try {
                            if (snapshot.exists()) {
                                // Nuvem vence: restaura cada slot (ausente na nuvem = apagado).
                                for (int slot = 1; slot <= 4; slot++) {
                                    Object value = snapshot.get("slot_" + slot);
                                    if (value instanceof String && !((String) value).isEmpty()) {
                                        repo.putSlotSync(slot, (String) value);
                                    } else {
                                        repo.removeSlotSync(slot);
                                    }
                                }
                                Object nickObj = snapshot.get("nick");
                                if (nickObj instanceof String && isValidNick((String) nickObj)) {
                                    applyNick(appContext, ((String) nickObj).trim());
                                }
                                // Atualiza perfil sem tocar nos slots restaurados.
                                db().collection("players").document(user.getUid())
                                        .set(profileFields(user), SetOptions.merge());
                                Log.d(TAG, "Conta restaurada da nuvem para " + user.getEmail());
                            } else if (switchedAccount) {
                                // Conta nova neste aparelho: nao herda personagem da conta anterior.
                                repo.clearAllSlotsSync();
                                pushAll(appContext, user, () -> {
                                });
                            } else {
                                // Primeira vez com login: salva copia do que ja esta no aparelho.
                                pushAll(appContext, user, () -> {
                                });
                            }
                        } catch (Exception e) {
                            Log.w(TAG, "syncAfterLogin aplicar falhou: " + e.getMessage());
                        }
                        saveLastUid(appContext, user.getUid());
                        if (callback != null) callback.onSynced();
                    })
                    .addOnFailureListener(e -> {
                        Log.w(TAG, "syncAfterLogin falhou: " + e.getMessage());
                        saveLastUid(appContext, user.getUid());
                        if (callback != null) callback.onError(e.getMessage());
                    });
        } catch (Exception e) {
            Log.w(TAG, "syncAfterLogin erro: " + e.getMessage());
            if (callback != null) callback.onError(e.getMessage());
        }
    }

    // ─── settings.ini [client] name ───────────────────────────────────────────

    public static String readIniNick() {
        try {
            File f = new File(Api.GAME_CACHE_PATH, "SAMP/settings.ini");
            if (!f.exists()) return null;
            boolean inClient = false;
            List<String> lines = new ArrayList<>();
            try (java.util.Scanner scanner = new java.util.Scanner(f)) {
                while (scanner.hasNextLine()) lines.add(scanner.nextLine());
            }
            for (String raw : lines) {
                String line = raw.trim();
                if (line.startsWith("[") && line.endsWith("]")) {
                    inClient = "[client]".equalsIgnoreCase(line);
                } else if (inClient && line.startsWith("name")) {
                    int eq = line.indexOf('=');
                    if (eq >= 0) return line.substring(eq + 1).trim();
                }
            }
        } catch (Exception e) {
            Log.w(TAG, "readIniNick erro: " + e.getMessage());
        }
        return null;
    }

    /** Grava o nick restaurado no settings.ini (fonte que a MainActivity le) e no Preferences. */
    public static void applyNick(Context context, String nick) {
        Preferences.setNick(nick); // tambem dispara pushNick (mesmo valor, sem problema)
        try {
            File dir = new File(Api.GAME_CACHE_PATH, "SAMP");
            if (!dir.exists()) dir.mkdirs();
            File f = new File(dir, "settings.ini");
            List<String> lines = new ArrayList<>();
            boolean inClient = false;
            boolean wrote = false;
            if (f.exists()) {
                try (java.util.Scanner scanner = new java.util.Scanner(f)) {
                    while (scanner.hasNextLine()) lines.add(scanner.nextLine());
                }
            }
            List<String> out = new ArrayList<>();
            for (String raw : lines) {
                String line = raw.trim();
                if (line.startsWith("[") && line.endsWith("]")) {
                    if (inClient && !wrote) {
                        out.add("name = " + nick);
                        wrote = true;
                    }
                    inClient = "[client]".equalsIgnoreCase(line);
                    out.add(raw);
                } else if (inClient && line.startsWith("name") && line.contains("=") && !wrote) {
                    out.add("name = " + nick);
                    wrote = true;
                } else {
                    out.add(raw);
                }
            }
            if (!wrote) {
                if (!inClient) out.add("[client]");
                out.add("name = " + nick);
            }
            try (FileOutputStream fos = new FileOutputStream(f)) {
                for (String line : out) fos.write((line + "\n").getBytes(StandardCharsets.UTF_8));
            }
        } catch (Exception e) {
            Log.w(TAG, "applyNick gravar ini falhou: " + e.getMessage());
        }
    }
}
