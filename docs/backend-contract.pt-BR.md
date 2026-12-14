# Contrato do backend de voz

Este documento define o contrato servidor-a-servidor normativo e independente de implementação consumido pelo plugin Paper público. O backend é um serviço separado e não é implementado nem hospedado por este repositório. O backend privado da Central Macatuba é apenas uma implementação possível, não um provedor obrigatório. Operadores independentes e desenvolvedores terceiros podem implementar backends compatíveis sem acesso àquele repositório privado. A compatibilidade é determinada pelas rotas HTTP, regras de autenticação, payloads, semântica das respostas, garantias de ordenação e requisitos de segurança deste documento — não pela identidade de um fornecedor nem por uma conta da Central Macatuba.

## Requisitos de segurança

- Disponibilize os endpoints exclusivamente por HTTPS.
- Autentique o servidor Paper com o Bearer token configurado. Use uma credencial forte e exclusiva por instalação.
- Vincule cada credencial ao `serverId` autorizado e às salas permitidas. Os endpoints de tokens, controle de acesso e moderação devem validar cada par servidor/sala solicitado contra a credencial autenticada; nunca confie apenas nos campos do payload.
- Nunca retorne o segredo da API LiveKit.
- Não confie em clientes públicos para escolher identidades, salas ou IDs de servidor arbitrários.
- Aplique limites de requisições e registre alterações administrativas de moderação.
- Nunca registre cabeçalhos Authorization, JWTs ou corpos completos de resposta. Registre auditoria das negações de acesso com a identidade autenticada do servidor Paper, UUID do jogador, sala, revisão, ID da operação e campo `reason` validado; o motivo enviado pelo cliente não substitui a identidade autenticada do servidor.
- Não redirecione requisições para outro host.
- Exija URLs LiveKit com WSS. WS inseguro fica desabilitado por padrão e só pode ser habilitado para testes locais em loopback com `voice-chat.token-provider.allow-insecure-loopback: true`.

## Mapeamento de rotas HTTP

Ao utilizar o backend de `centralmacatuba/mcraft`, configure as URLs completas:

| Configuração do plugin | Rota do backend |
| --- | --- |
| `voice-chat.token-provider.endpoint` | `POST /v1/voice/token` |
| `voice-chat.access-control.endpoint` | `POST /v1/voice/access-control` |
| `voice-chat.moderation.endpoint` | `POST /v1/voice/moderation` |

O plugin envia a requisição exatamente para a URL configurada; ele não acrescenta sufixos de rota.

## Endpoint de tokens

**Requisição:** `POST <token-provider.endpoint>`

Cabeçalhos: `Authorization: Bearer <credencial-do-servidor>`, `Content-Type: application/json`, `Accept: application/json`.

Corpo:

```json
{
  "playerUuid": "00000000-0000-0000-0000-000000000000",
  "username": "Jogador",
  "serverId": "mcraft",
  "room": "minecraft-survival",
  "forceMuted": false
}
```

Resposta:

```json
{
  "url": "wss://livekit.example.net",
  "room": "minecraft-survival",
  "token": "<JWT temporário do participante LiveKit>"
}
```

O campo `forceMuted` da requisição é apenas uma indicação adicional de bloqueio enviada pelo Paper. O backend deve consultar sua própria política persistida e nunca permitir que `forceMuted=false` sobrescreva um mute armazenado. Calcule o mute efetivo como a política persistida OU a indicação recebida. Portanto, o backend pode retornar `canPublish=false` mesmo quando a indicação local é falsa. O plugin rejeita tokens que concedam publicação quando a indicação local é verdadeira, mas aceita uma restrição mais rigorosa aplicada pelo backend.

O JWT deve usar HS256; definir `sub` como o UUID Minecraft exato e `video.room` como a sala solicitada; conceder `video.roomJoin=true` e `video.canSubscribe=true`; definir `video.canPublish=true` somente quando a política efetiva permitir publicação; e expirar dentro de `max-lifetime-seconds` (mantenha esse valor em até 600 segundos). A claim `exp` deve ser um NumericDate inteiro. `nbf` é obrigatório para compatibilidade com a revogação de tokens do LiveKit. Deve ser um NumericDate inteiro e não pode estar mais de 60 segundos no futuro, considerando a diferença de relógio entre sistemas. Exija `exp > nbf` e garanta que `exp - nbf` não ultrapasse `max-lifetime-seconds`; verificar somente o tempo restante a partir do relógio atual não é suficiente.

O LiveKit renova os tokens de acesso de clientes conectados; portanto, um cliente ativo pode possuir um token renovado pelo servidor, e não apenas o token original de entrada. No LiveKit Cloud, alterações de permissão e remoção de participantes revogam tokens usando o timestamp `nbf`; o limite padrão inclui uma tolerância de um minuto para diferenças de relógio, e a revogação permanece efetiva por 10 minutos. No LiveKit self-hosted, alterações de permissão afetam participantes conectados e revogam a publicação (o que remove as faixas já publicadas), mas não invalidam tokens já emitidos ou renovados para futuras reconexões. Portanto, um TTL inicial curto, sozinho, não garante revogação imediata. Aplique a política de admissão no backend e não emita novos tokens depois que o acesso for revogado.

O plugin decodifica e valida as claims, mas não verifica criptograficamente a assinatura do JWT. A assinatura e sua confiança continuam sob responsabilidade do backend confiável e do LiveKit.

## Proximidade e privacidade de assinaturas

A lista `nearby` enviada pelo plugin Paper é uma orientação de apresentação para o cliente, não uma fronteira de autorização ou privacidade. Um cliente modificado ou malicioso pode ignorar essa lista e tentar assinar o áudio de qualquer participante na mesma sala LiveKit quando seu token concede `canSubscribe=true`. Não considere a filtragem de proximidade deste plugin uma proteção contra escuta não autorizada. Se for necessária privacidade de áudio entre participantes, a integração do backend/LiveKit deverá aplicar permissões de assinatura por participante no servidor e testar se assinaturas não autorizadas são rejeitadas. Essa implementação está fora do escopo atual deste repositório do plugin.

## Endpoint de controle de acesso

**Requisição:** `POST <voice-chat.access-control.endpoint>`

Use a mesma autenticação do servidor e os mesmos cabeçalhos de conteúdo do endpoint de tokens.

Corpo:

```json
{
  "playerUuid": "00000000-0000-0000-0000-000000000000",
  "serverId": "mcraft",
  "room": "minecraft-survival",
  "source": "paper-permission",
  "allowed": false,
  "reason": "permission-revoked",
  "revision": 7,
  "operationId": "22222222-2222-4222-8222-222222222222"
}
```

O plugin também envia `Idempotency-Key: <operationId>`. O campo `reason` é um valor de auditoria limitado enviado pelo plugin Paper (por exemplo `permission-granted`, `permission-revoked`, `permission-missing`, `player-quit`, `startup-recovery`, `shutdown-recovery`, `permission-sync-retry`). Marcadores internos de recuperação de estado legado nunca são enviados como estão: são reemitidos como `startup-recovery` ou `shutdown-recovery` com uma revisão maior. O backend deve validar e persistir esse motivo junto da operação, da identidade autenticada do servidor Paper, do UUID do jogador, da sala e da revisão; não deve confiar no `serverId` do payload como identidade autenticada. A origem `paper-permission` representa a elegibilidade atual do jogador para usar o voice chat: o jogador está online neste servidor Paper e possui `mcraftvoice.use`. O plugin envia `allowed=false` tanto quando essa permissão é revogada quanto quando o jogador sai do servidor, e envia `allowed=true` antes de provisionar um token quando um jogador autorizado ativa o voice chat. O backend deve mantê-la separada das políticas de moderação, conta e administração: `allowed=true` limpa apenas a negação dessa origem e nunca pode sobrescrever outra negação ativa.

O backend deve autenticar o servidor Paper e aplicar uma verificação atômica de revisão monotônica no escopo de `(serverIdAutenticado, sala, playerUuid, origem)`. Consulte o ID da operação existente antes de rejeitar uma revisão obsoleta. Se a operação já estiver concluída e ainda representar o estado efetivo mais recente, retorne o resultado armazenado. Se ela foi registrada, mas a reconciliação ainda estiver pendente, retome/tente novamente essa reconciliação sem criar outra mutação lógica e retorne 2xx somente após confirmar o estado efetivo mais recente. A reutilização com payload diferente deve ser rejeitada com `409 Conflict`, assim como uma revisão obsoleta que não seja um replay idêntico da operação mais recente; o plugin trata `409` (como outros `4xx` permanentes) como não repetível automaticamente, mantém a operação durável pendente e bloqueia a admissão até um operador resolvê-la. Persista duravelmente o estado dessa origem e a revisão aceita antes de retornar sucesso. Uma revisão obsoleta não pode sobrescrever um estado de permissão mais novo.

Para `allowed=false`, o backend deve persistir a negação de admissão, desconectar/revogar o participante atualmente conectado ao LiveKit e impedir emissão de tokens e reconexão enquanto essa origem permanecer negada. Retorne 2xx somente depois que a negação estiver durável e a revogação/desconexão do LiveKit tiver sido aceita e reconciliada. Se o backend não puder confirmar isso, retorne não-2xx. Para `allowed=true`, retorne 2xx somente depois que o estado de permissão dessa origem estiver durável; o endpoint de tokens ainda deve avaliar todas as outras fontes de política antes de emitir um token.

**Alterações de acesso e emissão de tokens devem compartilhar a mesma autoridade de admissão e ser serializadas ou protegidas por fencing por servidor/sala/jogador.** Se uma revogação vencer, uma solicitação de token iniciada depois deve ser negada. Se a emissão do token já estiver em andamento quando a revogação vencer, o backend deve garantir que seu resultado não restaure o acesso: revogue/desconecte qualquer participante resultante e reconcilie o estado negado mais recente antes de confirmar a revogação. Isso se aplica ao LiveKit Cloud e self-hosted; como os comportamentos de renovação/reconexão diferem, implantações self-hosted devem aplicar a negação persistida mesmo quando um JWT já emitido continuar criptograficamente válido.

O plugin envia `allowed=true` e aguarda a confirmação 2xx antes de solicitar um token de voz. Ao perder a permissão, invalida solicitações locais de token pendentes e envia `allowed=false` com uma revisão maior persistida de forma durável. Uma confirmação tardia de uma concessão antiga é ignorada localmente, mas o contrato de revisão/fencing do backend continua sendo a autoridade para a ordenação remota.

O plugin verifica mudanças de permissão independentemente das atualizações de proximidade. Para falhas HTTP do backend, as tentativas automáticas ficam limitadas a falhas de transporte/resultado desconhecido (incluindo falhas não-HTTP, que o plugin não consegue classificar) e aos status `408`, `425`, `429` ou `500`-`599`; `1xx`, redirecionamentos (`3xx`), outros `4xx` (incluindo `409`) e status acima de `599` são tratados como permanentes e não são repetidos automaticamente. A operação durável permanece pendente e a admissão de voz continua bloqueada até que um operador resolva a resposta do backend. As tentativas automáticas são limitadas a oito repetições após o envio inicial, por contador de operação e processo (sincronização de permissão ao vivo e negações recuperadas contam separadamente; os contadores zeram na reinicialização), preservando o registro pendente para recuperação posterior. Uma sincronização de concessão ao vivo que falhar é repetida como uma nova negação (`allowed=false`, motivo `permission-sync-retry`) com nova revisão e novo ID de operação, não como replay da concessão original; uma negação recuperada é primeiro reemitida com revisão maior, novo ID de operação e motivo `startup-recovery`/`shutdown-recovery`, e suas repetições seguintes preservam essa revisão, esse ID e esse motivo. A mesma taxonomia de repetição se aplica ao endpoint de moderação: falhas permanentes mantêm a operação pendente durável e a admissão bloqueada até um operador resolvê-las ou uma operação mais nova substituí-las. `voice-chat.access-control.permission-check-interval-ticks` tem padrão de 20 ticks e é limitado a 1..200 ticks; portanto, o atraso observado da revogação pode chegar a esse intervalo mais o tempo de processamento do backend. Se o endpoint de controle de acesso não estiver configurado, somente o estado local/pendente do plugin será invalidado e a revogação remota do participante **não é garantida**.

O plugin armazena esse contador de revisão em seu arquivo de estado local durável (`state.yml` na pasta de dados do plugin), não no `config.yml`. Também mantém uma lista local durável de participantes possivelmente autorizados e uma outbox de negações pendentes: a concessão é registrada antes do envio, a negação permanece enfileirada até uma confirmação 2xx e a inicialização reenvia as negações pendentes antes de provisionar novas sessões. Ao desligar/recarregar o plugin, as concessões conhecidas são enfileiradas e as negações são tentadas; se o processo terminar antes da confirmação, a próxima inicialização as reconcilia com uma revisão maior. Isso oferece limpeza remota com tentativa durável, mas não garante que o backend esteja acessível durante o desligamento. Assim como na moderação, presume-se um único escritor ativo por `serverId`; várias instâncias ativas que compartilham o mesmo ID exigem um alocador de revisões compartilhado.

## Endpoint de moderação

**Requisição:** `POST <voice-chat.moderation.endpoint>`

Use os mesmos cabeçalhos de autenticação e conteúdo do endpoint de tokens.

Corpo:

```json
{
  "playerUuid": "00000000-0000-0000-0000-000000000000",
  "serverId": "mcraft",
  "room": "minecraft-survival",
  "muted": true,
  "revision": 42,
  "operationId": "11111111-1111-4111-8111-111111111111"
}
```

O plugin também envia `Idempotency-Key: <operationId>`. A revisão é alocada em ordem crescente e persistida localmente antes do envio. Pular uma revisão é seguro; uma revisão nunca pode ser reutilizada para outra operação.

Retorne status 2xx **somente depois de confirmar a aplicação efetiva**: a política de mute está persistida, a permissão LiveKit reflete a revisão solicitada (ou uma revisão aceita mais nova), e todos os efeitos antigos que já estavam em andamento terminaram e foram reconciliados, de modo que nenhum deles possa sobrescrever esse estado depois. Persistir um evento na outbox ou apenas aceitar/agendar uma chamada ao LiveKit não é suficiente para retornar 2xx. Se o backend não puder confirmar a aplicação efetiva, retorne um status não-2xx; o plugin interpreta qualquer 2xx como moderação concluída e atualiza seu espelho local, enquanto mantém o espelho inalterado em qualquer resposta não-2xx. Retorne `409 Conflict` para revisão obsoleta ou reutilização de ID/revisão com payload diferente.

Antes da comparação de revisão, o backend deve procurar o `operationId` no registro de idempotência. Para um payload idêntico, retorne o resultado armazenado somente se a operação estiver concluída e ainda representar o estado efetivo mais recente; se a reconciliação estiver pendente, retome-a sem criar outra mutação lógica e retorne 2xx apenas após a confirmação. Somente uma operação ainda não registrada segue para a comparação de revisão. Rejeite a reutilização com payload diferente. O backend deve implementar compare-and-set atômico por `(serverIdAutenticado, sala, playerUuid)`:
1. validar se o servidor autenticado pode administrar o ID de servidor e a sala informados;
2. persistir a política junto da maior revisão aceita e do ID da operação;
3. aceitar somente revisão estritamente maior que a armazenada e gravar revisão, ID da operação e estado de mute desejado atomicamente;
4. rejeitar revisões menores sem alterar política ou permissões LiveKit, mesmo se a requisição chegar depois de uma revisão mais nova;
5. se o mesmo ID/revisão forem recebidos novamente com payload idêntico, retornar o resultado original da operação sem executar outra mutação lógica; porém, não retorne 2xx até que a revisão/estado aceitos mais recentes estejam efetivamente reconciliados no LiveKit. Rejeite reutilização com payload diferente;
6. atualizar participantes conectados para `canPublish=false` quando silenciados e restaurar a permissão pretendida quando liberados;
7. aplicar a política persistida a tokens futuros, inclusive após reconexões.

A verificação da revisão e a gravação da política devem ocorrer na mesma transação atômica ou operação equivalente de compare-and-set. Não faça uma leitura separada seguida de uma gravação incondicional.

**Ordenar os efeitos no LiveKit é um requisito separado de ordenar as gravações no banco.** Uma chamada antiga à API do LiveKit pode terminar depois de uma mutação mais nova e deixar o participante no estado efetivo incorreto, mesmo que o banco contenha a revisão mais recente. Portanto, o backend deve:
- serializar mutações LiveKit por `(serverIdAutenticado, sala, playerUuid)`, ou utilizar um mecanismo equivalente de fencing/reconciliação;
- persistir o estado desejado e a revisão antes de agendar o efeito externo;
- antes de aplicar um efeito enfileirado, compará-lo com a revisão aceita mais recente e ignorar trabalho obsoleto;
- considerar uma chamada antiga do LiveKit que já esteja em andamento: depois que ela terminar, reler a revisão/estado persistidos mais recentes e reconciliar o LiveKit antes de considerar o worker daquele participante atualizado;
- nunca permitir que a conclusão de uma operação antiga seja o estado efetivo final do LiveKit depois que uma revisão mais nova tiver sido aceita;
- testar chamadas à API LiveKit deliberadamente atrasadas e concluídas fora de ordem, não apenas a chegada HTTP fora de ordem ou as gravações no banco.

Uma transação no banco acompanhada apenas de uma outbox assíncrona não é suficiente, a menos que o worker também ofereça serialização/fencing por participante e reconciliação depois de chamadas já em andamento. Neste contrato do plugin, toda resposta 2xx **DEVE** significar que o estado efetivo do LiveKit foi reconciliado para a revisão solicitada ou uma revisão aceita mais recente, e que nenhuma operação antiga em andamento ainda possa sobrescrevê-lo. O plugin não interpreta um status separado de pendente/aceito; qualquer 2xx é tratado como moderação concluída. Uma resposta que confirme apenas a persistência de um evento na outbox deve ser não-2xx neste contrato. Suportar uma confirmação assíncrona mais fraca exigiria um contrato de resposta separado e alterações correspondentes no plugin.

O plugin atual armazena o contador de revisão em seu arquivo de estado local durável (`state.yml` na pasta de dados do plugin); portanto, cada `serverId` deve identificar uma instalação com apenas um escritor ativo. Se várias instâncias ativas compartilharem o mesmo `serverId`, elas precisarão usar um alocador de revisões compartilhado; contadores locais independentes não são suficientes.

### Timeout e resultados desconhecidos

Um timeout não prova que o backend rejeitou ou desfez a mutação. Antes do envio, o plugin persiste a operação de moderação pendente em `state.yml`; após timeout, resposta incerta, falha de persistência local ou reinicialização, repete a mesma operação lógica com exatamente o mesmo ID de operação, revisão e payload, usando backoff exponencial limitado. Um novo comando recebe uma revisão maior, persistida antes do envio, e um novo ID de operação, substituindo a operação pendente anterior. Se a requisição antiga ainda estiver em execução ou chegar atrasada, o backend deve rejeitá-la depois que uma revisão maior tiver sido aceita. Se a antiga tiver sido confirmada primeiro, a revisão maior seguinte a substitui. Nunca repita uma operação com um novo ID de operação na mesma revisão.

A fila do plugin apenas serializa o envio local. O compare-and-set do backend impede gravações remotas obsoletas após timeouts, novas tentativas e reconexões.

Uma indicação `forceMuted` enviada ao cliente não é aplicação efetiva. A permissão do participante no LiveKit é a fronteira de aplicação. Se o participante estiver offline, persista a política e garanta que o próximo token seja emitido sem permissão de publicação.

Quando `mcraftvoice.use` é revogada ou o jogador sai do servidor, o plugin invalida imediatamente o estado local de sessão ativa/pendente. Se `voice-chat.access-control.endpoint` estiver configurado, também envia uma atualização versionada `allowed=false` para solicitar a revogação da admissão remota. A desconexão efetiva no LiveKit e o bloqueio de reconexão só são garantidos quando o backend implementa os requisitos de ordenação, fencing e reconciliação descritos acima; o plugin não consegue comprovar sozinho que a aplicação remota foi concluída. Sem o endpoint, a revogação é apenas local. O protocolo upstream ainda não possui uma ação `disable` do servidor para o cliente; portanto, não descreva apenas a limpeza local como revogação remota imediata.

## Operação

Use uma credencial de backend por servidor Paper, mantenha as credenciais da API LiveKit somente no armazenamento seguro do backend, restrinja os privilégios administrativos às salas necessárias e teste emissão de tokens, mute, unmute, reconexão e reinicialização em uma sala não produtiva.
