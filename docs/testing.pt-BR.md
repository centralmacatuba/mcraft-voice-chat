# Testes automatizados e plano manual de integração

## Testes automatizados do ciclo de vida Paper

A suíte Gradle inclui testes de integração com MockBukkit. O teste `ModerationRevisionContractTest` é apenas um modelo em memória do contrato esperado do backend; ele não executa código de produção do backend nem comprova compare-and-set ou fencing do LiveKit em uma implantação real. Eles iniciam um servidor Paper simulado, carregam o plugin real a partir do descritor e dos recursos, verificam que o plugin permanece ativo quando a configuração opcional do backend está ausente e executam `/mcraftvoice status` e o alias `/mwcvoice`. Esses testes são executados na CI por `./gradlew test`.

MockBukkit não é um servidor Paper real e não implementa o Minecraft Web Client, um backend de tokens de produção nem LiveKit/WebRTC. A aprovação desses testes comprova somente o ciclo de vida e o registro de comandos cobertos. Use o plano ponta a ponta abaixo para validar interoperabilidade real.

## Testes automatizados de correção e escala da proximidade

Os testes do índice espacial incluem cenários determinísticos esparsos e densos:

- 10.000 posições amplamente distribuídas verificam que uma consulta esparsa inspeciona apenas a vizinhança relevante da grade, em vez de percorrer toda a população.
- 10.000 posições aleatórias com semente fixa e 100 consultas verificam que todo jogador dentro do alcance horizontal aparece no conjunto de candidatos, incluindo coordenadas negativas e limites entre células.
- Um agrupamento denso de 1.000 jogadores verifica que os buckets preservam todos os candidatos para a filtragem exata de distância 3D feita pelo chamador.

Esses testes são regressões determinísticas de correção e redução de candidatos, não benchmarks de tempo de execução. Eles não comprovam um TPS/MSPT específico no Paper nem o desempenho sob carga real de servidor. Agrupamentos densos ainda podem exigir a inspeção de muitos candidatos.

## Perfil de desempenho em servidor real

Quando o fluxo ponta a ponta com backend/cliente estiver disponível, faça o perfil de um servidor Paper real com populações representativas de 10, 50, 100 e 200 jogadores conectados. Para cada população, registre um cenário com jogadores espalhados pelo mundo e outro com um agrupamento denso na mesma área, além de jogadores distribuídos em vários mundos. Use os recursos de perfil/temporização disponíveis no Paper (por exemplo, Spark, quando instalado) e registre:

- Build do Paper, versão do Java, commit do plugin, quantidade de jogadores e duração do teste.
- TPS e MSPT do servidor antes e durante a carga de proximidade de voz.
- Uso de CPU e memória e, quando o profiler disponibilizar, duração/frequência da tarefa de proximidade.
- Quantidade e tamanho codificado das atualizações nearby, incluindo o limite de 128 jogadores.
- Se movimentação, troca de mundo, entradas e saídas causam atualizações repetidas ou dados desatualizados.

Não trate os testes sintéticos do índice como substitutos desse perfil. Não inclua credenciais de produção nem dados reais de jogadores nas evidências.

# Plano de testes manuais de integração

Esta lista descreve testes que exigem um servidor Paper real, uma versão compatível do Minecraft Web Client, o backend confiável e uma sala LiveKit não produtiva. Testes unitários aprovados não comprovam compatibilidade ponta a ponta.

## Ambiente de teste

- Paper 1.21.11 e Java 21.
- Plugin compilado com `./gradlew clean test build`.
- Use a versão upstream [zardoy/minecraft-web-client v2.3.0](https://github.com/zardoy/minecraft-web-client/releases/tag/v2.3.0), fixada no commit de release `637b62f9086d8d33844e7562d1e23a4b5ca408bb`. Essa versão inclui a integração oficial com LiveKit introduzida pelo commit `f1c8a0c0af55eff26febe9c577dbeb61f3a13811`. Não use uma build `next` sem pin para evidências de aceitação.
- O cliente registra `minecraft-web-client:voice-chat` com duas strings signed-i16 (`action`, `json`), envia `enable`/`disable` e consome `available`, `config` e `nearby`. O payload `config` do plugin deve conter `url`, `room`, `token`, `identity`, `hearingRange` e `moderated`; `nearby` deve conter `players` e `forceMuted`. Confira esses campos no código da versão fixada antes dos testes manuais.
- Registre a tag e o SHA completo do commit nas evidências. Revisão de código ou bot de protocolo não substitui executar o cliente de navegador publicado e confirmar permissão de microfone, conexão LiveKit e áudio WebRTC bidirecional.
- Backend que implemente o [contrato de tokens e moderação](backend-contract.pt-BR.md).
- Sala LiveKit dedicada a testes.
- Conta de teste com `mcraftvoice.use` e conta operadora com `mcraftvoice.moderate`.

## Protocolo e ciclo de vida

- Entre no servidor e confirme o envio de `available` após o cliente registrar o canal.
- Ative o voice chat e confirme que `config` contém URL WSS, sala, UUID do jogador, alcance de audição e token temporário esperados.
- Confirme que o cliente entra na sala LiveKit correta e que o áudio trafega por WebRTC, não pelas mensagens de plugin do Minecraft.
- Desative o voice chat e confirme que o servidor remove a sessão ativa.
- Desconecte enquanto a emissão do token estiver pendente; uma resposta tardia não deve criar uma sessão ativa.
- Reconecte e confirme que o jogador pode solicitar uma nova sessão.
- Remova `mcraftvoice.use` de um jogador com sessão ativa; confirme que o servidor remove a sessão local na próxima verificação de permissão (independente da atualização de proximidade) e, depois disso, não envia novas atualizações `nearby` para esse jogador. O protocolo upstream atual não possui uma ação `disable` do servidor para o cliente; isso, por si só, não desconecta um participante já conectado ao LiveKit.
- Remova `mcraftvoice.use` enquanto a emissão do token estiver pendente; confirme que a solicitação é invalidada e uma resposta tardia não cria uma sessão.

## Proximidade

- Dois jogadores no mesmo mundo e dentro do alcance configurado aparecem em `nearby.players` um do outro.
- Jogadores fora do alcance ou em mundos diferentes não aparecem.
- Cruzar o limite de distância atualiza a lista.
- Sair do servidor remove o jogador das listas seguintes.
- Dados de proximidade inalterados não são retransmitidos repetidamente.
- Com mais de 128 jogadores próximos elegíveis, confirme que o plugin envia um subconjunto determinístico limitado e nunca ultrapassa o limite de string signed-i16 do protocolo.
- Confirme que uma falha ao codificar/enviar proximidade é tentada novamente no próximo ciclo, em vez de ser armazenada como enviada.

## Sincronização do controle de acesso

Estes testes exigem o endpoint de controle de acesso descrito no contrato do backend:

- Configure o endpoint de controle de acesso e confirme que o comando de status informa a revogação remota de participantes como configurada.
- Ative o voice chat para um jogador autorizado; confirme que o plugin envia `allowed=true` e não solicita um token antes de o backend confirmar a atualização da origem de permissão.
- Desative o voice chat ou desregistre o canal do cliente; confirme que o plugin envia `allowed=false` com revisão maior e motivo `client_disabled`, e que uma ativação posterior envia uma nova concessão com revisão maior antes de solicitar o token.
- Remova `mcraftvoice.use` de um jogador ativo; confirme que a sessão/lista de proximidade local é invalidada na próxima verificação de permissão (padrão de 20 ticks) e, em seguida, que o backend recebe uma operação `allowed=false` com revisão maior e desconecta o participante LiveKit.
- Revogue a permissão enquanto a concessão de acesso e a solicitação de token estiverem pendentes. Atrase a resposta da concessão antiga; confirme que o plugin nunca envia um token após a perda local da permissão e que o fencing/revisão do backend mantém a negação mais recente efetiva.
- Saia do servidor Paper enquanto o voice chat estiver ativo; confirme que o plugin envia `allowed=false` para impedir que um participante LiveKit antigo reconecte depois de sair do servidor de jogo.
- Entre novamente com `mcraftvoice.use`; confirme que o plugin sincroniza `allowed=true` antes de solicitar um novo token e que negações independentes de moderação/administração continuam efetivas.
- Recarregue ou desligue o servidor Paper enquanto um ou mais participantes tiverem concessões remotas; confirme que o plugin tenta enviar negações com revisões maiores, mantém negações sem confirmação na outbox local e as reenvia na próxima inicialização antes de emitir novos tokens.
- Faça o endpoint de controle de acesso retornar não-2xx ou expirar; confirme que nenhum novo token é solicitado após uma falha ao sincronizar a concessão. Em caso de falha de revogação, confirme que o estado local permanece invalidado, um aviso é registrado sem segredos e a tentativa do backend ocorre novamente após o período de espera configurado.
- Teste a corrida entre emissão de token e revogação no LiveKit Cloud e self-hosted; confirme que o backend impede que um token/participante criado por uma solicitação antiga em andamento restaure o acesso.
- Deixe o endpoint sem configuração e confirme que o status informa claramente que somente a limpeza local está disponível, sem alegar revogação remota.

## Moderação

- Configure o endpoint e confirme que `/mcraftvoice status` informa que ele está configurado.
- Silencie um jogador conectado. O backend deve persistir a política, revogar a permissão de publicação do participante LiveKit e interromper as faixas de áudio já publicadas.
- Confirme que o UUID silenciado aparece nas listas `nearby.forceMuted` dos demais ouvintes.
- Confirme que um token solicitado após o mute contém `video.canPublish=false`.
- Remova o mute e confirme que o backend restaura a permissão de publicação pretendida.
- Silencie um jogador offline cuja identidade esteja no cache do Paper (o jogador precisa ter entrado ao menos uma vez); reinicie o Paper e confirme que a política persistida é aplicada quando ele reconectar.
- Envie mute e depois unmute (e também unmute e depois mute) rapidamente para o mesmo UUID. Confirme que cada requisição contém uma revisão persistida maior e um ID de operação único. Simule timeout enquanto a requisição antiga ainda está em processamento; o backend deve rejeitar revisões obsoletas atomicamente, mesmo se a requisição antiga chegar depois de uma nova. A fila local apenas serializa o envio local.
- Atrase uma atualização antiga de permissão no LiveKit até depois de uma revisão mais nova ter sido aceita e aplicada; quando a chamada antiga à API finalmente terminar, confirme que o backend relê o estado desejado mais recente e reconcilia o LiveKit para que o efeito antigo não se torne o estado final.
- Confirme que o backend não confirma aplicação concluída enquanto uma operação LiveKit antiga em andamento ainda puder sobrescrever o estado mais recente.
- Reenvie um `operationId` já registrado depois que uma revisão mais nova tiver sido aceita; confirme que a consulta de idempotência não retorna 2xx até que o estado efetivo mais recente esteja reconciliado, ou retorna não-2xx se não puder confirmá-lo.
- Envie solicitações para dois UUIDs diferentes; confirme que elas não são serializadas desnecessariamente entre si.
- Altere o estado de mute enquanto a emissão de token estiver pendente; o plugin deve descartar credenciais com permissões antigas e solicitar um novo token.
- Faça o endpoint de moderação retornar status diferente de 2xx ou expirar; o plugin não deve informar sucesso e deve manter a negação local conservadora. Para `mute`, a negação local permanece ativa enquanto a operação durável é repetida; para `unmute`, a negação existente permanece até a confirmação do backend.
- Simule uma operação de mute/unmute confirmada remotamente, mas com timeout local; confirme que a operação permanece em `state.yml` e é repetida após backoff/reinicialização com a mesma revisão, ID de operação e payload. Confirme que o espelho local só é limpo após a confirmação do unmute.

## Respostas inválidas e segurança

- Rejeite JSON malformado, sala ou UUID inesperados, algoritmo JWT não suportado, permissões ausentes, tokens expirados ou com validade excessiva.
- Rejeite tokens sem `nbf`, com `exp` ou `nbf` fracionário/não inteiro, com `exp <= nbf`, com validade total `exp - nbf` acima do máximo configurado, ou com `nbf` mais de 60 segundos no futuro.
- Rejeite corpos de resposta do backend de tokens maiores que 64 KiB cancelando a assinatura do corpo. Simule um corpo que trava após os cabeçalhos; confirme o cancelamento no prazo total da requisição e que nenhuma credencial seja entregue após o timeout.
- Rejeite todas as URLs `ws://` por padrão; confirme que `ws://` em loopback só funciona com `allow-insecure-loopback: true` e que `ws://` remoto continua rejeitado mesmo com essa opção habilitada.
- Confirme que redirecionamentos do backend não são seguidos.
- Envie mensagens de plugin malformadas repetidamente; confirme que os avisos nos logs têm limite de frequência por jogador.
- Envie ações desconhecidas com caracteres de controle; confirme que são sanitizadas antes de entrar nos logs.
- Confirme que os logs nunca contêm Bearer token do backend, segredo da API LiveKit ou JWT de participante.
- Confirme que `VoiceCredentials.toString()` oculta o JWT.
- Mantenha um cliente conectado tempo suficiente para receber um token LiveKit renovado pelo servidor; depois simule uma interrupção de rede e reconecte, registrando se a credencial renovada é utilizada.
- No LiveKit Cloud, remova um participante/altere permissões e verifique o limite de revogação `nbf`, a tolerância padrão de um minuto para diferença de relógio e a janela de revogação de 10 minutos. Teste `revoke_token_ts` explícito se o backend o utilizar.
- No LiveKit self-hosted, confirme que remover um participante não revoga tokens de reconexão já emitidos/renovados; confirme que o controle de admissão do backend bloqueia novas emissões e reconexões conforme necessário.

## Evidências a registrar

Registre build do Paper, commit do plugin, versão/commit do Minecraft Web Client, build do backend, tipo de implantação LiveKit, sala de teste, data e resultados. Não anexe credenciais reais, JWTs, dados pessoais de jogadores ou logs de produção em issues públicas.
