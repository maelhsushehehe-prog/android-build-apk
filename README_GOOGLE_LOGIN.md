# Login Google + conta salva na nuvem

A abertura do APK e a tela de login Google (visual do `Google projeto.zip`,
adaptado a tela do jogador). Ao conectar com o Google, os personagens
(ate 4 slots) e o nick do jogador sao salvos na nuvem
(Firestore, documento `players/{uid}`). Se desinstalar e instalar de novo,
basta entrar com o mesmo e-mail Google que tudo volta.

## Falta cadastrar no Firebase (uma vez, na sua conta)

Projeto atual do `app/google-services.json`: **ssamp-f732f**
(app `com.nexion.online`).

1. [Firebase Console](https://console.firebase.google.com) → projeto
   **ssamp-f732f** → **Authentication** → **Sign-in method** →
   ativar **Google**.
2. **Firestore Database** → criar banco de dados (modo producao) →
   **Regras** → colar o conteudo de `firestore.rules` deste repositorio →
   Publicar.
3. **Configuracoes do projeto → Seus apps → com.nexion.online** →
   **Adicionar impressao digital (SHA-1)**:
   - Chave de debug usada nos APKs gerados neste celular:
     `78:DE:0C:D8:1E:DF:EE:20:44:72:E7:98:9F:51:E5:F0:4A:CA:EE:A7`
     (SHA-256: `74:6B:01:23:BA:15:EE:DC:E3:1D:01:49:CA:BF:5B:05:2A:75:DA:B1:CF:4B:3E:3A:D3:F3:E5:0C:B6:7C:97:03`)
   - Se o APK final for assinado com outra chave (ex.: a do seu PC, cujo
     SHA-1 `9E:82:65:F6:73:50:45:70:A1:93:37:F1:AB:8B:74:7C:8C:FF:F3:90`
     ja esta no `google-services.json`), adicione o SHA-1 **dessa** chave
     tambem. Cada chave de assinatura precisa da sua impressao cadastrada.
   - Depois de adicionar, baixe o novo `google-services.json` e substitua
     o de `app/google-services.json` (se o Console gerar outro, use o novo).

Sem o passo 3, o seletor de conta abre mas o login volta com erro
`DEVELOPER_ERROR (10)` — e protecao do proprio Google contra chave
nao cadastrada, nao bug da tela.

## Como funciona no app

- `GoogleLoginActivity` (launcher): tela do ZIP adaptada (paisagem,
  fullscreen, sem largura fixa estourando, avatar/nome/e-mail sem corte).
- Botao "Conecte-se com o Google" → selecao de conta do Google →
  Firebase Auth com o ID token.
- `PlayerAccountCloud`: primeiro login sobe personagens/nick locais;
  logins seguintes restauram da nuvem; salvar/atualizar/apagar personagem
  no jogo e trocar de nick (`Preferences.setNick`) atualizam a nuvem.
- "Trocar de conta" desconecta; se outro e-mail entrar no mesmo aparelho,
  os dados locais da conta anterior sao limpos antes de restaurar/subir
  os da nova conta.
- Sem login Google o jogo continua funcionando como antes (tudo local),
  mas nada sobrevive a desinstalacao.
