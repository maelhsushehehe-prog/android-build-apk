package com.nexion.online.bridge;

import android.util.Log;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * RpDataBridge — Camada de dados RP do lado Android.
 *
 * Recebe mensagens vindas do servidor SA-MP (via onServerMessage),
 * faz parse do JSON e armazena os dados do jogador em memória.
 * Notifica listeners (ex: WebView, HUD) quando algo muda.
 *
 * Protocolo: qualquer SendClientMessage cujo texto começa com "#RP#"
 * é capturado aqui. O restante da mensagem é JSON puro.
 *
 * Exemplo de mensagem recebida:
 *   #RP#{"t":"perfil","nick":"Joao_Silva","dinheiro":1500,"level":3,...}
 */
public class RpDataBridge {

    private static final String TAG = "RpDataBridge";
    public  static final String RP_PREFIX = "#RP#";

    // -------------------------------------------------------------------------
    // Singleton
    // -------------------------------------------------------------------------
    private static volatile RpDataBridge sInstance;

    public static RpDataBridge getInstance() {
        if (sInstance == null) {
            synchronized (RpDataBridge.class) {
                if (sInstance == null) sInstance = new RpDataBridge();
            }
        }
        return sInstance;
    }

    private RpDataBridge() {}

    // -------------------------------------------------------------------------
    // Modelos de dados
    // -------------------------------------------------------------------------

    /** Perfil principal do jogador */
    public static class Perfil {
        public String nick       = "";
        public int    dinheiro   = 0;
        public int    level      = 0;
        public int    vip        = 0;
        public int    vipDias    = 0;
        public int    kills      = 0;
        public int    mortes     = 0;
        public int    tempo      = 0;
        public int    sexo       = 1;
        public int    skin       = 0;
        public float  hp         = 100f;
        public float  armour     = 0f;
        public int    playerId   = -1;
    }

    public static class InvSlot {
        public int itemId = 0;
        public int qtd    = 0;
    }

    public static class Veiculo {
        public int    model = 0;
        public String placa = "---";
    }

    public static class Banco {
        public int conta    = 0;
        public int saldo    = 0;
        public int dinheiro = 0;
    }

    public static class Org {
        public int    id        = 0;
        public String nome      = "Nenhuma";
        public int    cargo     = 0;
        public String cargoNome = "Civil";
    }

    public static class Notificacao {
        public int    idx = 0;
        public String msg = "";
    }

    public static class ChatMsg {
        public int    pid  = -1;
        public String nick = "";
        public String msg  = "";
    }

    /** Item jogado no chão por qualquer jogador próximo */
    public static class ItemChao {
        public int    id     = 0;   // ID único do drop no servidor
        public int    itemId = 0;   // tipo do item (mesmo itemId do inventário)
        public String label  = "";  // nome para exibição
        public int    qtd    = 1;
        public float  x      = 0f;
        public float  y      = 0f;
        public float  z      = 0f;
    }

    // -------------------------------------------------------------------------
    // Estado atual do jogador
    // -------------------------------------------------------------------------
    private final Perfil         mPerfil    = new Perfil();
    private final List<InvSlot>  mInventario = new ArrayList<>();
    private final List<Veiculo>  mVeiculos   = new ArrayList<>();
    private final Banco          mBanco      = new Banco();
    private final Org            mOrg        = new Org();
    private final List<Notificacao> mNotifs  = new ArrayList<>();
    private final List<ChatMsg>  mChat       = new ArrayList<>();
    private final List<ItemChao> mItensChao  = new ArrayList<>();

    private boolean mLogado = false;

    // -------------------------------------------------------------------------
    // Listeners
    // -------------------------------------------------------------------------
    public interface OnRpDataListener {
        /** Chamado na thread principal sempre que algum dado RP mudar. */
        void onRpDataUpdated(String tipo);
    }

    private final CopyOnWriteArrayList<OnRpDataListener> mListeners = new CopyOnWriteArrayList<>();

    public void addListener(OnRpDataListener l)    { mListeners.add(l); }
    public void removeListener(OnRpDataListener l) { mListeners.remove(l); }

    private void notifyListeners(String tipo) {
        for (OnRpDataListener l : mListeners) {
            try { l.onRpDataUpdated(tipo); }
            catch (Exception e) { Log.e(TAG, "listener error: " + e.getMessage()); }
        }
    }

    // -------------------------------------------------------------------------
    // Ponto de entrada: chamado por SAMP.java / onServerMessage
    // -------------------------------------------------------------------------

    /**
     * Verifica se a mensagem é do protocolo RP.
     * Retorna true se a mensagem foi consumida (não deve aparecer no chat).
     */
    public boolean intercept(String rawMessage) {
        if (rawMessage == null) return false;
        // Remove cor HEX SA-MP do início ({RRGGBB}) se houver
        String clean = rawMessage.replaceAll("^\\{[0-9A-Fa-f]{6}\\}", "").trim();
        if (!clean.startsWith(RP_PREFIX)) return false;

        String json = clean.substring(RP_PREFIX.length());
        parseJson(json);
        return true; // mensagem consumida — não exibe no chat
    }

    // -------------------------------------------------------------------------
    // Parser JSON
    // -------------------------------------------------------------------------
    private void parseJson(String json) {
        try {
            JSONObject o = new JSONObject(json);
            String t = o.optString("t", "");

            switch (t) {
                case "perfil":      parsePerfil(o);    break;
                case "inv":         parseInv(o);       break;
                case "veiculos":    parseVeiculos(o);  break;
                case "banco":       parseBanco(o);     break;
                case "org":         parseOrg(o);       break;
                case "notifs":      parseNotifs(o);    break;
                case "chat":        parseChat(o);      break;
                case "erro":        parseErro(o);      break;
                case "itens_chao":  parseItensChao(o); break;
                default:
                    Log.w(TAG, "Tipo desconhecido: " + t);
            }
        } catch (Exception e) {
            Log.e(TAG, "parseJson falhou: " + e.getMessage() + " | json=" + json);
        }
    }

    private void parsePerfil(JSONObject o) {
        synchronized (mPerfil) {
            mPerfil.nick      = o.optString("nick", "");
            mPerfil.dinheiro  = o.optInt("dinheiro", 0);
            mPerfil.level     = o.optInt("level", 0);
            mPerfil.vip       = o.optInt("vip", 0);
            mPerfil.vipDias   = o.optInt("vip_dias", 0);
            mPerfil.kills     = o.optInt("kills", 0);
            mPerfil.mortes    = o.optInt("mortes", 0);
            mPerfil.tempo     = o.optInt("tempo", 0);
            mPerfil.sexo      = o.optInt("sexo", 1);
            mPerfil.skin      = o.optInt("skin", 0);
            mPerfil.hp        = (float) o.optDouble("hp", 100.0);
            mPerfil.armour    = (float) o.optDouble("armour", 0.0);
            mPerfil.playerId  = o.optInt("pid", -1);
            mLogado = true;
        }
        notifyListeners("perfil");
    }

    private void parseInv(JSONObject o) {
        try {
            JSONArray arr = o.getJSONArray("slots");
            synchronized (mInventario) {
                mInventario.clear();
                for (int i = 0; i < arr.length(); i++) {
                    JSONArray slot = arr.getJSONArray(i);
                    InvSlot s = new InvSlot();
                    s.itemId = slot.optInt(0, 0);
                    s.qtd    = slot.optInt(1, 0);
                    mInventario.add(s);
                }
            }
            notifyListeners("inv");
        } catch (Exception e) {
            Log.e(TAG, "parseInv: " + e.getMessage());
        }
    }

    private void parseVeiculos(JSONObject o) {
        try {
            JSONArray arr = o.getJSONArray("lista");
            synchronized (mVeiculos) {
                mVeiculos.clear();
                for (int i = 0; i < arr.length(); i++) {
                    JSONObject v = arr.getJSONObject(i);
                    Veiculo vei = new Veiculo();
                    vei.model = v.optInt("model", 0);
                    vei.placa = v.optString("placa", "---");
                    mVeiculos.add(vei);
                }
            }
            notifyListeners("veiculos");
        } catch (Exception e) {
            Log.e(TAG, "parseVeiculos: " + e.getMessage());
        }
    }

    private void parseBanco(JSONObject o) {
        synchronized (mBanco) {
            mBanco.conta    = o.optInt("conta", 0);
            mBanco.saldo    = o.optInt("saldo", 0);
            mBanco.dinheiro = o.optInt("dinheiro", 0);
        }
        notifyListeners("banco");
    }

    private void parseOrg(JSONObject o) {
        synchronized (mOrg) {
            mOrg.id        = o.optInt("id", 0);
            mOrg.nome      = o.optString("nome", "Nenhuma");
            mOrg.cargo     = o.optInt("cargo", 0);
            mOrg.cargoNome = o.optString("cargo_nome", "Civil");
        }
        notifyListeners("org");
    }

    private void parseNotifs(JSONObject o) {
        try {
            JSONArray arr = o.getJSONArray("lista");
            synchronized (mNotifs) {
                mNotifs.clear();
                for (int i = 0; i < arr.length(); i++) {
                    JSONObject n = arr.getJSONObject(i);
                    Notificacao notif = new Notificacao();
                    notif.idx = n.optInt("idx", i);
                    notif.msg = n.optString("msg", "");
                    mNotifs.add(notif);
                }
            }
            notifyListeners("notifs");
        } catch (Exception e) {
            Log.e(TAG, "parseNotifs: " + e.getMessage());
        }
    }

    private void parseChat(JSONObject o) {
        ChatMsg cm = new ChatMsg();
        cm.pid  = o.optInt("pid", -1);
        cm.nick = o.optString("nick", "?");
        cm.msg  = o.optString("msg", "");
        synchronized (mChat) {
            mChat.add(cm);
            // Mantém histórico de 100 mensagens
            if (mChat.size() > 100) mChat.remove(0);
        }
        notifyListeners("chat");
    }

    private void parseErro(JSONObject o) {
        String msg = o.optString("msg", "Erro desconhecido.");
        Log.w(TAG, "Erro do servidor: " + msg);
        notifyListeners("erro");
    }

    private void parseItensChao(JSONObject o) {
        try {
            JSONArray arr = o.getJSONArray("lista");
            synchronized (mItensChao) {
                mItensChao.clear();
                for (int i = 0; i < arr.length(); i++) {
                    JSONObject it = arr.getJSONObject(i);
                    ItemChao ic = new ItemChao();
                    ic.id     = it.optInt("id",     0);
                    ic.itemId = it.optInt("item",   0);
                    ic.label  = it.optString("label", "Item");
                    ic.qtd    = it.optInt("qtd",    1);
                    ic.x      = (float) it.optDouble("x", 0.0);
                    ic.y      = (float) it.optDouble("y", 0.0);
                    ic.z      = (float) it.optDouble("z", 0.0);
                    mItensChao.add(ic);
                }
            }
            notifyListeners("itens_chao");
        } catch (Exception e) {
            Log.e(TAG, "parseItensChao: " + e.getMessage());
        }
    }

    // -------------------------------------------------------------------------
    // Getters thread-safe
    // -------------------------------------------------------------------------
    public Perfil getPerfil() {
        synchronized (mPerfil) { return mPerfil; }
    }

    public List<InvSlot> getInventario() {
        synchronized (mInventario) { return new ArrayList<>(mInventario); }
    }

    public List<Veiculo> getVeiculos() {
        synchronized (mVeiculos) { return new ArrayList<>(mVeiculos); }
    }

    public Banco getBanco() {
        synchronized (mBanco) { return mBanco; }
    }

    public Org getOrg() {
        synchronized (mOrg) { return mOrg; }
    }

    public List<Notificacao> getNotificacoes() {
        synchronized (mNotifs) { return new ArrayList<>(mNotifs); }
    }

    public List<ChatMsg> getChatHistory() {
        synchronized (mChat) { return new ArrayList<>(mChat); }
    }

    public List<ItemChao> getItensChao() {
        synchronized (mItensChao) { return new ArrayList<>(mItensChao); }
    }

    public boolean isLogado() { return mLogado; }

    public String getLastErrorMsg() { return mLastErrorMsg; }
    private String mLastErrorMsg = "";

    // -------------------------------------------------------------------------
    // Reset (ao desconectar)
    // -------------------------------------------------------------------------
    public void reset() {
        synchronized (mPerfil)    { mPerfil.nick = ""; mPerfil.dinheiro = 0; mPerfil.level = 0; }
        synchronized (mInventario){ mInventario.clear(); }
        synchronized (mVeiculos)  { mVeiculos.clear(); }
        synchronized (mBanco)     { mBanco.saldo = 0; }
        synchronized (mOrg)       { mOrg.id = 0; mOrg.nome = "Nenhuma"; }
        synchronized (mNotifs)    { mNotifs.clear(); }
        synchronized (mChat)      { mChat.clear(); }
        synchronized (mItensChao) { mItensChao.clear(); }
        mLogado = false;
        notifyListeners("reset");
    }
}
