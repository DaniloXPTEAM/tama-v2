# P21: custo e resultado na entrega de um alarme ao chat

Este ensaio executa o receiver, a agenda, `ScheduledAgentRunner`, `HeadlessChatRunner`,
`ModelCostGuard`, `AutoModelStore`, `HeadlessTurn` e as marcas de rotina reais. Preferências,
alarmes, FGS, Main, notificação e Room são fakes. O chat é scriptado. No retry, a fixture usa
`TestRoutineRetry` e simula o corte de linhas. Nos novos prompts, usa `TestRoutinePrompt` e
copia do `ChatViewModel` os pontos de aceite, vínculo da linha e snapshot do prompt. Os casos
com o loop controlado também usam o fechamento do recibo, o corpo do drain de texto, a checagem
de Stop, a publicação de resumo e o trecho de idle do observador de `_isStreaming`. A fixture
usa `TurnFeedback` real com eventos gravados em memória e a lógica de aviso do `FeedFlow` com
posts em memória. Não executa o loop do provedor, o setup inteiro do chat, arquivos do Feed,
rede nem cobrança. A suíte `tests/host_android/scheduled` também cobre o receiver com o runner
substituído.

## Repetir sem SDK ou rede

Use Java 21 e `kotlinc` 2.1.0 no `PATH`, com org.json 20231013, JUnit 4.13.2, Hamcrest 1.3 e
`kotlinx-coroutines-core-jvm` locais. `JUNIT_JAR`, `HAMCREST_JAR` e `JSON_JAR` sobrescrevem os
nomes padrão. Sem download de dependências.

```sh
export TAMA_JARS_DIR=/caminho/para/jars-locais
export COROUTINES_JAR=/caminho/para/kotlinx-coroutines-core-jvm.jar
bash tests/host_android/scheduled_handoff/run.sh test
bash tests/host_android/scheduled_handoff/run.sh normal
```

## Recibo do quarto delta da agenda Test sobre `0e78619`

- **Antes: 5 falhas em 8 casos no Test.** Mesmo depois de mudar a política durante a resolução
  da sessão ou enquanto o runner aguardava o modelo, o alarme chegava ao fake de prompt ou
  retry. Um alarme legado sem horário também seguia. A fixture não reproduz cobrança ou acesso
  indevido ao transporte: os guardas de custo do chat e do provedor são outra fronteira.
- **Depois: 8/8 no Test.** A entrega do alarme carrega a revisão de custo do próprio processo e
  a revisão do modo/custo automático, capturadas na entrada do runner. Se mudarem antes da
  entrega ao chat, aquele disparo não envia nem enfileira prompt e não chama o retry que faria
  o corte do histórico. Revogar e reativar não recupera o disparo anterior. Ele fica no histórico
  como falha de custo, com o horário original quando presente e sem usar uma resposta antiga.
  O alarme repetente segue rearmado, o ONCE continua desativado depois de consumido e o receiver
  não espera o modelo. Para novas mensagens, a marca de rotina só é armada após a espera pelo
  modelo e a conferência da política.
- **Normal: 8/8 antes e depois.** O caminho manual “Executar agora” continua sem esse novo veto,
  mesmo no Test. O contraste com ajustes estáveis, sem opt-in, ainda chega à entrada existente
  do chat. A correção não concede acesso ou presume uma rota gratuita e não muda a seleção de
  modelo, os guardas já existentes, o formato dos registros ou os dados exportados.

As regressões `scheduled` (37 Test; 18 controles Normal e 19 `Assume`) e `chat_setup` (130 casos)
passaram. O recorte por leitura de fonte `test_android_permission_lifecycle.py`, sem `conftest`, deu
24 PASS e duas falhas também reproduzidas em arquivos extraídos de `0e78619`: expectativas antigas
em `test_retry_and_resume_auxiliary_writes_are_owned_by_parallel_setup` e
`test_cancelled_setup_only_restores_its_own_composer`, ambas no `ChatViewModel` não alterado.

O receiver, os runners e o guard compilam isoladamente contra um JAR local de assinaturas de API 26,
com stubs de dependências do app. Isso não é build Gradle, lint, instalação ou execução Android.

## Recibo do quinto delta: alarme Test que reexecuta uma mensagem

- **Antes, sobre o quarto delta: 7 falhas em 16 casos Test; 16/16 Normal.** O retry
  recusado por chat ocupado, âncora não visível ou edição de referência aparecia como
  sucesso. Sem escrita terminal, com resposta parcial ou com Stop, o histórico também
  podia copiar a última resposta da sessão. Até um retry bem-sucedido podia receber a
  resposta de um turno posterior.
- **Depois: 16/16 nos mesmos casos; suíte ampliada com 19/19 no Test.** O worker não
  confunde entrega do alarme com aceite pelo chat. O retry continua usando a mensagem
  selecionada, sem criar uma nova linha de usuário. O Test verifica a âncora salva e o
  corte antes de aceitar uma resposta terminal vinculada ao job da reexecução. Uma âncora
  alterada durante a preparação não produz corte na fixture. Recusa, ausência de final
  próprio, resposta parcial, Stop e timeout não geram sucesso nem usam outra resposta.
  O timeout no fake só pode parar o setup ou o filho do próprio retry.
- **Normal: 16 controles e 3 `Assume` na suíte ampliada.** Normal, “Executar agora”,
  retry manual do chat, RPC e Hub não passam a exigir esse recibo. Os oito casos do
  veto de custo continuam passando. O check no Main roda antes da entrada que aceitaria
  o retry. O ONCE não volta a ficar ativo; o repetente rearma, o receiver segue sem esperar
  o chat e o histórico/notificação falsa conserva a ocorrência. O retry não arma ou desarma
  uma marca de rotina e não usa uma notificação de feed como recibo.

As regressões da agenda (37 casos Test; 18 controles Normal e 19 `Assume`) e do `chat_setup`
(130 casos) passaram. A checagem estática do ciclo de permissões segue com os mesmos 24 PASS
mais duas falhas anteriores. Receiver/runners e os recortes de retry/setup/Stop do `ChatViewModel`
compilaram isoladamente contra as assinaturas de API 26, com stubs.

## Recibo do sexto delta: novos prompts disparados por alarme Test

- **Antes, sobre o quinto delta: 8 falhas em 28 casos Test.** Um chat ocupado enfileirava
  o alarme e podia atribuir outra resposta à ocorrência. Recusa, ausência de gravação final,
  resposta parcial e Stop também podiam copiar texto de outro turno. Um aviso anterior do Feed
  podia substituir a notificação do alarme recém-recusado. No Normal, 25 controles passaram
  e os 3 casos exclusivos do retry Test não se aplicaram.
- **Depois: 42/42 no Test; 28 controles Normal e 14 `Assume`.** O receiver entrega ao worker
  sem esperar a resposta. `NewSession` e `AppendToSession` esperam sessão/modelo antes de
  conferir custo na Main. Um chat ocupado, com edição/rascunho ou com envio pendente não
  enfileira o prompt recusado. Depois do aceite, só o terminal salvo pelo próprio job conta
  como resposta. Recusa, parcial, sem terminal, Stop ou timeout ficam como falha no horário
  original, quando presente. O timeout não para o job substituto. A reexecução por alarme
  segue usando a âncora existente, sem acrescentar linha de usuário.
- **Marca e contexto:** depois que o save retorna, só a linha do prompt aceito recebe uma
  marca. O horário da marca é o da ocorrência quando veio no alarme; sem horário, usa a hora
  em que o worker preparou o envio. A instrução no prompt pertence a esse turno em LEAN, BASIC e FULL;
  a proveniência confere o contexto e o ID da linha. Um turno seguinte não herda a marca,
  nem o alarme consome ou desarma a marca pendente de outro caminho. Stop antes de uma
  resposta própria não usa a resposta anterior para limpar ou apresentar o turno parado.
- **Histórico e aviso:** o histórico usa o texto terminal da ocorrência, nunca a última
  resposta da sessão. Quando o prompt verificado rende posts do Feed, o aviso especializado
  usa apenas os posts dessa resposta. Sem posts novos, usa a notificação comum da ocorrência;
  a ficha de Feed anterior não é consultada. ONCE, DAILY, alarmes sem horário, “Executar
  agora”, Normal e Hub tiveram controles locais. O receiver e as regras de rearme, edição,
  cancelamento, fallback inexato e resolução de modelo não foram alterados neste delta.

Regressões: agenda, 37 Test e 18 controles Normal (19 `Assume`); chat/Hub, 130 casos;
continuação de ferramentas, 81 casos JVM e 4 fixtures DOM; proveniência e feedback, 14 casos
JVM com rede substituída. Os 12 controles negativos de `chat_setup` falharam como previsto em
cópias temporárias. Na prova estática de permissões, 24 casos passaram e as duas falhas já
presentes em `0e78619` continuaram iguais. Receiver, runners, `TestRoutinePrompt` e recortes do
`ChatViewModel` e do Feed compilaram contra um JAR local de assinaturas de API 26 com stubs.
Não houve build Gradle nem execução em API 26. A regressão extra `model_use_direct` informou
zero falhas nas duas identidades, mas o comando excedeu o tempo limite; não conta como PASS.

## Recibo do sétimo delta: novo chat e fila local depois do alarme

- **Dois casos dedicados de `NewSession` nos dois IDs.** Um alarme abre um chat separado,
  grava fonte e vínculo de modelo e aponta o aviso para o ID criado. Outro chat continua
  ocupado com o rascunho e as linhas intactas. No Test, mudar a política enquanto o novo
  chat carrega veta o envio: o chat criado pode ficar vazio, o horário fica no histórico
  como falha de custo e DAILY rearma. Normal mantém o envio legado nesse controle.
- **Antes da correção da fila:** 5 falhas entre 49 casos Test. O término do alarme podia
  suprimir o resumo ou o erro da resposta da fila. Stop podia publicar texto anterior diante
  de um balão vazio ou reportar um aborto depois de um recibo falho, sem outro envio salvo.
  **Depois:** 51/51 Test. Normal: 30 controles e 21 `Assume`, sem mudança no fluxo legado.
- **Divisão de resultados:** o recibo fecha antes do drain. O histórico e o aviso da ocorrência
  não dependem da resposta do lote local. Só um lote salvo muda o tratamento do job no fim do stream; uma
  edição de imagem na cabeça da fila fica para o handoff já existente. O lote de texto
  não herda a marca ou o framing. O resumo se limita à resposta da vez, inclusive se o
  balão do envio em fila for anterior ao da resposta do alarme. Stop com ID incompatível
  ou com o recibo do alarme já fechado não cancela o lote. Stop da sessão continua podendo
  parar o trabalho atual. Sem uma referência de feedback diferente da anterior, o recorte
  não atribui o Stop ou o erro do lote à referência antiga.

Regressões: `scheduled`, 37 Test e 18 controles Normal; `chat_setup`, 130 casos. A prova estática
continua com os mesmos 24 PASS e duas falhas do HEAD. Remover separadamente o limite de texto
ou o veto à referência antiga fez o teste que enfileira antes da resposta do alarme falhar nas
asserções esperadas, em cópias temporárias. O recorte com o drain e os guardas de Stop/idle também
compilou contra assinaturas de API 26 com stubs. Não se executou o build Gradle.

O drain de texto e o observador usados aqui são recortes com Room/UI/provedor fakes. A saída para
edição de imagem é apenas observada, não executada. A checagem do ID de Stop é na entrada local
do runner, sem socket, conta ou outro aparelho. Uma referência de feedback diferente não é prova
de autoria do relay. `resumeQueueAfterCancel`, a UI Compose e os demais observadores em execução
simultânea não foram provados de ponta a ponta.

## Limites e próximo ensaio em Android

O veto trata mudança de política **até a entrada no chat**, no mesmo processo. Não reabre uma
ocorrência consumida, não revoga chamadas já aceitas e não promete limite de gasto. A sessão
pode já ter sido resolvida ou criada e o FGS solicitado antes do veto. O provedor continua
sujeito aos guardas de elegibilidade e transporte existentes. CLI manual, feed iniciado fora
do receiver e integrações externas não entram no veto da agenda.

Atribuir uma resposta não prova efeito de ferramenta, gravação/reabertura real ou pagamento.
Se Stop entrar durante uma gravação já iniciada, o recibo não reverte a linha gravada. Um retry
aceito ainda faz o corte de histórico que a reexecução exige. Não há promessa de rollback,
retomada depois de matar o processo ou exatamente uma execução no provedor.

P21 permanece parcial. O [handoff P21](../../../docs/TAMA_V2_HANDOFF_ANDROID_QA.md#quatro-focos-p21-ainda-not_run-no-android)
integra quatro casos ao `focus35` completo e exige o mesmo par app/sonda em `clean35`. A sonda
usa o alarme real, sem esperar o terminal no receiver, Room reaberto após parada de processo,
custo vetado, rearme com efeito de meta e Stop `call` por WebSocket loopback. Somente um
executor autorizado pode gerar esse recibo; o Stop de ID no recorte JVM permanece local.

Critérios de triagem no guest descartável, incluindo cenários além da sonda atual:

1. Conferir a entrega pelo `AlarmManager`, liberação do receiver, ONCE, avanço de DAILY e
   invalidação de ocorrência editada/cancelada. Separar o horário armado do horário de conclusão.
2. Em chat novo e existente, distinguir recusa antes do aceite, gravar uma linha própria quando
   aceito e exigir o final exato no histórico e na notificação. Usar textos distintos para a
   resposta anterior, a da ocorrência e a de um turno posterior. Reabrir para conferir o Room.
3. Exercitar revogação de custo durante readiness, SSE parcial, Stop antes/depois da linha
   nova, timeout e retry da âncora. Contar entradas e tentativas da fixture e verificar que a
   resposta, marca, contexto e Stop não passam para outro turno. Verificar posts/aviso do Feed
   separadamente da resposta terminal, com permissão de notificação controlada no guest.

Android `NOT_RUN`, `INSTALLED_BUILD=UNKNOWN`, `SECURITY_RELEASE=BLOCKED`. Estes deltas locais
não estão no kit selado de `0e78619`. Nenhum APK foi montado ou enviado, e o POCO e a entrega
`.8` não mudaram.
