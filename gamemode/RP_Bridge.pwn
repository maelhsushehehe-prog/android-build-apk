// =============================================================================
//  RP_Bridge.pwn v2.2 — SA-MP 0.3.7 — Comunicacao bidirecional APK <-> GM
//
//  APK -> Servidor : /!rp cmd=NOME&param=val
//  Servidor -> APK : SendClientMessage(id, -1, "#RP#{...json...}")
// =============================================================================

#include <a_samp>
#include <sscanf2>

// -----------------------------------------------------------------------------
//  Configuracao
// -----------------------------------------------------------------------------
#define RP_PREFIX       "#RP#"
#define RP_CMD_PREFIX   "/!rp "
#define RP_CMD_LEN      5
#define ADMIN_MIN       1
#define SPAM_MS         500
#define JLEN            640
#define JLEN_L          1024
#define PLEN            2048

// Limite maximo de itens no chao simultaneamente
#define MAX_ITENS_CHAO  64
// Raio (unidades SA-MP) para notificar itens proximos ao jogador
#define ITENS_CHAO_RAIO 10.0

// Anti-spam e sessao
new gLastCmd[MAX_PLAYERS];
new gAdmin[MAX_PLAYERS];
new bool:gSessao[MAX_PLAYERS];

// ─── Estrutura de item no chao ────────────────────────────────────────────────
// Cada item jogado no chao fica aqui ate ser coletado ou expirar.
enum E_ITEM_CHAO
{
    ic_id,          // ID unico do drop (auto-incremento)
    ic_itemId,      // tipo de item (string guardada via id numerico / hash)
    ic_label[64],   // nome legivel
    ic_qtd,         // quantidade
    Float:ic_x,
    Float:ic_y,
    Float:ic_z,
    ic_dono         // playerid que jogou (-1 = sem dono)
}

new gItensChao[MAX_ITENS_CHAO][E_ITEM_CHAO];
new gItensChaoCount = 0;
new gItemChaoNextId = 1; // ID auto-incremento

// Forwards
forward SendPerfilToPlayer(playerid);
forward SendBancoToPlayer(playerid);
forward SendOrgToPlayer(playerid);
forward RpEnviarItensChaoProximos(playerid);
forward OnRpCriarPersonagem(playerid, slot, dadosJson[]);

// =============================================================================
//  CALLBACKS
// =============================================================================

// Hook universal: captura /!rp mesmo quando a GM principal nao repassa
// OnPlayerCommandText para o filterscript.
// INSTRUCAO: na sua GM principal, adicione na OnPlayerCommandText:
//   if(strval(cmdtext[1]) || cmdtext[1] == '!') return CallLocalFunction("RP_OnCmd","is",playerid,cmdtext);
// OU simplesmente coloque este filterscript ANTES da GM nas config do server.cfg

public OnFilterScriptInit()
{
    print("[RP_Bridge] Carregado v2.2 — porta 7803");
    print("[RP_Bridge] IMPORTANTE: certifique-se de que o filterscript esta listado");
    print("[RP_Bridge] ANTES da gamemode no server.cfg para receber OnPlayerCommandText.");
    return 1;
}

public OnFilterScriptExit()
{
    print("[RP_Bridge] Descarregado.");
    return 1;
}

public OnPlayerConnect(playerid)
{
    gAdmin[playerid]  = 0;
    gLastCmd[playerid] = 0;
    gSessao[playerid]  = false;
    return 1;
}

public OnPlayerDisconnect(playerid, reason)
{
    gSessao[playerid] = false;
    return 1;
}

public OnPlayerSpawn(playerid)
{
    SendPerfilToPlayer(playerid);
    SendBancoToPlayer(playerid);
    SendOrgToPlayer(playerid);
    RpEnviarInventario(playerid);
    RpEnviarItensChaoProximos(playerid);
    return 1;
}

// Envia itens proximos sempre que o jogador se atualiza (movimento)
// Throttlado pelo proprio SA-MP (OnPlayerUpdate ~30x/s) — adicionamos
// controle interno para nao spam: so reenvia se moveu mais de 2 unidades.
new Float:gUltPosX[MAX_PLAYERS], Float:gUltPosY[MAX_PLAYERS];

public OnPlayerUpdate(playerid)
{
    new Float:px, Float:py, Float:pz;
    GetPlayerPos(playerid, px, py, pz);
    new Float:dx = px - gUltPosX[playerid];
    new Float:dy = py - gUltPosY[playerid];
    if ((dx*dx + dy*dy) >= 4.0) // moveu >= 2 unidades
    {
        gUltPosX[playerid] = px;
        gUltPosY[playerid] = py;
        if (gItensChaoCount > 0)
            RpEnviarItensChaoProximos(playerid);
    }
    return 1;
}

// =============================================================================
//  INTERCEPTACAO DE COMANDOS DO APK
// =============================================================================

// Funcao publica chamavel pela GM principal:
//   CallLocalFunction("RP_OnCmd", "is", playerid, cmdtext);
// Retorna 1 se consumiu, 0 se nao era comando RP.
forward RP_OnCmd(playerid, cmdtext[]);
public RP_OnCmd(playerid, cmdtext[])
{
    return RpHandleCmd(playerid, cmdtext);
}

public OnPlayerCommandText(playerid, cmdtext[])
{
    return RpHandleCmd(playerid, cmdtext);
}

stock RpHandleCmd(playerid, const cmdtext[])
{
    // --- Comandos admin diretos ---
    if (strcmp(cmdtext, "/setgrana", true, 9) == 0)
        return CmdSetGrana(playerid, cmdtext);

    if (strcmp(cmdtext, "/rpstatus", true) == 0)
        return CmdRpStatus(playerid);

    if (strcmp(cmdtext, "/rp_send", true, 8) == 0)
        return CmdRpSend(playerid, cmdtext);

    // --- Comandos do APK (/!rp ...) ---
    // Verifica se o comando começa exatamente com "/!rp "
    if (strcmp(cmdtext, "/!rp ", true, 5) != 0)
        return 0;

    new tick = GetTickCount();
    if ((tick - gLastCmd[playerid]) < SPAM_MS)
    {
        // CRIAR_PERSONAGEM e SELECIONAR_PERSONAGEM nunca sao bloqueados por anti-spam
        new tmpCmd[64];
        strmid(tmpCmd, cmdtext, RP_CMD_LEN, strlen(cmdtext), 64);
        new tmpName[64];
        RpGetParam(tmpCmd, "cmd", tmpName, 64);
        if (strcmp(tmpName, "CRIAR_PERSONAGEM",     true) != 0 &&
            strcmp(tmpName, "SELECIONAR_PERSONAGEM", true) != 0)
            return 1;
    }
    gLastCmd[playerid] = tick;

    new params[PLEN];
    strmid(params, cmdtext, RP_CMD_LEN, strlen(cmdtext), PLEN);

    new cmdName[64];
    if (!RpGetParam(params, "cmd", cmdName, 64))
    {
        printf("[RP_Bridge] malformado pid=%d: %s", playerid, cmdtext);
        return 1;
    }

    RpRoute(playerid, cmdName, params);
    return 1;
}

// =============================================================================
//  ROTEADOR
// =============================================================================

stock RpRoute(playerid, const cmdName[], const params[])
{
    new tmp[64];

    if (strcmp(cmdName, "GET_DATA", true) == 0)
    {
        SendPerfilToPlayer(playerid);
        SendBancoToPlayer(playerid);
        SendOrgToPlayer(playerid);
        return;
    }

    if (strcmp(cmdName, "GET_PERFIL", true) == 0)
    {
        SendPerfilToPlayer(playerid);
        return;
    }

    if (strcmp(cmdName, "BANCO_SAQUE", true) == 0)
    {
        RpGetParam(params, "valor", tmp, 64);
        RpBancoSaque(playerid, strval(tmp));
        return;
    }

    if (strcmp(cmdName, "BANCO_DEP", true) == 0)
    {
        RpGetParam(params, "valor", tmp, 64);
        RpBancoDep(playerid, strval(tmp));
        return;
    }

    if (strcmp(cmdName, "CHAT", true) == 0)
    {
        new msg[192];
        RpGetParam(params, "msg", msg, 192);
        RpChat(playerid, msg);
        return;
    }

    if (strcmp(cmdName, "NOTIF_ACK", true) == 0)
    {
        RpGetParam(params, "idx", tmp, 64);
        printf("[RP_Bridge] NOTIF_ACK pid=%d idx=%s", playerid, tmp);
        return;
    }

    if (strcmp(cmdName, "LOGIN", true) == 0)
    {
        gSessao[playerid] = true;
        SendPerfilToPlayer(playerid);
        SendBancoToPlayer(playerid);
        SendOrgToPlayer(playerid);
        return;
    }

    if (strcmp(cmdName, "REGISTRO", true) == 0)
    {
        gSessao[playerid] = true;
        SendPerfilToPlayer(playerid);
        return;
    }

    if (strcmp(cmdName, "CELULAR_ABRIR", true) == 0)
    {
        RpSendEvent(playerid, "celular", "{\"acao\":\"abrir\"}");
        return;
    }

    if (strcmp(cmdName, "CELULAR_FECHAR", true) == 0)
    {
        RpSendEvent(playerid, "celular", "{\"acao\":\"fechar\"}");
        return;
    }

    if (strcmp(cmdName, "CELULAR_MSG", true) == 0)
    {
        new destStr[16], msg[256];
        RpGetParam(params, "dest", destStr, 16);
        RpGetParam(params, "msg",  msg, 256);
        RpCelularMsg(playerid, strval(destStr), msg);
        return;
    }

    if (strcmp(cmdName, "EVENTO", true) == 0)
    {
        new tipo[64], dados[256];
        RpGetParam(params, "tipo",  tipo,  64);
        RpGetParam(params, "dados", dados, 256);
        printf("[RP_Bridge] EVENTO pid=%d tipo=%s dados=%s", playerid, tipo, dados);
        CallLocalFunction("OnRpBridgeEvent", "iss", playerid, tipo, dados);
        return;
    }

    if (strcmp(cmdName, "GET_INVENTARIO", true) == 0)
    {
        RpEnviarInventario(playerid);
        return;
    }

    if (strcmp(cmdName, "CRIAR_PERSONAGEM", true) == 0)
    {
        RpCriarPersonagem(playerid, params);
        return;
    }

    if (strcmp(cmdName, "SELECIONAR_PERSONAGEM", true) == 0)
    {
        RpSelecionarPersonagem(playerid, params);
        return;
    }

    if (strcmp(cmdName, "GET_ITENS_CHAO", true) == 0)
    {
        RpEnviarItensChaoProximos(playerid);
        return;
    }

    if (strcmp(cmdName, "INV_ACTION", true) == 0)
    {
        new evento[32], dados[512];
        RpGetParam(params, "evento", evento, 32);
        RpGetParam(params, "dados",  dados,  512);
        RpInvAction(playerid, evento, dados);
        return;
    }

    printf("[RP_Bridge] cmd desconhecido '%s' pid=%d", cmdName, playerid);
}

// =============================================================================
//  COMANDOS ADMIN
// =============================================================================

stock CmdSetGrana(playerid, const cmdtext[])
{
    if (gAdmin[playerid] < ADMIN_MIN)
    {
        SendClientMessage(playerid, 0xFF0000FF, "[RP] Sem permissao.");
        return 1;
    }
    new targetId, valor, rest[64];
    strmid(rest, cmdtext, 10, strlen(cmdtext), 64);
    if (sscanf(rest, "ii", targetId, valor))
    {
        SendClientMessage(playerid, 0xFFFFFFFF, "Uso: /setgrana [id] [valor]");
        return 1;
    }
    if (!IsPlayerConnected(targetId))
    {
        SendClientMessage(playerid, 0xFF0000FF, "[RP] Jogador nao encontrado.");
        return 1;
    }
    if (valor < 0 || valor > 2000000000)
    {
        SendClientMessage(playerid, 0xFF0000FF, "[RP] Valor invalido.");
        return 1;
    }
    ResetPlayerMoney(targetId);
    GivePlayerMoney(targetId, valor);

    new adminName[MAX_PLAYER_NAME], targetName[MAX_PLAYER_NAME], msg[128];
    GetPlayerName(playerid, adminName, MAX_PLAYER_NAME);
    GetPlayerName(targetId, targetName, MAX_PLAYER_NAME);

    format(msg, 128, "[ADMIN] %s definiu seu dinheiro para R$ %d.", adminName, valor);
    SendClientMessage(targetId, 0x00FF00FF, msg);

    format(msg, 128, "[ADMIN] Grana de %s (ID:%d) -> R$ %d.", targetName, targetId, valor);
    SendClientMessage(playerid, 0x00FF00FF, msg);

    printf("[RP_Bridge] setgrana admin=%s(%d) alvo=%s(%d) val=%d",
        adminName, playerid, targetName, targetId, valor);

    SendPerfilToPlayer(targetId);
    return 1;
}

stock CmdRpStatus(playerid)
{
    if (gAdmin[playerid] < ADMIN_MIN)
    {
        SendClientMessage(playerid, 0xFF0000FF, "[RP] Sem permissao.");
        return 1;
    }
    SendClientMessage(playerid, 0x00FF00FF, "[RP_Bridge] ATIVO v2.1 | porta 7803");
    SendClientMessage(playerid, 0xFFFFFFFF, "[RP_Bridge] APK->Srv: /!rp cmd=X | Srv->APK: #RP#{json}");
    new msg[64];
    format(msg, 64, "[RP_Bridge] Sua sessao: %s", gSessao[playerid] ? "ATIVA" : "INATIVA");
    SendClientMessage(playerid, 0xCCCCCCFF, msg);
    return 1;
}

stock CmdRpSend(playerid, const cmdtext[])
{
    if (gAdmin[playerid] < ADMIN_MIN)
    {
        SendClientMessage(playerid, 0xFF0000FF, "[RP] Sem permissao.");
        return 1;
    }
    new targetId, tipo[64], dados[256], rest[384];
    strmid(rest, cmdtext, 9, strlen(cmdtext), 384);
    if (sscanf(rest, "iss", targetId, tipo, dados))
    {
        SendClientMessage(playerid, 0xFFFFFFFF, "Uso: /rp_send [id] [tipo] [dados_json]");
        return 1;
    }
    if (!IsPlayerConnected(targetId))
    {
        SendClientMessage(playerid, 0xFF0000FF, "[RP] Jogador nao encontrado.");
        return 1;
    }
    RpSendEvent(targetId, tipo, dados);
    new msg[64];
    format(msg, 64, "[RP] Evento '%s' enviado para id %d.", tipo, targetId);
    SendClientMessage(playerid, 0x00FF00FF, msg);
    return 1;
}

// =============================================================================
//  ENVIO AO APK  (Servidor -> APK)
// =============================================================================

public SendPerfilToPlayer(playerid)
{
    if (!IsPlayerConnected(playerid)) return 0;
    new nick[MAX_PLAYER_NAME];
    GetPlayerName(playerid, nick, MAX_PLAYER_NAME);
    new Float:hp, Float:arm;
    GetPlayerHealth(playerid, hp);
    GetPlayerArmour(playerid, arm);
    new money = GetPlayerMoney(playerid);
    new score = GetPlayerScore(playerid);
    new skin  = GetPlayerSkin(playerid);
    new ihp   = floatround(hp,  floatround_round);
    new iarm  = floatround(arm, floatround_round);
    new json[JLEN_L];
    json = "#RP#";
    new tmp[256];
    format(tmp, 256, "{\"t\":\"perfil\",\"nick\":\"%s\",\"dinheiro\":%d,\"level\":%d,", nick, money, score);
    strcat(json, tmp, JLEN_L);
    format(tmp, 256, "\"vip\":0,\"kills\":0,\"mortes\":0,\"sexo\":1,");
    strcat(json, tmp, JLEN_L);
    format(tmp, 256, "\"skin\":%d,\"hp\":%d,\"armour\":%d,\"pid\":%d}", skin, ihp, iarm, playerid);
    strcat(json, tmp, JLEN_L);
    SendClientMessage(playerid, -1, json);
    return 1;
}

public SendBancoToPlayer(playerid)
{
    if (!IsPlayerConnected(playerid)) return 0;
    new money = GetPlayerMoney(playerid);
    new json[JLEN];
    format(json, JLEN, "#RP#{\"t\":\"banco\",\"conta\":%d,\"saldo\":0,\"dinheiro\":%d}", playerid, money);
    SendClientMessage(playerid, -1, json);
    return 1;
}

public SendOrgToPlayer(playerid)
{
    if (!IsPlayerConnected(playerid)) return 0;
    SendClientMessage(playerid, -1, "#RP#{\"t\":\"org\",\"id\":0,\"nome\":\"Nenhuma\",\"cargo\":0,\"cargoNome\":\"Civil\"}");
    return 1;
}

stock RpSendNotif(playerid, idx, const msg[])
{
    if (!IsPlayerConnected(playerid)) return;
    new safe[192], json[JLEN];
    RpEscape(msg, safe, 192);
    format(json, JLEN, "#RP#{\"t\":\"notifs\",\"lista\":[{\"idx\":%d,\"msg\":\"%s\"}]}", idx, safe);
    SendClientMessage(playerid, -1, json);
}

stock RpSendErro(playerid, const msg[])
{
    if (!IsPlayerConnected(playerid)) return;
    new safe[192], json[JLEN];
    RpEscape(msg, safe, 192);
    format(json, JLEN, "#RP#{\"t\":\"erro\",\"msg\":\"%s\"}", safe);
    SendClientMessage(playerid, -1, json);
}

// Evento generico — aceita qualquer tipo e qualquer json de dados
stock RpSendEvent(playerid, const tipo[], const dadosJson[])
{
    if (!IsPlayerConnected(playerid)) return;
    new json[JLEN_L];
    format(json, JLEN_L, "#RP#{\"t\":\"evento\",\"tipo\":\"%s\",\"pid\":%d,\"dados\":%s}", tipo, playerid, dadosJson);
    SendClientMessage(playerid, -1, json);
}

// Mensagem de celular entre jogadores
stock RpCelularEnviar(playerid, destPid, const nick[], const msg[])
{
    if (!IsPlayerConnected(destPid)) return;
    new safemsg[256], safenick[64], dados[512], json[JLEN_L];
    RpEscape(msg,  safemsg,  256);
    RpEscape(nick, safenick, 64);
    format(dados, 512, "{\"de\":%d,\"nick\":\"%s\",\"msg\":\"%s\"}", playerid, safenick, safemsg);
    format(json, JLEN_L, "#RP#{\"t\":\"evento\",\"tipo\":\"celular_msg\",\"pid\":%d,\"dados\":%s}", destPid, dados);
    SendClientMessage(destPid, -1, json);
}

// =============================================================================
//  PROCESSAMENTO DE ACOES
// =============================================================================

stock RpBancoSaque(playerid, valor)
{
    if (valor <= 0) { RpSendErro(playerid, "Valor invalido."); return; }
    if (valor > GetPlayerMoney(playerid)) { RpSendErro(playerid, "Saldo insuficiente."); return; }
    GivePlayerMoney(playerid, -valor);
    SendPerfilToPlayer(playerid);
    SendBancoToPlayer(playerid);
    new msg[64];
    format(msg, 64, "Saque de R$ %d realizado.", valor);
    RpSendNotif(playerid, 1, msg);
    printf("[RP_Bridge] Saque pid=%d val=%d", playerid, valor);
}

stock RpBancoDep(playerid, valor)
{
    if (valor <= 0) { RpSendErro(playerid, "Valor invalido."); return; }
    if (valor > GetPlayerMoney(playerid)) { RpSendErro(playerid, "Saldo insuficiente."); return; }
    GivePlayerMoney(playerid, -valor);
    SendPerfilToPlayer(playerid);
    SendBancoToPlayer(playerid);
    new msg[64];
    format(msg, 64, "Deposito de R$ %d realizado.", valor);
    RpSendNotif(playerid, 2, msg);
    printf("[RP_Bridge] Deposito pid=%d val=%d", playerid, valor);
}

stock RpChat(playerid, const mensagem[])
{
    if (!strlen(mensagem)) return;
    new nick[MAX_PLAYER_NAME], out[256];
    GetPlayerName(playerid, nick, MAX_PLAYER_NAME);
    format(out, 256, "[APK] %s: %s", nick, mensagem);
    SendClientMessageToAll(0xFFFFFFFF, out);
}

stock RpCelularMsg(playerid, destPid, const msg[])
{
    if (!IsPlayerConnected(destPid))
    {
        RpSendErro(playerid, "Destinatario nao conectado.");
        return;
    }
    new nick[MAX_PLAYER_NAME];
    GetPlayerName(playerid, nick, MAX_PLAYER_NAME);
    RpCelularEnviar(playerid, destPid, nick, msg);
    new conf[64];
    format(conf, 64, "Mensagem enviada para jogador %d.", destPid);
    RpSendNotif(playerid, 10, conf);
    printf("[RP_Bridge] CelularMsg de=%d para=%d", playerid, destPid);
}

// =============================================================================
//  INVENTÁRIO — equipa/desequipa arma e envia estado ao APK
// =============================================================================

/*
 * Envia o inventário atual do jogador para o APK.
 * O APK espera o formato:
 *   #RP#{"t":"inventario","hotbar":[...],"bag":[...],"ground":[]}
 *
 * Como este é um bridge simples sem sistema de inventário próprio,
 * enviamos a arma equipada na hotbar slot 1 e bag vazio.
 * Integre com o seu sistema de inventário substituindo esta função.
 */
stock RpEnviarInventario(playerid)
{
    if (!IsPlayerConnected(playerid)) return;

    // Detecta a arma na mão atual
    new weaponId = GetPlayerWeapon(playerid);
    new ammo     = GetPlayerAmmo(playerid);

    // Monta hotbar: slot 1 = arma na mão (se houver)
    new hotbarJson[256];
    if (weaponId > 0 && ammo > 0)
        format(hotbarJson, 256, "[{\"slot\":1,\"item\":\"weapon_%d\",\"amount\":%d,\"weapon\":%d}]", weaponId, ammo, weaponId);
    else
        hotbarJson = "[]";

    new json[JLEN_L];
    format(json, JLEN_L,
        "#RP#{\"t\":\"inventario\",\"hotbar\":%s,\"bag\":[],\"ground\":[],\"maxWeight\":100,\"items\":{}}",
        hotbarJson);
    SendClientMessage(playerid, -1, json);
    printf("[RP_Bridge] inventario enviado pid=%d weapon=%d ammo=%d", playerid, weaponId, ammo);
}

/*
 * Envia a lista de itens no chao proximos ao jogador (raio ITENS_CHAO_RAIO).
 * O APK espera: #RP#{"t":"itens_chao","lista":[...]}
 * Cada entrada: {"id":N,"item":"xxx","label":"yyy","qtd":N,"x":f,"y":f,"z":f}
 */
stock RpEnviarItensChaoProximos(playerid)
{
    if (!IsPlayerConnected(playerid)) return;
    if (gItensChaoCount == 0)
    {
        // lista vazia — limpa indicadores no APK
        SendClientMessage(playerid, -1, "#RP#{\"t\":\"itens_chao\",\"lista\":[]}");
        return;
    }

    new Float:px, Float:py, Float:pz;
    GetPlayerPos(playerid, px, py, pz);

    // Monta o JSON da lista (2 KB de buffer)
    new lista[2048];
    lista = "";
    new count = 0;

    for (new i = 0; i < gItensChaoCount; i++)
    {
        new Float:dx = gItensChao[i][ic_x] - px;
        new Float:dy = gItensChao[i][ic_y] - py;
        new Float:dz = gItensChao[i][ic_z] - pz;
        new Float:dist = floatsqroot(dx*dx + dy*dy + dz*dz);

        if (dist <= ITENS_CHAO_RAIO)
        {
            new entry[256];
            new safeLabel[64];
            RpEscape(gItensChao[i][ic_label], safeLabel, 64);
            format(entry, 256,
                "%s{\"id\":%d,\"item\":\"%d\",\"label\":\"%s\",\"qtd\":%d,\"x\":%.2f,\"y\":%.2f,\"z\":%.2f}",
                count > 0 ? "," : "",
                gItensChao[i][ic_id],
                gItensChao[i][ic_itemId],
                safeLabel,
                gItensChao[i][ic_qtd],
                gItensChao[i][ic_x],
                gItensChao[i][ic_y],
                gItensChao[i][ic_z]
            );
            strcat(lista, entry, 2048);
            count++;
        }
    }

    new json[JLEN_L];
    format(json, JLEN_L, "#RP#{\"t\":\"itens_chao\",\"lista\":[%s]}", lista);
    SendClientMessage(playerid, -1, json);
    printf("[RP_Bridge] itens_chao enviados pid=%d count=%d", playerid, count);
}

/*
 * Processa ação do inventário vinda do APK.
 * evento: "use", "move", "send", "trash", "hotbar_sync"
 * dados:  JSON com os detalhes da ação (URL-decoded pelo Android)
 *
 * Para "use" na hotbar: equipa a arma (weapon > 0) ou desequipa (weapon = 0).
 * Para "move": apenas loga — integre com seu sistema de inventário.
 */
stock RpInvAction(playerid, const evento[], const dados[])
{
    if (!IsPlayerConnected(playerid)) return;

    printf("[RP_Bridge] INV_ACTION pid=%d evento=%s dados=%s", playerid, evento, dados);

    // --- Equipar / desequipar arma da hotbar ---
    if (strcmp(evento, "use", true) == 0 || strcmp(evento, "remove", true) == 0 || strcmp(evento, "unequip", true) == 0)
    {
        // Extrai "weapon" do JSON simples: procura "weapon":N
        new weaponStr[16];
        new weaponVal = 0;

        // Busca "weapon":N no JSON
        new searchKey[] = "\"weapon\":";
        new pos = strfind(dados, searchKey, true);
        if (pos != -1)
        {
            pos += strlen(searchKey);
            new iw = 0;
            while (dados[pos] != ',' && dados[pos] != '}' && dados[pos] != '\0' && iw < 15)
                weaponStr[iw++] = dados[pos++];
            weaponStr[iw] = '\0';
            weaponVal = strval(weaponStr);
        }

        if (strcmp(evento, "unequip", true) == 0 || strcmp(evento, "remove", true) == 0)
            weaponVal = 0; // força desequipar

        if (weaponVal > 0)
        {
            // Equipa a arma — mantém a munição atual
            new ammo = GetPlayerAmmo(playerid);
            if (ammo <= 0) ammo = 1; // garante ao menos 1 bala
            SetPlayerArmedWeapon(playerid, weaponVal);
            printf("[RP_Bridge] EQUIPAR pid=%d weapon=%d ammo=%d", playerid, weaponVal, ammo);
        }
        else
        {
            // Desequipa — volta para punhos (weapon 0)
            SetPlayerArmedWeapon(playerid, 0);
            printf("[RP_Bridge] DESEQUIPAR pid=%d", playerid);
        }

        // Confirma estado de volta ao APK
        RpEnviarInventario(playerid);
        return;
    }

    // --- Jogar item no chao ---
    if (strcmp(evento, "drop", true) == 0)
    {
        printf("[RP_Bridge] DROP pid=%d dados=%s", playerid, dados);

        // Extrai campos do JSON: "item":"xxx", "amount":N, "label":"yyy"
        new itemStr[64], labelStr[64], amountStr[16];
        new qtdVal = 1;

        // item (pode ser string como "weapon_22" ou numero)
        new sItem[] = "\"item\":\"";
        new posItem = strfind(dados, sItem, true);
        if (posItem != -1)
        {
            posItem += strlen(sItem);
            new ii = 0;
            while (dados[posItem] != '"' && dados[posItem] != '\0' && ii < 63)
                itemStr[ii++] = dados[posItem++];
            itemStr[ii] = '\0';
        }

        // amount
        new sAmt[] = "\"amount\":";
        new posAmt = strfind(dados, sAmt, true);
        if (posAmt != -1)
        {
            posAmt += strlen(sAmt);
            new ia = 0;
            while (dados[posAmt] >= '0' && dados[posAmt] <= '9' && ia < 15)
                amountStr[ia++] = dados[posAmt++];
            amountStr[ia] = '\0';
            qtdVal = strval(amountStr);
            if (qtdVal <= 0) qtdVal = 1;
        }

        // label
        new sLabel[] = "\"label\":\"";
        new posLabel = strfind(dados, sLabel, true);
        if (posLabel != -1)
        {
            posLabel += strlen(sLabel);
            new il = 0;
            while (dados[posLabel] != '"' && dados[posLabel] != '\0' && il < 63)
                labelStr[il++] = dados[posLabel++];
            labelStr[il] = '\0';
        }
        else
        {
            // sem label: usa o id do item
            strcat(labelStr, itemStr, 64);
        }

        // Posicao do jogador
        new Float:px, Float:py, Float:pz;
        GetPlayerPos(playerid, px, py, pz);

        // Adiciona ao array global de itens no chao
        if (gItensChaoCount < MAX_ITENS_CHAO)
        {
            new idx = gItensChaoCount;
            gItensChao[idx][ic_id]    = gItemChaoNextId++;
            // itemId: para itens "weapon_N" extrai o N, outros usam hash simples
            gItensChao[idx][ic_itemId] = strval(itemStr); // 0 para strings nao-numericas
            strcat(gItensChao[idx][ic_label], labelStr, 64);
            gItensChao[idx][ic_qtd]   = qtdVal;
            gItensChao[idx][ic_x]     = px;
            gItensChao[idx][ic_y]     = py;
            gItensChao[idx][ic_z]     = pz;
            gItensChao[idx][ic_dono]  = playerid;
            gItensChaoCount++;
            printf("[RP_Bridge] item_chao id=%d label=%s qtd=%d x=%.1f y=%.1f z=%.1f",
                gItensChao[idx][ic_id], labelStr, qtdVal, px, py, pz);
        }
        else
        {
            printf("[RP_Bridge] DROP: array cheio (%d)", MAX_ITENS_CHAO);
        }

        // Envia inventario atualizado (sem o item jogado) + lista de itens proximos
        RpEnviarInventario(playerid);
        RpEnviarItensChaoProximos(playerid);

        // Notifica a GM para integracao customizada
        CallLocalFunction("OnRpInvMove", "iss", playerid, evento, dados);
        return;
    }

    // --- Pegar item do chao ---
    if (strcmp(evento, "pick_up", true) == 0)
    {
        printf("[RP_Bridge] PICK_UP pid=%d dados=%s", playerid, dados);

        // Extrai "drop_id":N
        new sDropId[] = "\"drop_id\":";
        new pos2 = strfind(dados, sDropId, true);
        new dropId = -1;
        if (pos2 != -1)
        {
            pos2 += strlen(sDropId);
            new idStr[16], id2 = 0;
            while (dados[pos2] >= '0' && dados[pos2] <= '9' && id2 < 15)
                idStr[id2++] = dados[pos2++];
            idStr[id2] = '\0';
            dropId = strval(idStr);
        }

        if (dropId > 0)
        {
            // Remove do array
            for (new k = 0; k < gItensChaoCount; k++)
            {
                if (gItensChao[k][ic_id] == dropId)
                {
                    // Desloca os posteriores
                    for (new m = k; m < gItensChaoCount - 1; m++)
                    {
                        gItensChao[m][ic_id]    = gItensChao[m+1][ic_id];
                        gItensChao[m][ic_itemId]= gItensChao[m+1][ic_itemId];
                        strmid(gItensChao[m][ic_label], gItensChao[m+1][ic_label], 0, 64, 64);
                        gItensChao[m][ic_qtd]   = gItensChao[m+1][ic_qtd];
                        gItensChao[m][ic_x]     = gItensChao[m+1][ic_x];
                        gItensChao[m][ic_y]     = gItensChao[m+1][ic_y];
                        gItensChao[m][ic_z]     = gItensChao[m+1][ic_z];
                        gItensChao[m][ic_dono]  = gItensChao[m+1][ic_dono];
                    }
                    gItensChaoCount--;
                    printf("[RP_Bridge] pick_up: removido drop_id=%d", dropId);
                    break;
                }
            }
        }

        // Reenvia inventario e lista do chao atualizados
        RpEnviarInventario(playerid);
        RpEnviarItensChaoProximos(playerid);
        CallLocalFunction("OnRpInvMove", "iss", playerid, evento, dados);
        return;
    }

    // --- Mover item ---
    if (strcmp(evento, "move", true) == 0)
    {
        // Loga a movimentação — integre com seu inventário aqui
        printf("[RP_Bridge] MOVE pid=%d dados=%s", playerid, dados);
        CallLocalFunction("OnRpInvMove", "iss", playerid, evento, dados);
        return;
    }

    // --- Descartar item ---
    if (strcmp(evento, "trash", true) == 0)
    {
        printf("[RP_Bridge] TRASH pid=%d dados=%s", playerid, dados);
        CallLocalFunction("OnRpInvMove", "iss", playerid, evento, dados);
        return;
    }

    // --- Sync hotbar (inventário notifica mudança na hotbar) ---
    if (strcmp(evento, "hotbar_sync", true) == 0)
    {
        printf("[RP_Bridge] HOTBAR_SYNC pid=%d", playerid);
        return;
    }

    // Evento desconhecido — repassa para a GM via callback
    CallLocalFunction("OnRpInvMove", "iss", playerid, evento, dados);
}

// =============================================================================
//  CRIAÇÃO DE PERSONAGEM
// =============================================================================

/*
 * Chamado pelo APK quando o jogador finaliza a tela de criação.
 * params contém: slot=N&dados={json}
 *
 * O que faz:
 *   1. Marca sessão como ativa
 *   2. Spawna o jogador (SetSpawnInfo + SpawnPlayer)
 *   3. Envia perfil/banco/org/inventário ao APK (preenche a HUD)
 *   4. Notifica a GM via callback OnRpCriarPersonagem para integrações externas
 */
stock RpCriarPersonagem(playerid, const params[])
{
    if (!IsPlayerConnected(playerid)) return;

    new slotStr[8];
    RpGetParam(params, "slot", slotStr, 8);
    new slot = strval(slotStr);
    if (slot <= 0) slot = 1;

    printf("[RP_Bridge] CRIAR_PERSONAGEM pid=%d slot=%d", playerid, slot);

    // ── Lê o JSON do arquivo salvo pelo Java ─────────────────────────────
    // Java salva em: /storage/emulated/0/Android/data/com.nexion.online/files/rp/criar_personagem.json
    // No servidor (Linux/Windows), o arquivo fica em: scriptfiles/rp/criar_personagem_<nick>.json
    // Como o servidor nao acessa o storage do celular diretamente,
    // a GM recebe o JSON via CallLocalFunction passando so o slot,
    // e o Java envia o JSON por um segundo canal (arquivo ou evento separado).
    //
    // SOLUCAO SIMPLES: a GM usa o nick do jogador para montar o nome do arquivo
    // que o servidor pode ler de um diretorio compartilhado, OU
    // usa o evento EVENTO com tipo=criar_personagem_dados para passar o JSON
    // em multiplas mensagens menores.
    //
    // Por ora: manda o slot e usa nick para a GM criar o personagem com dados minimos,
    // depois o jogador pode editar. O JSON completo chegara via arquivo quando o
    // servidor e o celular compartilharem storage (modo local).

    // Marca sessão ativa
    gSessao[playerid] = true;

    // Cria string vazia de dados — a GM usara o nick para criar o personagem
    new dadosJson[64];
    new nick[MAX_PLAYER_NAME];
    GetPlayerName(playerid, nick, MAX_PLAYER_NAME);
    format(dadosJson, 64, "{\"nome\":\"%s\"}", nick);

    // ── Spawn do jogador ─────────────────────────────────────────────────
    // Posicao padrao de spawn para personagem novo (frente ao hospital LS).
    // Substitua pelas coordenadas do seu ponto de spawn.
    new Float:spawnX    =  1759.0;
    new Float:spawnY    = -1898.0;
    new Float:spawnZ    =    13.6;
    new Float:spawnAngle=     0.0;
    new spawnSkin       =      0; // skin padrao (CJ)

    // SetSpawnInfo e obrigatorio antes de SpawnPlayer para definir
    // onde e com qual skin o jogador vai nascer.
    SetSpawnInfo(playerid, 0, spawnSkin,
        spawnX, spawnY, spawnZ, spawnAngle,
        0, 0, 0, 0, 0, 0);
    SpawnPlayer(playerid);

    // Envia dados atualizados ao APK
    SendPerfilToPlayer(playerid);
    SendBancoToPlayer(playerid);
    SendOrgToPlayer(playerid);
    RpEnviarInventario(playerid);

    // Notifica a GM — permite integracao com sistemas externos (banco de dados, etc.)
    CallLocalFunction("OnRpCriarPersonagem", "iis", playerid, slot, dadosJson);
}

// =============================================================================
//  CALLBACK: OnRpCriarPersonagem
//  Chamado apos o jogador criar o personagem e ja ter dado spawn.
//  Adicione aqui logica extra: salvar no banco, dar dinheiro inicial, etc.
// =============================================================================
public OnRpCriarPersonagem(playerid, slot, dadosJson[])
{
    new nick[MAX_PLAYER_NAME];
    GetPlayerName(playerid, nick, MAX_PLAYER_NAME);
    printf("[RP_Bridge] Personagem criado: nick=%s slot=%d dados=%s", nick, slot, dadosJson);

    // Dinheiro inicial para personagem novo
    GivePlayerMoney(playerid, 5000);

    // Mensagem de boas-vindas no chat
    new msg[128];
    format(msg, 128, "* Bem-vindo ao servidor, %s! Seu personagem foi criado com sucesso.", nick);
    SendClientMessage(playerid, 0x00FF00FF, msg);

    // Atualiza o perfil com o dinheiro inicial
    SendPerfilToPlayer(playerid);
    SendBancoToPlayer(playerid);
    return 1;
}

// =============================================================================
//  SELEÇÃO DE PERSONAGEM
// =============================================================================

forward OnRpSelecionarPersonagem(playerid, slot);

/*
 * Chamado quando o jogador escolhe um slot já existente na tela de seleção.
 * Spawna o jogador na posição padrão (mesma usada na criação).
 * Para posições salvas por personagem, substitua pelas coordenadas do banco.
 */
stock RpSelecionarPersonagem(playerid, const params[])
{
    if (!IsPlayerConnected(playerid)) return;

    new slotStr[8];
    RpGetParam(params, "slot", slotStr, 8);
    new slot = strval(slotStr);
    if (slot <= 0) slot = 1;

    new nick[MAX_PLAYER_NAME];
    GetPlayerName(playerid, nick, MAX_PLAYER_NAME);
    printf("[RP_Bridge] SELECIONAR_PERSONAGEM pid=%d nick=%s slot=%d", playerid, nick, slot);

    // Marca sessao ativa
    gSessao[playerid] = true;

    // Posicao de spawn — substitua por coordenadas salvas do personagem
    new Float:spawnX    =  1759.0;
    new Float:spawnY    = -1898.0;
    new Float:spawnZ    =    13.6;
    new Float:spawnAngle=     0.0;
    new spawnSkin       =      0;

    SetSpawnInfo(playerid, 0, spawnSkin,
        spawnX, spawnY, spawnZ, spawnAngle,
        0, 0, 0, 0, 0, 0);
    SpawnPlayer(playerid);

    // Envia dados ao APK
    SendPerfilToPlayer(playerid);
    SendBancoToPlayer(playerid);
    SendOrgToPlayer(playerid);
    RpEnviarInventario(playerid);

    // Callback para integracao com GM externa
    CallLocalFunction("OnRpSelecionarPersonagem", "ii", playerid, slot);
}

public OnRpSelecionarPersonagem(playerid, slot)
{
    new nick[MAX_PLAYER_NAME];
    GetPlayerName(playerid, nick, MAX_PLAYER_NAME);
    printf("[RP_Bridge] Personagem selecionado: nick=%s slot=%d", nick, slot);

    new msg[128];
    format(msg, 128, "* Bem-vindo de volta, %s!", nick);
    SendClientMessage(playerid, 0x00FF00FF, msg);
    return 1;
}

// =============================================================================
//  UTILITARIOS
// =============================================================================

// Extrai valor de "chave=valor&..." — retorna 1 se encontrou
stock RpGetParam(const params[], const key[], dest[], maxLen)
{
    new search[68];
    format(search, 68, "%s=", key);
    new pos = strfind(params, search, true);
    if (pos == -1) return 0;
    pos += strlen(search);
    new i = 0, plen = strlen(params);
    while (pos < plen && params[pos] != '&' && i < maxLen - 1)
        dest[i++] = params[pos++];
    dest[i] = '\0';
    return 1;
}

// Escapa aspas duplas e barras para JSON valido
stock RpEscape(const input[], output[], maxLen)
{
    new i = 0, o = 0, n = strlen(input);
    while (i < n && o < maxLen - 2)
    {
        if (input[i] == '"' || input[i] == '\\')
            output[o++] = '\\';
        output[o++] = input[i++];
    }
    output[o] = '\0';
}

// Funcoes de admin level (use no CarregarDadosPlayer da GM)
stock SetPlayerAdminLevel(playerid, level)
{
    if (playerid >= 0 && playerid < MAX_PLAYERS)
        gAdmin[playerid] = level;
}

stock GetPlayerAdminLevel(playerid)
{
    if (playerid >= 0 && playerid < MAX_PLAYERS)
        return gAdmin[playerid];
    return 0;
}
