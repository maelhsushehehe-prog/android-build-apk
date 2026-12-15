package com.nexion.online.bridge;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.webkit.JavascriptInterface;

import com.nexion.online.bridge.RpDataBridge.Banco;
import com.nexion.online.bridge.RpDataBridge.InvSlot;
import com.nexion.online.bridge.RpDataBridge.Notificacao;
import com.nexion.online.bridge.RpDataBridge.Org;
import com.nexion.online.bridge.RpDataBridge.Perfil;
import com.nexion.online.bridge.RpDataBridge.Veiculo;
import com.nexion.online.bridge.RpDataBridge.ChatMsg;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.List;

/**
 * RpJsBridge — JavascriptInterface injetado no WebView/CEF.
 *
 * O HTML acessa via window.RpBridge.*
 *
 * Fluxo:
 *   JS → Java : window.RpBridge.sendCmd("BANCO_SAQUE", "valor=500")
 *   Java → JS : webView.evaluateJavascript("onRpEvent('banco', {...})", null)
 *
 * O APK usa RpSender para enviar comandos ao servidor SA-MP.
 */
public class RpJsBridge {

    private static final String TAG = "RpJsBridge";

    private final RpDataBridge mData;
    private final RpSender     mSender;
    private final Handler      mMain = new Handler(Looper.getMainLooper());

    /** Interface para o WebView/CEF chamar evaluateJavascript */
    public interface JsEvaluator {
        void eval(String js);
    }

    private volatile JsEvaluator mEvaluator;

    public RpJsBridge(Context ctx, RpSender sender) {
        mData   = RpDataBridge.getInstance();
        mSender = sender;

        // Escuta mudanças de dados e repassa ao JS
        mData.addListener(tipo -> mMain.post(() -> pushToJs(tipo)));
    }

    public void setEvaluator(JsEvaluator ev) {
        mEvaluator = ev;
    }

    // =========================================================================
    //  MÉTODOS EXPOSTOS AO JAVASCRIPT  (window.RpBridge.*)
    // =========================================================================

    /** Verifica se o jogador está logado no servidor RP */
    @JavascriptInterface
    public boolean isLogado() {
        return mData.isLogado();
    }

    // ---------- Perfil ----------

    /** Retorna JSON com dados do perfil */
    @JavascriptInterface
    public String getPerfil() {
        Perfil p = mData.getPerfil();
        try {
            JSONObject o = new JSONObject();
            o.put("nick",     p.nick);
            o.put("dinheiro", p.dinheiro);
            o.put("level",    p.level);
            o.put("vip",      p.vip);
            o.put("vipDias",  p.vipDias);
            o.put("kills",    p.kills);
            o.put("mortes",   p.mortes);
            o.put("tempo",    p.tempo);
            o.put("sexo",     p.sexo);
            o.put("skin",     p.skin);
            o.put("hp",       p.hp);
            o.put("armour",   p.armour);
            o.put("pid",      p.playerId);
            return o.toString();
        } catch (Exception e) {
            return "{}";
        }
    }

    /** Retorna só o nick */
    @JavascriptInterface
    public String getNick()      { return mData.getPerfil().nick; }

    /** Retorna dinheiro em cash */
    @JavascriptInterface
    public int getDinheiro()     { return mData.getPerfil().dinheiro; }

    /** Retorna level */
    @JavascriptInterface
    public int getLevel()        { return mData.getPerfil().level; }

    /** Retorna VIP (0=civil,1=bronze,2=prata,3=ouro) */
    @JavascriptInterface
    public int getVip()          { return mData.getPerfil().vip; }

    /** HP atual */
    @JavascriptInterface
    public float getHp()         { return mData.getPerfil().hp; }

    /** Colete atual */
    @JavascriptInterface
    public float getArmour()     { return mData.getPerfil().armour; }

    // ---------- Inventário ----------

    /** Retorna JSON array com slots do inventário [[itemId,qtd],...] */
    @JavascriptInterface
    public String getInventario() {
        List<InvSlot> slots = mData.getInventario();
        try {
            JSONArray arr = new JSONArray();
            for (InvSlot s : slots) {
                JSONArray sl = new JSONArray();
                sl.put(s.itemId);
                sl.put(s.qtd);
                arr.put(sl);
            }
            return arr.toString();
        } catch (Exception e) {
            return "[]";
        }
    }

    // ---------- Veículos ----------

    /** Retorna JSON array com veículos do jogador */
    @JavascriptInterface
    public String getVeiculos() {
        List<Veiculo> lista = mData.getVeiculos();
        try {
            JSONArray arr = new JSONArray();
            for (Veiculo v : lista) {
                JSONObject o = new JSONObject();
                o.put("model", v.model);
                o.put("placa", v.placa);
                arr.put(o);
            }
            return arr.toString();
        } catch (Exception e) {
            return "[]";
        }
    }

    // ---------- Banco ----------

    /** Retorna JSON com dados bancários */
    @JavascriptInterface
    public String getBanco() {
        Banco b = mData.getBanco();
        try {
            JSONObject o = new JSONObject();
            o.put("conta",    b.conta);
            o.put("saldo",    b.saldo);
            o.put("dinheiro", b.dinheiro);
            return o.toString();
        } catch (Exception e) {
            return "{}";
        }
    }

    // ---------- Organização ----------

    /** Retorna JSON com dados da organização */
    @JavascriptInterface
    public String getOrg() {
        Org g = mData.getOrg();
        try {
            JSONObject o = new JSONObject();
            o.put("id",        g.id);
            o.put("nome",      g.nome);
            o.put("cargo",     g.cargo);
            o.put("cargoNome", g.cargoNome);
            return o.toString();
        } catch (Exception e) {
            return "{}";
        }
    }

    // ---------- Notificações ----------

    /** Retorna JSON array de notificações pendentes */
    @JavascriptInterface
    public String getNotificacoes() {
        List<Notificacao> notifs = mData.getNotificacoes();
        try {
            JSONArray arr = new JSONArray();
            for (Notificacao n : notifs) {
                JSONObject o = new JSONObject();
                o.put("idx", n.idx);
                o.put("msg", n.msg);
                arr.put(o);
            }
            return arr.toString();
        } catch (Exception e) {
            return "[]";
        }
    }

    /** Marca notificação como lida (confirma para o servidor) */
    @JavascriptInterface
    public void ackNotificacao(int idx) {
        mSender.sendCmd("NOTIF_ACK", "idx=" + idx);
    }

    // ---------- Chat ----------

    /** Retorna JSON array com histórico de chat (últimas 100 msgs) */
    @JavascriptInterface
    public String getChatHistory() {
        List<ChatMsg> hist = mData.getChatHistory();
        try {
            JSONArray arr = new JSONArray();
            for (ChatMsg cm : hist) {
                JSONObject o = new JSONObject();
                o.put("pid",  cm.pid);
                o.put("nick", cm.nick);
                o.put("msg",  cm.msg);
                arr.put(o);
            }
            return arr.toString();
        } catch (Exception e) {
            return "[]";
        }
    }

    // =========================================================================
    //  AÇÕES DO JOGADOR  (JS → Servidor SA-MP)
    // =========================================================================

    /**
     * Envia um comando RP para o servidor.
     * Chamado pelo JS: window.RpBridge.sendCmd("BANCO_SAQUE","valor=500")
     *
     * @param cmd    nome do comando (ex: BANCO_SAQUE, BANCO_DEP, CHAT, NOTIF_ACK)
     * @param params parâmetros em query-string (ex: "valor=500")
     */
    @JavascriptInterface
    public void sendCmd(String cmd, String params) {
        if (cmd == null || cmd.isEmpty()) return;
        String full = params == null ? "" : params;
        mSender.sendCmd(cmd, full);
    }

    /**
     * Envia mensagem de chat RP.
     * Chamado pelo JS: window.RpBridge.sendChat("Oi galera")
     */
    @JavascriptInterface
    public void sendChat(String msg) {
        if (msg == null || msg.trim().isEmpty()) return;
        mSender.sendCmd("CHAT", "msg=" + msg.trim());
    }

    /**
     * Solicita atualização de todos os dados ao servidor.
     * Útil quando a tela RP abre e quer garantir dados frescos.
     */
    @JavascriptInterface
    public void requestUpdate() {
        mSender.sendCmd("GET_DATA", "");
    }

    /**
     * Solicita atualização só do perfil.
     */
    @JavascriptInterface
    public void requestPerfil() {
        mSender.sendCmd("GET_PERFIL", "");
    }

    /**
     * Operação bancária de saque.
     * window.RpBridge.bancoSaque(500)
     */
    @JavascriptInterface
    public void bancoSaque(int valor) {
        mSender.sendCmd("BANCO_SAQUE", "valor=" + valor);
    }

    /**
     * Operação bancária de depósito.
     * window.RpBridge.bancoDeposito(500)
     */
    @JavascriptInterface
    public void bancoDeposito(int valor) {
        mSender.sendCmd("BANCO_DEP", "valor=" + valor);
    }

    // =========================================================================
    //  PUSH JAVA → JS
    //  Chama onRpEvent(tipo, jsonString) no HTML
    // =========================================================================

    /** Chamado internamente quando os dados mudam — empurra ao JS */
    public void pushToJs(String tipo) {
        if (mEvaluator == null) return;
        String payload = buildPayload(tipo);
        String js = "if(typeof onRpEvent==='function'){onRpEvent('" + tipo + "'," + payload + ");}";
        mEvaluator.eval(js);
    }

    private String buildPayload(String tipo) {
        switch (tipo) {
            case "perfil":   return getPerfil();
            case "inv":      return getInventario();
            case "veiculos": return getVeiculos();
            case "banco":    return getBanco();
            case "org":      return getOrg();
            case "notifs":   return getNotificacoes();
            case "chat":     return getChatHistory();
            case "reset":    return "{}";
            default:         return "{}";
        }
    }
}
