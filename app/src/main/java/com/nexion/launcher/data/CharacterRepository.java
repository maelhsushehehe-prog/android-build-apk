package com.nexion.launcher.data;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.Log;

/**
 * Salva e carrega dados de personagem localmente via SharedPreferences.
 *
 * Estrutura:
 *   SharedPreferences "character_data"
 *     chave "slot_1" → JSON do personagem do slot 1
 *     chave "slot_2" → JSON do personagem do slot 2
 *     etc.
 *
 * Não depende mais de Google Sign-In nem Firebase Auth.
 * Os dados persistem enquanto o app estiver instalado.
 */
public class CharacterRepository {

    private static final String TAG   = "CharacterRepository";
    private static final String PREFS = "character_data";

    public interface Callback<T> {
        void onSuccess(T result);
        void onFailure(String error);
    }

    // ─── Singleton ────────────────────────────────────────────────────────────

    private static CharacterRepository sInstance;
    private final Context mContext;

    public static CharacterRepository getInstance(Context context) {
        if (sInstance == null) sInstance = new CharacterRepository(context.getApplicationContext());
        return sInstance;
    }

    /** @deprecated Use getInstance(Context) */
    public static CharacterRepository getInstance() {
        if (sInstance == null) throw new IllegalStateException(
                "Chame getInstance(Context) ao menos uma vez antes.");
        return sInstance;
    }

    private CharacterRepository(Context context) {
        mContext = context;
    }

    // ─── Utilitários ──────────────────────────────────────────────────────────

    /**
     * Retorna um identificador local do dispositivo (não depende de conta Google).
     * Mantido por compatibilidade — retorna string fixa "local".
     */
    public static String currentUid() {
        return "local";
    }

    private SharedPreferences prefs() {
        return mContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    private String slotKey(int slot) {
        return "slot_" + slot;
    }

    // ─── API pública ──────────────────────────────────────────────────────────

    /**
     * Verifica se o slot tem personagem criado.
     * callback.onSuccess(true)  → slot ocupado
     * callback.onSuccess(false) → slot vazio
     */
    public void slotExiste(int slot, Callback<Boolean> callback) {
        boolean existe = prefs().contains(slotKey(slot));
        callback.onSuccess(existe);
    }

    /**
     * Salva os dados do personagem localmente.
     * @param slot      número do slot (1–4)
     * @param dadosJson JSON com os dados do personagem
     */
    public void salvarPersonagem(int slot, String dadosJson, Callback<Void> callback) {
        try {
            prefs().edit().putString(slotKey(slot), dadosJson).apply();
            PlayerAccountCloud.pushSlot(mContext, slot, dadosJson);
            Log.d(TAG, "Personagem salvo localmente: slot=" + slot);
            callback.onSuccess(null);
        } catch (Exception e) {
            Log.e(TAG, "Erro ao salvar personagem", e);
            callback.onFailure(e.getMessage());
        }
    }

    /**
     * Carrega os dados do personagem de um slot.
     * callback.onSuccess(null) → slot vazio
     * callback.onSuccess(json) → dados em JSON string
     */
    public void carregarPersonagem(int slot, Callback<String> callback) {
        try {
            String json = prefs().getString(slotKey(slot), null);
            callback.onSuccess(json); // null = slot vazio
        } catch (Exception e) {
            Log.e(TAG, "Erro ao carregar personagem", e);
            callback.onFailure(e.getMessage());
        }
    }

    /**
     * Atualiza campos específicos do personagem.
     * Como os dados são JSON em string, faz merge dos campos no JSON existente.
     */
    public void atualizarPersonagem(int slot, java.util.Map<String, Object> campos) {
        try {
            String atual = prefs().getString(slotKey(slot), "{}");
            org.json.JSONObject json = new org.json.JSONObject(atual);
            for (java.util.Map.Entry<String, Object> entry : campos.entrySet()) {
                json.put(entry.getKey(), entry.getValue());
            }
            prefs().edit().putString(slotKey(slot), json.toString()).apply();
            PlayerAccountCloud.pushSlot(mContext, slot, json.toString());
            Log.d(TAG, "Personagem atualizado localmente: slot=" + slot);
        } catch (Exception e) {
            Log.e(TAG, "Erro ao atualizar personagem: " + e.getMessage());
        }
    }

    /**
     * Versão síncrona de carregarPersonagem — para uso em @JavascriptInterface.
     * Retorna o JSON do slot ou null se vazio.
     */
    public String getSlotSync(int slot) {
        return prefs().getString(slotKey(slot), null);
    }

    /**
     * Remove os dados de um slot (ex: deletar personagem).
     */
    public void deletarPersonagem(int slot) {
        prefs().edit().remove(slotKey(slot)).apply();
        PlayerAccountCloud.pushSlot(mContext, slot, null);
        Log.d(TAG, "Personagem deletado: slot=" + slot);
    }

    // ─── Acesso direto p/ PlayerAccountCloud (restore nao dispara push) ───────

    /** Todos os slots ocupados (1–4), para backup na nuvem no primeiro login. */
    public java.util.Map<Integer, String> getAllSlotsSync() {
        java.util.Map<Integer, String> slots = new java.util.HashMap<>();
        for (int slot = 1; slot <= 4; slot++) {
            String json = prefs().getString(slotKey(slot), null);
            if (json != null) slots.put(slot, json);
        }
        return slots;
    }

    /** Grava slot vindo da nuvem SEM disparar novo push. */
    public void putSlotSync(int slot, String dadosJson) {
        prefs().edit().putString(slotKey(slot), dadosJson).apply();
    }

    public void removeSlotSync(int slot) {
        prefs().edit().remove(slotKey(slot)).apply();
    }

    public void clearAllSlotsSync() {
        SharedPreferences.Editor editor = prefs().edit();
        for (int slot = 1; slot <= 4; slot++) editor.remove(slotKey(slot));
        editor.apply();
    }
}
