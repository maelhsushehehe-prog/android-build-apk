# Sistema de Atualização — Realidade RP

---

## 1. Onde fica o version.json

O arquivo está em:

```
updates/version.json
```

É ele que o APK consulta para saber se existe uma atualização disponível.

---

## 2. Como alterar a versão

Abra o arquivo `updates/version.json` e edite os campos:

```json
{
  "version": "build_1.0.2",
  "update": true,
  "update_url": "https://sua-url-publica.com/update.zip",
  "files": []
}
```

- `version` — nova versão da atualização
- `update` — `true` para indicar que existe update, `false` para não
- `update_url` — URL pública do arquivo .zip com os arquivos atualizados
- `files` — lista de arquivos que foram alterados (para uso futuro)

Regra de versão usada no projeto: `build_1.0.0`, `build_1.0.1`, `build_1.1.0`, etc.

---

## 3. Como adicionar arquivos em updates/files/

Coloque os arquivos atualizados dentro da pasta correspondente em `updates/files/`.

Exemplo: se você alterou o arquivo `hotbar.html`, coloque-o em:

```
updates/files/html/hotbar.html
```

Depois gere um .zip com os arquivos alterados e hospede em uma URL pública.
Atualize o campo `update_url` no `version.json` com essa URL.

---

## 4. Para que servem as pastas

| Pasta | Conteúdo |
|---|---|
| `html/` | Arquivos HTML das interfaces do jogo (hotbar, inventário, roda, etc.) |
| `css/` | Arquivos de estilo CSS das interfaces |
| `js/` | Arquivos JavaScript das interfaces |
| `images/` | Imagens usadas nas interfaces e no launcher |
| `music/` | Músicas da tela de carregamento e download |
| `config/` | Arquivos de configuração do servidor e do APK |

---

## 5. Arquivos que NUNCA devem ser publicados

Os arquivos abaixo **nunca** devem entrar no repositório ou em qualquer URL pública:

- Arquivos `.so` (bibliotecas nativas do jogo)
- Arquivos `.jks` ou `.keystore` (chave de assinatura do APK)
- `local.properties` (caminho do SDK local)
- Tokens de acesso (GitHub, Firebase, etc.)
- Senhas e credenciais de qualquer tipo
- `google-services.json` com dados sensíveis
- APKs, AABs ou arquivos de build

---

## 6. Como o APK verifica atualizações

O APK consulta uma URL definida em `Api.java`:

```java
public static final String UPDATE_JSON = "https://pride-russia-game.ru/data_test/update.json";
```

Ao abrir, o APK faz uma requisição GET para essa URL e lê o JSON retornado.
Se `update` for `true` e a versão remota for maior que a local, o botão muda para **ATUALIZAR**.

---

## 7. Repositório GitHub privado — atenção

O repositório GitHub atual é **privado**.

O APK **não deve receber nenhum token do GitHub** para acessar repositórios privados.
Colocar um token dentro do APK é inseguro — qualquer pessoa pode extrair o APK e usar o token.

---

## 8. URL pública necessária no futuro

Atualmente a URL de atualização aponta para:

```
https://pride-russia-game.ru/data_test/update.json
```

Para o sistema de atualização via GitHub funcionar, será necessário:

- Tornar o repositório **público**, ou
- Usar o **GitHub Pages** para servir o `version.json` publicamente, ou
- Criar um **endpoint próprio** no servidor `pride-russia-game.ru` que sirva o `version.json`

Essa URL pública deve ser configurada em `Api.java` no campo `UPDATE_JSON`.
Nenhum token deve ser incluído no APK para acessar essa URL.
