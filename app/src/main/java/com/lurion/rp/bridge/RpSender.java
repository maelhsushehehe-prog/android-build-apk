package com.nexion.online.bridge;

import android.util.Log;

/**
 * RpSender — Envia comandos do APK para o servidor SA-MP.
 *
 * O protocolo SA-MP não permite injetar pacotes diretamente do Java.
 * A única via legítima é via código nativo (C++) que já existe no APK.
 *
 * Estratégia: o RpSender chama o método nativo sendSampCommand() que
 * por sua vez chama CNetGame::SendChatCommand() internamente,
 * enviando "/!rp cmd=XXXX&params=YYYY" para o servidor.
 *
 * O filterscript RP_Bridge.pwn intercepta esse comando em
 * OnPlayerCommandText e processa sem exibir para o jogador.
 */
public class RpSender {

    private static final String TAG = "RpSender";

    /** Prefixo de comando RP reconhecido pelo filterscript */
    private static final String CMD_PREFIX = "/!rp ";

    // -------------------------------------------------------------------------
    // Singleton
    // -------------------------------------------------------------------------
    private static volatile RpSender sInstance;

    public static RpSender getInstance() {
        if (sInstance == null) {
            synchronized (RpSender.class) {
                if (sInstance == null) sInstance = new RpSender();
            }
        }
        return sInstance;
    }

    private RpSender() {}

    // -------------------------------------------------------------------------
    // JNI nativa declarada em main.cpp / SAMP.java
    // Assinatura: void nativeSendChatCommand(String cmd)
    // -------------------------------------------------------------------------
    /** Referência ao método nativo injetado pelo SAMP.java */
    private volatile NativeCommandSender mNativeSender;

    public interface NativeCommandSender {
        /** Envia o texto como se fosse um comando digitado pelo jogador */
        void sendCommand(String fullCmd);
    }

    public void setNativeSender(NativeCommandSender s) {
        mNativeSender = s;
    }

    // -------------------------------------------------------------------------
    // API pública
    // -------------------------------------------------------------------------

    /**
     * Envia um comando RP para o servidor.
     *
     * @param cmd    ex: "BANCO_SAQUE"
     * @param params ex: "valor=500"  (pode ser vazio)
     *
     * Resultado no servidor:   /!rp cmd=BANCO_SAQUE&valor=500
     */
    public void sendCmd(String cmd, String params) {
        if (cmd == null || cmd.isEmpty()) return;

        StringBuilder sb = new StringBuilder(CMD_PREFIX);
        sb.append("cmd=").append(cmd);
        if (params != null && !params.isEmpty()) {
            sb.append("&").append(params);
        }

        String fullCmd = sb.toString();
        Log.d(TAG, "sendCmd → " + fullCmd);
        dispatch(fullCmd);
    }

    /**
     * Envia mensagem de chat RP (mostra para todos como "[CHAT] nick: msg")
     */
    public void sendChat(String msg) {
        if (msg == null || msg.trim().isEmpty()) return;
        sendCmd("CHAT", "msg=" + msg.trim());
    }

    // -------------------------------------------------------------------------
    // Despacha para o nativo
    // -------------------------------------------------------------------------
    private void dispatch(String fullCmd) {
        NativeCommandSender ns = mNativeSender;
        if (ns != null) {
            try {
                ns.sendCommand(fullCmd);
            } catch (Exception e) {
                Log.e(TAG, "dispatch nativo falhou: " + e.getMessage());
            }
        } else {
            Log.w(TAG, "NativeCommandSender não configurado. Cmd ignorado: " + fullCmd);
        }
    }
}
