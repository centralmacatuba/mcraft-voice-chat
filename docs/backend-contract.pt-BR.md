# Contrato do backend de voz

Este documento define o contrato servidor-a-servidor consumido pelo plugin Paper. O backend é um serviço separado e não é implementado nem hospedado por este repositório.

## Requisitos de segurança

- Disponibilize os endpoints exclusivamente por HTTPS.
- Autentique o servidor Paper com o Bearer token configurado. Use uma credencial forte e exclusiva por instalação.
- Nunca retorne o segredo da API LiveKit.
- Não confie em clientes públicos para escolher identidades, salas ou IDs de servidor arbitrários.
- Aplique limites de requisições e registre alterações administrativas de moderação.
- Nunca registre cabeçalhos Authorization, JWTs ou corpos completos de resposta.
- Não redirecione requisições para outro host.
- Exija URLs LiveKit com WSS. WS inseguro fica desabilitado por padrão e só pode ser habilitado para testes locais em loopback com `voice-chat.token-provider.allow-insecure-loopback: true`.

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

O JWT deve usar HS256; definir `sub` como o UUID Minecraft exato e `video.room` como a sala solicitada; conceder `video.roomJoin=true` e `video.canSubscribe=true`; definir `video.canPublish=true` somente quando a política efetiva permitir publicação; e expirar dentro de `max-token-lifetime-seconds` (mantenha esse valor em até 600 segundos). A claim `exp` deve ser um NumericDate inteiro. `nbf` é obrigatório para compatibilidade com a revogação de tokens do LiveKit. Deve ser um NumericDate inteiro e não pode estar mais de 60 segundos no futuro, considerando a diferença de relógio entre sistemas. Exija `exp > nbf` e garanta que `exp - nbf` não ultrapasse `max-token-lifetime-seconds`; verificar somente o tempo restante a partir do relógio atual não é suficiente.

O LiveKit renova os tokens de acesso de clientes conectados; portanto, um cliente ativo pode possuir um token renovado pelo servidor, e não apenas o token original de entrada. No LiveKit Cloud, alterações de permissão e remoção de participantes revogam tokens usando o timestamp `nbf`; o limite padrão inclui uma tolerância de um minuto para diferenças de relógio, e a revogação permanece efetiva por 10 minutos. No LiveKit self-hosted, alterações de permissão afetam participantes conectados e revogam a publicação (o que remove as faixas já publicadas), mas não invalidam tokens já emitidos ou renovados para futuras reconexões. Portanto, um TTL inicial curto, sozinho, não garante revogação imediata. Aplique a política de admissão no backend e não emita novos tokens depois que o acesso for revogado.

O plugin decodifica e valida as claims, mas não verifica criptograficamente a assinatura do JWT. A assinatura e sua confiança continuam sob responsabilidade do backend confiável e do LiveKit.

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

Antes da comparação de revisão, o backend deve procurar o `operationId` no registro de idempotência e retornar o resultado armazenado quando o payload for idêntico. Somente uma operação ainda não registrada segue para a comparação de revisão. O backend deve implementar compare-and-set atômico por `(serverIdAutenticado, sala, playerUuid)`:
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

O plugin atual armazena o contador de revisão na configuração local do Paper; portanto, cada `serverId` deve identificar uma instalação com apenas um escritor ativo. Se várias instâncias ativas compartilharem o mesmo `serverId`, elas precisarão usar um alocador de revisões compartilhado; contadores locais independentes não são suficientes.

### Timeout e resultados desconhecidos

Um timeout não prova que o backend rejeitou ou desfez a mutação. O próximo comando recebe uma revisão maior, persistida antes do envio, e um novo ID de operação. Se a requisição antiga ainda estiver em execução ou chegar atrasada, o backend deve rejeitá-la depois que uma revisão maior tiver sido aceita. Se a antiga tiver sido confirmada primeiro, a revisão maior seguinte a substitui. Uma nova tentativa da mesma operação lógica deve reutilizar exatamente o mesmo ID, revisão e payload.

A fila do plugin apenas serializa o envio local. O compare-and-set do backend impede gravações remotas obsoletas após timeouts, novas tentativas e reconexões.

Uma indicação `forceMuted` enviada ao cliente não é aplicação efetiva. A permissão do participante no LiveKit é a fronteira de aplicação. Se o participante estiver offline, persista a política e garanta que o próximo token seja emitido sem permissão de publicação.

Atualmente, o plugin invalida o estado local de sessão ativa/pendente quando `mcraftvoice.use` é revogada, mas o protocolo upstream não possui uma ação `disable` do servidor para o cliente e este repositório ainda não chama uma operação do backend para remover o participante/controlar sua admissão nesse evento. Portanto, um participante já conectado ao LiveKit pode continuar conectado até que o cliente se desconecte ou a sessão termine. Não considere a revalidação local da permissão como revogação remota imediata.

## Operação

Use uma credencial de backend por servidor Paper, mantenha as credenciais da API LiveKit somente no armazenamento seguro do backend, restrinja os privilégios administrativos às salas necessárias e teste emissão de tokens, mute, unmute, reconexão e reinicialização em uma sala não produtiva.
