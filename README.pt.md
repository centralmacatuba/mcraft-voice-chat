# Mcraft: Voice Chat

[![CI](https://github.com/centralmacatuba/mcraft-voice-chat/actions/workflows/ci.yml/badge.svg?branch=principal)](https://github.com/centralmacatuba/mcraft-voice-chat/actions/workflows/ci.yml)
[![Versão](https://img.shields.io/github/v/release/centralmacatuba/mcraft-voice-chat?include_prereleases&label=vers%C3%A3o)](https://github.com/centralmacatuba/mcraft-voice-chat/releases)
[![Licença: MIT](https://img.shields.io/github/license/centralmacatuba/mcraft-voice-chat?label=licen%C3%A7a)](LICENSE)
[![Paper 1.21.11](https://img.shields.io/badge/Paper-1.21.11-blue)](https://papermc.io)
[![Java 21](https://img.shields.io/badge/Java-21-orange)](https://adoptium.net)

Plugin público e reutilizável para Paper, desenvolvido pelo **Desenvolvedor EE (DevEE)** como parte do projeto independente [Central Macatuba](https://github.com/centralmacatuba). Implementa o protocolo `minecraft-web-client:voice-chat` e conecta jogadores do Minecraft ao LiveKit.

[Read in English](README.md).

Este é um projeto independente, sem vínculo ou endosso da Prefeitura Municipal de Macatuba.

O plugin foi projetado para servidores Minecraft independentes. A infraestrutura, as credenciais, os nomes das salas e as políticas de moderação específicas de cada servidor pertencem à instalação, não a este repositório.

> **Estado do projeto:** pré-lançamento experimental (`0.1.0`). Áudio WebRTC bidirecional real e proximidade completa (supressão fora do `hearingRange` e restauração de RTP no retorno) foram validados ponta a ponta em Paper 1.21.11 com o Minecraft Web Client upstream (`zardoy/minecraft-web-client` em `a781948`, `customChannels: true`) e LiveKit self-hosted v1.14.0; veja as evidências registradas na [issue #7](https://github.com/centralmacatuba/mcraft-voice-chat/issues/7). Ainda não é uma versão aprovada para produção.

### Limitações conhecidas do pré-lançamento experimental

- Ainda não validados com áudio ativo: mute/unmute em faixa ativa, revogação de permissão e regrant com restauração de RTP, reconexão com retomada de áudio, descarte de token pendente após desconexão ou perda de permissão, jogador sem `mcraftvoice.use` na stack integrada e isolamento entre mundos. O LiveKit Cloud não foi testado; apenas o LiveKit self-hosted v1.14.0.
- O plugin sozinho não é utilizável: o operador precisa executar um backend confiável que implemente ao menos o endpoint de emissão de tokens do [contrato do backend](docs/backend-contract.pt-BR.md), além de uma implantação LiveKit. As integrações de moderação e controle de acesso são opcionais: sem o endpoint de moderação, os comandos de moderação ficam indisponíveis; sem o endpoint de controle de acesso, a revogação remota de participantes não é garantida. Este repositório não fornece backend hospedado.
- Privacidade: todos os participantes de voz compartilham uma única sala LiveKit com `canSubscribe=true`. A proximidade controla o que o cliente assina; não é uma fronteira de privacidade contra um cliente modificado.
- Desempenho: na VM de teste, 50 sessões de voz simultâneas ficaram em 19,2–19,7 TPS nos cenários estacionários, enquanto a carga de 50 jogadores em movimento degradou para 17,8 TPS; nenhuma alegação de suporte a 100/200 sessões (veja a [issue #8](https://github.com/centralmacatuba/mcraft-voice-chat/issues/8)).
- `mcraftvoice.use` tem como padrão todos os jogadores (`default: true`); restrinja na sua configuração de permissões se isso não for o desejado.

## Arquitetura

```text
Minecraft Web Client
  | minecraft-web-client:voice-chat (somente controle/configuração)
  v
Servidor Paper + Mcraft: Voice Chat
  | requisições HTTPS de token e moderação
  v
Backend confiável de voz
  | SDK/API administrativa do LiveKit
  v
Sala LiveKit

Minecraft Web Client <====== áudio WebRTC ======> LiveKit
```

O áudio trafega diretamente por WebRTC entre o cliente e o LiveKit. As mensagens de plugin do Minecraft transportam somente dados de controle e configuração.

## Funcionalidades implementadas

- Plugin Paper para o canal existente `minecraft-web-client:voice-chat`.
- Enquadramento do protocolo com duas strings Minecraft `pstring`: ação e payload JSON.
- Emissão individual de tokens LiveKit temporários por backend HTTPS autenticado.
- Validação das claims JWT: algoritmo, UUID do participante, sala, permissões, `exp` inteiro e `nbf` inteiro obrigatório.
- A política de mute persistida pelo backend é autoritativa; a indicação local de mute apenas adiciona uma restrição, e o backend pode bloquear publicação mesmo quando o espelho local estiver desatualizado.
- Solicitações de mute/unmute no servidor por endpoint de moderação separado e autenticado.
- UUIDs silenciados persistidos e restaurados após reconexões e reinicializações.
- Moderação offline para identidades já presentes no cache de jogadores offline do servidor.
- Fila local que serializa solicitações de moderação por jogador, com revisões monotônicas persistidas, IDs de operação e uma outbox em `state.yml` que repete operações de mute/unmute incertas com a mesma revisão e chave de idempotência, inclusive após reinicialização. O backend externo precisa aplicar compare-and-set atômico e rejeitar revisões obsoletas para garantir a ordenação remota (consulte a issue #4).
- Cálculo de proximidade no mesmo mundo usando uma grade espacial horizontal, com verificação exata da distância 3D e supressão de payloads inalterados.
- Mensagens de proximidade limitadas: no máximo as 128 identidades mais próximas por ouvinte (com desempate pelo UUID), com verificação do tamanho do payload e nova tentativa após falha de codificação/envio.
- Avisos de pacotes malformados com limite de frequência e leitura limitada das respostas do endpoint de tokens.
- Comandos `/mcraftvoice status`, `mute <jogador>` e `unmute <jogador>` (alias: `/mwcvoice`).

## Protocolo do cliente

Canal: `minecraft-web-client:voice-chat`.

Cada mensagem contém duas strings:
1. `action`: `pstring` UTF-8 com prefixo de tamanho `i16` assinado;
2. `json`: `pstring` UTF-8 com prefixo de tamanho `i16` assinado.

O JSON deve ser um objeto. Não é JSON bruto e não deve usar a codificação UTF modificada de `DataOutputStream.writeUTF`.

Cliente → servidor: `enable`, `disable`.
Servidor → cliente: `available`, `config`, `nearby`.

## Integração com o backend

O backend é um serviço separado e não está incluído neste repositório. O plugin nunca recebe o segredo da API LiveKit. O contrato HTTP público é independente de implementação: administradores podem utilizar o backend privado da Central Macatuba ou operar uma implementação própria de terceiros. Qualquer backend compatível pode ser utilizado configurando suas URLs de endpoint e um Bearer token exclusivo do servidor; não é necessária uma conta Central Macatuba, serviço hospedado pela Central ou acesso ao backend privado.

Consulte o [contrato do backend em português](docs/backend-contract.pt-BR.md), o [plano de testes de integração](docs/testing.pt-BR.md) ou o [documento em inglês](docs/backend-contract.md).

O endpoint de tokens deve emitir um JWT LiveKit HS256 com o UUID exato do jogador em `sub`, a sala solicitada em `video.room`, `roomJoin=true`, `canSubscribe=true` e expiração curta. Deve definir `canPublish=false` sempre que a política persistida do backend OU a indicação local exigir mute. O plugin rejeita tokens que concedam publicação quando a indicação local está silenciada, mas aceita restrições mais rigorosas do backend.

O endpoint de moderação deve persistir o estado de mute e aplicá-lo aos participantes conectados no LiveKit. A política armazenada pelo backend é autoritativa: uma indicação `forceMuted=false` nunca pode remover um mute persistido. O backend deve ordenar também os efeitos no LiveKit, não apenas as gravações no banco: uma chamada antiga em andamento não pode terminar por último e deixar permissões obsoletas aplicadas. Ele deve serializar/proteger os efeitos por servidor/sala/jogador e reconciliar o estado com a revisão persistida mais recente após chamadas em andamento. O plugin interpreta uma resposta 2xx como confirmação de que a aplicação já é efetiva: a revisão solicitada (ou uma revisão aceita mais nova) está refletida no LiveKit, e nenhum efeito antigo em andamento poderá sobrescrevê-la depois. Persistir apenas um evento na outbox ou aceitar/agendar uma chamada à API não é suficiente para retornar 2xx. Uma indicação `forceMuted` enviada ao cliente não representa aplicação efetiva no servidor.

O plugin valida as claims do JWT, incluindo os valores NumericDate inteiros obrigatórios de `exp` e `nbf`, mas não verifica criptograficamente sua assinatura. A assinatura continua sob responsabilidade do backend confiável e do LiveKit. Mantenha a validade inicial dos tokens em até 600 segundos. O LiveKit renova os tokens de acesso de clientes conectados; assim, um cliente pode possuir um token renovado pelo servidor depois que o token original de entrada expirar. O LiveKit Cloud revoga tokens após alterações de permissão/remoção usando `nbf`, com tolerância padrão de um minuto para diferença de relógio e janela de revogação de 10 minutos. O LiveKit self-hosted atualiza as permissões de participantes conectados (inclusive removendo faixas quando a publicação é revogada), mas não invalida tokens já emitidos ou renovados para reconexões. Um TTL inicial curto, sozinho, não garante revogação imediata; aplique controle de admissão no backend.

## Configuração

Defina `MCRAFT_VOICE_BACKEND_TOKEN` no ambiente do processo Paper. Não coloque o segredo em `config.yml` nem no controle de versão.

```yaml
voice-chat:
  enabled: true
  token-provider:
    endpoint: "https://backend.example/v1/voice/token"
    bearer-token-env: "MCRAFT_VOICE_BACKEND_TOKEN"
    request-timeout-seconds: 10
    max-lifetime-seconds: 600
    allow-insecure-loopback: false
  session:
    server-id: "meu-servidor"
    room: "minecraft-survival"
    hearing-range: 32.0
    moderated: true
  access-control:
    endpoint: "https://backend.example/v1/voice/access-control"
    permission-check-interval-ticks: 20
  moderation:
    endpoint: "https://backend.example/v1/voice/moderation"
  proximity:
    update-interval-ticks: 10
```

As revisões, os espelhos de mute por escopo, os marcadores de recuperação de acesso remoto e as operações de moderação pendentes são armazenados separadamente em `state.yml`, gerenciado pelo plugin; não edite esse arquivo manualmente. O estado existente em versões antigas de `config.yml` é migrado automaticamente na inicialização.

Todos os endpoints configurados do backend devem usar HTTPS. A URL LiveKit retornada aos clientes deve usar `wss://`. URLs `ws://` são rejeitadas por padrão; só podem ser habilitadas pela configuração explícita `voice-chat.token-provider.allow-insecure-loopback: true`, e apenas para hosts loopback durante testes locais. Mantenha essa opção como `false` em produção.

O endpoint opcional de controle de acesso deve implementar o contrato versionado e específico por origem em `docs/backend-contract.pt-BR.md`. Quando configurado, o plugin sincroniza `mcraftvoice.use` antes de solicitar um token e envia uma negação durável quando a permissão é revogada ou o jogador sai do servidor. O backend deve serializar alterações de admissão com a emissão de tokens e não pode permitir que essa origem de permissão sobrescreva negações independentes de moderação/administração. As permissões são verificadas independentemente das atualizações de proximidade; o padrão é 20 ticks (1 segundo), limitado a 1..200 ticks. Sem esse endpoint, somente o estado local/pendente é invalidado e a desconexão remota do participante não é garantida.

Se o endpoint de moderação não estiver configurado, os comandos de moderação permanecem indisponíveis. Isso é intencional: uma indicação de mute enviada ao cliente não é uma fronteira de segurança.

## Comandos e permissões

- `/mcraftvoice status` — sessões ativas, backend de moderação e configuração da revogação remota de participantes.
- `/mcraftvoice mute <jogador>` — persiste e aplica o mute pelo backend.
- `/mcraftvoice unmute <jogador>` — remove a política de mute no backend.
- Apelido: `/mwcvoice`.

A moderação offline resolve jogadores pelo cache de identidades offline do Paper. O jogador precisa ter entrado no servidor ao menos uma vez; nomes desconhecidos não são resolvidos por consultas de rede bloqueantes.

Permissões: `mcraftvoice.use` (padrão: todos), `mcraftvoice.moderate` (padrão: operadores) e `mcraftvoice.status` (padrão: operadores; controla o acesso à contagem de sessões e ao estado de configuração dos backends).

A revogação de `mcraftvoice.use` faz o plugin invalidar o estado local de sessão ativa/pendente na próxima verificação de permissão e, quando o endpoint de controle de acesso está configurado, enviar uma negação remota versionada de admissão quando a permissão é perdida ou o jogador sai do servidor. O protocolo atual de mensagens não possui uma ação `disable` do servidor para o cliente. A desconexão remota e o bloqueio de renovação/reconexão dependem, portanto, de o backend implementar o contrato documentado; sem esse endpoint, somente a limpeza local é garantida.

## Build e releases

Requisitos: Paper API 1.21.11, Java 21 e Gradle Wrapper 9.9.2 incluído.

```bash
./gradlew --no-daemon clean test build
```

O JAR é gerado em `build/libs/`. O Gradle verifica checksums SHA-256 das dependências e metadados usando `gradle/verification-metadata.xml`; atualize e revise esse arquivo ao alterar dependências intencionalmente. A verificação `verifyGuavaResolution` também garante que os classpaths de compilação e teste do Paper resolvam Guava 33.8.0-jre. A CI valida metadados YAML/JSON, verifica os workflows com actionlint, executa testes unitários e testes de integração do ciclo de vida em servidor Paper simulado pelo MockBukkit, compila o plugin e disponibiliza o JAR como artefato do workflow. O MockBukkit verifica o ciclo de vida e o registro de comandos em um servidor simulado; ele não substitui os testes ponta a ponta com Minecraft Web Client, backend e LiveKit reais.

As releases usam [Conventional Commits](https://www.conventionalcommits.org/) e [Release Please](https://github.com/googleapis/release-please). Em pushes para `principal`, o Release Please cria ou atualiza um pull request com a versão e o changelog. Ao mesclar esse PR, é criada a tag `vX.Y.Z` e a GitHub Release; o workflow acionado pela tag executa testes/build e anexa o JAR à release existente. Configure o segredo de repositório `RELEASE_PLEASE_TOKEN`, conforme descrito em [CONTRIBUTING.md](CONTRIBUTING.md). O manifesto atualmente considera `0.1.0` como versão-base ainda não publicada.

A publicação no Hangar e no Modrinth é realizada por `.github/workflows/publish-platforms.yml` após uma GitHub Release ser publicada. O workflow aceita somente tags SemVer estáveis e canônicas (`vX.Y.Z`, sem zeros à esquerda), confirma que a tag aponta para um commit alcançável a partir do branch padrão, registra o SHA exato desse commit, executa os testes e o build nesse SHA e distribui o mesmo JAR validado nas duas plataformas. Na primeira tentativa, a publicação automática é limitada à release estável mais recente. Cada tag de release possui seu próprio grupo de concorrência, portanto um evento antigo fora de ordem não substitui a execução pendente de uma release mais nova. A consulta à lista de releases do GitHub usa novas tentativas com espera progressiva limitada para tolerar atrasos temporários de propagação da API. A repetição de jobs com falha é um procedimento explícito de recuperação: ela pode concluir a publicação da release original mesmo que uma versão estável mais nova já exista, e somente os jobs de plataforma que falharam são executados novamente. O artefato testado original é mantido por 90 dias; se tiver expirado ou estiver indisponível, o job da plataforma que falhou baixa o commit exato validado e recompila/testa antes de publicar. Antes do envio, cada plataforma verifica se a versão já existe. Uma versão duplicada no Modrinth só é considerada publicada se o SHA-512 do arquivo principal corresponder ao JAR recompilado/testado; uma divergência interrompe o workflow em vez de sobrescrever o arquivo. A consulta de versão do Hangar evita a criação de versões duplicadas. Primeiro crie os cadastros dos projetos; depois configure as variáveis do repositório `HANGAR_PROJECT_SLUG` e `MODRINTH_PROJECT_ID`, além dos secrets `HANGAR_TOKEN` (permissão `create_version` no Hangar) e `MODRINTH_TOKEN` (escopo `CREATE_VERSION` no Modrinth). O workflow falha antecipadamente se alguma configuração estiver ausente e nunca publica snapshots ou builds comuns de branches. O cadastro no Hangar precisa ter um canal `Release` e declarar compatibilidade com Paper a partir de `1.21.11`; os metadados do Modrinth são publicados como plugin `paper` para servidor, Minecraft `1.21.11` e Java 21. Hangar e Modrinth são publicados em jobs separados, portanto uma falha em uma plataforma não impede o envio para a outra. Para recuperar uma publicação parcial, acesse Actions > a execução original da release > Re-run failed jobs; somente os jobs que falharam serão executados novamente, e as versões já publicadas serão verificadas antes de qualquer novo envio. Para recuperar intencionalmente uma release substituída que foi rejeitada antes da publicação, use Re-run all jobs na execução original; essa é uma nova tentativa iniciada pelo operador, e as versões existentes nas plataformas serão verificadas antes de qualquer envio. O workflow intencionalmente não possui acionamento `workflow_dispatch`, evitando expor os secrets de publicação a uma definição de workflow selecionada de uma branch arbitrária.

O suporte a Velocity e a coordenação entre múltiplos servidores estão fora do escopo inicial.

## Contribuição e segurança

Consulte [CONTRIBUTING.md](CONTRIBUTING.md), [CODE_OF_CONDUCT.md](CODE_OF_CONDUCT.md) e [SECURITY.md](SECURITY.md). Nunca publique segredos LiveKit, credenciais do backend, JWTs, dados pessoais de jogadores ou logs de produção.

## Licença

MIT. Consulte [LICENSE](LICENSE).
