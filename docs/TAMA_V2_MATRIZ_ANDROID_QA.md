# TAMA V2, matriz Android e portões do Planner

**Branch atual:** [retomada host e recibo sem APK](TAMA_V2_ENTREGA_HOST.md#retomada-host). O Hub V2
passou no console com transporte Desktop e relay loopback, inclusive Stop e a mensagem seguinte.
O consumidor Desktop C2 agora invalida a projeção em disco antes de reconstruir. A montagem Android
continua bloqueada antes da configuração; não houve `clean35`, `focus35` ou API 26.
`P38=NAO_HOMOLOGADO`.

**Resultado B da PR #7, histórico:** delta de `84c19d9`, provas host, recibos históricos separados e [kit executável de QA](TAMA_V2_HANDOFF_ANDROID_QA.md). `ORIGEM.txt` no kit fixa o SHA. Naquele ensaio não houve build, instalação ou instrumentação Android. O pacote local `-qa-local` usa chave descartável e nunca substitui a entrega `.8`. `SECURITY_RELEASE=BLOCKED`, `ANDROID_DEVICE_PASS=NOT_RUN`, `INSTALLED_BUILD=UNKNOWN`. POCO intocado nesta revisão.

## Portão pré-aparelho: Planner primeiro {#portao-pre-aparelho}

**Ainda não está pronto para testes físicos.** O dono pediu que a preparação de todo o escopo do
Planner preceda essa etapa. Isso suspende inclusive a coleta de diagnóstico no POCO. Use o
[Planner Mestre P01–P38](https://drive.google.com/open?id=1JZtcgpPqqA9r3YNoGN3Xc_Xr_4hBeBhP) e
considere o [checkpoint REV7](https://drive.google.com/file/d/1gtcPPz17_PXbxfmzXdPRmO4oz2QDPCKr/view)
como complemento só nas linhas que ele comprova. A matriz abaixo liga os itens à branch, não
substitui o Planner nem reduz seu escopo. Nenhum percentual ou portão oficial foi alterado.

Para cada P, identifique a entrega, a fonte/artefato e a prova que falta. Termine e verifique tudo
que puder ser feito sem aparelho. Registre dependências e falhas como abertas. Nos itens que
exigem hardware, deixe implementação, ambiente, roteiro e critérios de aceite prontos; não exija
um PASS físico antes de executar o próprio teste. Não retire nem adie item sem decisão explícita
do dono. A preparação só fecha quando não houver pendência aplicável à fase sem aparelho.

| Frente | O que encaminhar antes de liberar a fase física |
|---|---|
| P01–P15, contratos C1/C2 | Preservar inventários e comparações. A [reconciliação do Drive](TAMA_V2_P13_CONTRATOS_HOST.md#origem-runtime) não identifica revisão Java aprovada para a V2. Confirmar fonte/atribuição, qual Runtime é o destino de C1/C2, quem grava e as fronteiras de execução/recuperação. `TamaRuntime`, `TaskEngine` e `AgentDatabase` não estão materializados aqui. |
| P16–P24, motor e Pet | Conferir jornadas e contraprovas sobre a fonte correspondente. No P17 há [prova V2 em host](TAMA_V2_P13_CONTRATOS_HOST.md#p17-mcp-host) com API de Conexões, aprovação, MCP stdio e Streamable HTTP local. O checkpoint REV7 relata P16/P17 públicos em outra candidata. Nenhum comprova provedor autenticado ou Android atual; não há permissão de custo ou de acesso real herdada. |
| P25/P35, Android e QA | Obter build, lint, unitários, instrumentação e recibos do Android atual em executor autorizado. Usar o mesmo par selado em `clean35` e `focus35`, com P21, MainActivity e [Stop `turn_id`](TAMA_V2_HANDOFF_ANDROID_QA.md#hub-turn-stop); API 26 em linha separada. Isso é necessário, mas não cobre todo o Planner. O [reteste de host](TAMA_V2_FECHAMENTO_REVISAO_LOCAL.md#retomada-host) passou; não há esses recibos Android para a fonte atual. |
| P27–P34, clientes e segurança | Reconciliar Web/Desktop, sync, voz, multimodal e Smart contra os contratos e superfícies corretos. Fechar as verificações possíveis sem hardware, incluindo segurança, licenças, dependências e identidade do pacote. Teste de um cliente ou versão não substitui o de outro. |
| P26/P36–P38, fase física e liberação | Deixar a candidata identificada, a conferência de assinatura/compatibilidade e o roteiro de preservação de dados prontos. Depois do portão pré-aparelho e de autorização específica, executar os ensaios físicos. Distribuição e beta têm aceites próprios. P38 continua `NAO_HOMOLOGADO`; um APK de QA não vira entrega. |

**Progresso sem aparelho:** o [recorte P13 a P15 e C1/C2](TAMA_V2_P13_CONTRATOS_HOST.md) separa
as correções do motor V2 e do consumidor Desktop nativo das provas REV7 e W8 históricas. O motor
recupera só o que não começou; o teste cruzado do Desktop V2 retomou via C2 em dois processos
Node. O [Gemini Live no Test](TAMA_WORLD_GEMINI_LIVE.md) tem prova JVM, não de Android ou do
provedor. O novo `preflight all` saiu **3**, sem SDK/NDK, JDK completo, KVM, imagens ou recursos
suficientes neste ambiente. A tentativa de montagem parou no wrapper (exit 1). O pin de PRoot
foi conferido por Git fora do checkout, sem compilar nativos. A fase sem aparelho continua aberta.
Não repetir a mesma tentativa sem corrigir os pré-requisitos, publicar, instalar no POCO ou
começar Gabi V2.

## Vincular a prova ao código, não ao nome do arquivo

| Fonte | O que de fato rodou | O que ficou sem prova |
|---|---|---|
| [`0745450`, job `140516979627`](https://github.com/DaniloXPTEAM/tama-v2/actions/runs/46002364437/job/140516979627) | Auditoria do `1.0.9-tama.1-teste.9-poco-qa` (532), 79.301.259 B, SHA-256 `7d8069f979b290e8e6186bad9c3f46f7496284d91b17d39633381106a625f027`, assinatura Test histórica, arm64 com tradução em API 35. Mesmo SHA instalado em dois guests; só o primeiro confirmou MainActivity, smoke **12/12**, contraste **8/8**, SSE parcial em tela, histórico no request seguinte, Room e Pip em outro PID. | Segundo guest sem recibo de launcher/bootstrap: focos sem resultado. A API 26 bootou x86_64 com `bridge=0`; sem instalação. Storage de Actions impediu a retenção, limpeza PASS, zero artefatos. Sem vídeo/PNG recuperado. |
| [`0745450`, run `46002364020`](https://github.com/DaniloXPTEAM/tama-v2/actions/runs/46002364020) | Test e Normal montaram com identidades distintas; JVM selecionado e compilação da instrumentação Test passaram. | Não foi execução em Android. Não transfere o PASS de um pacote ou SHA para outro. |
| [`8aa1642`, job `140531747133`](https://github.com/DaniloXPTEAM/tama-v2/actions/runs/46006759648/job/140531747133) | Reteste **não iniciou**, bloqueado pelo orçamento do Actions. | Zero etapas/artefatos; não executou o diagnóstico do launcher. Repetir a tentativa bloqueada não satisfaz o gate de primeira tentativa. |
| [`b0ed4a8`, job `140184214946`](https://github.com/DaniloXPTEAM/tama-v2/actions/runs/45900318853/job/140184214946) | `.9-poco` histórica, SHA-256 `28c7b850dbc1de8dd0e61e96bf4e92727e32cb55e5b109de46751d7eb800067b`: smoke 11/11 e focos 5 navegador, 2 editor, 3 Pip no mesmo APK. | OAuth/readback privado bloqueados, retenção em envelope, sem entrega. A atualização histórica sobre rebuild da `.8` ocorreu em outro run e não substitui o original. Sem uso do POCO. |
| [`1d6c804`, job `140672982690`](https://github.com/DaniloXPTEAM/tama-v2/actions/runs/46048304229/job/140672982690) | O job dedicado não iniciou por orçamento, sem nenhuma etapa. | Build, instalação, focos e entrega `NOT_RUN`. Não é falha do APK. A rota independente não usa esse job. |
| Portão de QA local, compartilhado com o hospedado | **42 testes host** da orquestração, guardas e recibos sintéticos. Uma montagem para duas fases, gitlink de fixture vindo de caminho local, recusa de insumo velho, hash diferente, foco parcial e API 26 sem prova. | Os testes não usaram SDK, emulador nem APK real. Os quatro reparos do turno preservam o nível de prova das linhas abaixo. |
| Consolidação do turno | A [rodada host atual](TAMA_V2_ENTREGA_HOST.md#kotlin-jvm) verificou os clientes HTTP em loopback, `chat_setup` com repositório falso e os recortes de agenda, mídia, Hub e transporte. A rodada anterior tinha **27** provas Python de auditoria de APK sintético, ADB simulado e UPDATEs SQLite. | Sem SDK, ART, Room/Compose reais. Nenhum Android PASS novo. |
| Provas host preservadas da base | **81 JVM + 4 DOM** (roteamento/navegação), **113 JVM** com stubs (voz, horários e Pip), **47 pytest** + **62 pytest**, **20 unittest** e **5 cenários** de ADB simulado na trilha anterior. Sem novo deploy. | Não são resultados de montagem, lint, WebView, mic/alarme do Android ou launcher. |

## P25 / P26 / P35: código → UI → prova e próximo critério

As classes Kotlin abaixo estão sob `android/src/android/app/src/main/java`, salvo indicação. `androidTest` e `androidTestTamaTest` são fontes de prova, nunca dados do app. As verificações pendentes usam guest novo, fixture local e aprovam apenas o que de fato exibem, persistem ou executam.

| Fluxo | Implementação e superfície visível | Prova atual e o que exigir a seguir |
|---|---|---|
| Identidade, instalação e permissões | `app/build.gradle.kts`, manifesto mesclado, `MainActivity`/alias Auto, `FirstRunSetup`. Test/Normal usam IDs e dados separados. | No APK `0745450`: auditoria de identidade, arm64, nativos/Alpine e oito hashes de arte, RPC dev desligado, abertura em API 35. Manifesto não prova concessão, revogação ou uso de cada permissão. Repetir onboarding e checks no SHA atual; API 26 só se o guest executar arm64, sem forçar instalação. |
| Chat → SSE → Room | `ChatScreen`, `ChatViewModel`, `ChatRepository`, `messages.parts_json`. Texto aparece na conversa, outra pergunta carrega histórico. | `0745450`, **PASS** no fluxo keyless loopback, inclusive `am force-stop`, outro PID e conteúdo renderizado. No reteste, exigir frames de UI, sem confundir estado no ViewModel ou HTTP 200 com texto visível. Restore de chat não prova BIDI, memória F-26 ou retomada de uma tarefa em andamento. |
| Falha de provedor, custo e Stop | `ChatViewModel.setInlineError`, `ProviderReach`, `ProviderErrorDiagnostics`, `ProviderReachCard` e `ProviderErrorDetailSheet`. No Test, gravação e limpeza usam as linhas salvas do próprio turno; sem linha não se marca resposta anterior. | Host: `OpenAIRejectionWireTest` lê o POST real e confere modelo/status por tentativa. Timeout sem cabeçalhos e conexão recusada têm prova de transporte, não status HTTP. SQLite reproduziu o carimbo legado e verificou o UPDATE por sessão, id e papel. Retry/Resume extraídos usam repositório falso; o corte de histórico do Retry manual é um caminho separado, não reescrito nesta rodada. API 35: `ProviderWireInstrumentedTest` adiciona 8 casos a `focus35` local, incluindo cartão/detalhe, reabertura pelo Room, contagem durante espera, Stop e custo. **NOT_RUN Android**, sem prova de acesso, crédito, preço, refund ou provider real. |
| Navegador Test → leitura → resposta | `BrowserTabPool`, `BrowserUseManager`, `ai.tama.tools.BrowserFollowThrough`, `BrowserSheet`, `ChatViewModel.persistToolResultMessage`. Test confere o mesmo recibo de documento antes/depois do JavaScript e após a miniatura de navegação. Normal mantém o caminho anterior. | Host: reload da mesma URL, Stop, erro, redirect, fragmento e DOM vazio. Foco `BrowserChatInstrumentedTest` exige recibo no JSON da continuação, pixels e, nos positivos do perfil de integração, um par `toolUse`/`toolResult` do mesmo ID no Room e resposta salva. O caso Stop também tenta ler durante reload travado, depois do Stop e após abrir um corpo diferente na mesma URL. **Tudo isso no WebView atual ainda é NOT_RUN**. Os callbacks públicos não fornecem ID de carga; não há promessa de distinguir todo callback tardio da mesma URL. Histórico ancorado e retorno ao fim são provas de UI, não da identidade do documento. |
| Galeria, referência e mídia | `ImageGalleryViewer`, `MediaModelsScreen`, `MediaOffloadHandler` e `OffloadPermissionManager`. Anexo #1/#2, prévias, aprovação no editor e resultado na conversa. | Smoke `0745450` chegou a duas referências; a prova de FIFO/recusas foi na `.9` histórica. Repetir `MultiReferenceEditInstrumentedTest`: cada edição aprovada uma vez, recusa e referência ausente sem POST, bytes originais intactos, prévias e histórico reabertos sem novo POST. Imagem de fixture não prova qualidade, cobrança, vídeo ou Agnes real. |
| Voz de chat e leitura | `ui/chat/voice/InlineVoiceInputPanel`, `speech/SpeechRecognitionManager`, `TextToSpeechManager`, `ReadAloudPlayer`. Ditado/transcrição e fala de resposta são caminhos distintos. | Host cobre sanitização, segmentação e release do recurso; sem prova de mic, engine, áudio, ciclo de vida ou provedor de voz no Android atual. Exigir permissão negada/aceita, transcrição previsível em fixture ou engine offline, parar e restaurar UI sem gravação residual. [Gemini Live bidirecional](TAMA_WORLD_GEMINI_LIVE.md) não está implementado; SSE HTTP ou TTS não equivalem à sessão Live. |
| Memória, backup e MCP/skills | `MemoryRepository` (arquivos locais), `MemoryManagementScreen`, `backup/BackupImporter`, `MCPRepository`, `MCPIntegrationsScreen` e catálogo de skills do app. Superfícies diferentes de histórico Room e de sync. | Inspeção; sem prova atual de write→read→reabrir, importação/remoção, ativar/desativar MCP e controle de efeito. Usar fixture local e dados descartáveis; não importar backup real nem conectar serviço MCP real. Backup do app não implementa o contrato Java de facts ou tombstones. |
| Agenda e execução em segundo plano | `ScheduledTask`, `ScheduledTaskStore` (JSON em SharedPreferences), `ScheduledTaskManager`/`AlarmManager`, `ScheduledTaskAlarmReceiver`, `ScheduledAgentRunner`, `HeadlessChatRunner`, `ScheduledTasksScreen`. | Host P21: `tests/host_android/scheduled/README.md` cobre escrita, identidade e aceite do alarme com executor falso. `tests/host_android/scheduled_handoff/README.md` usa runners reais, chat scriptado e Room falso. Prompt novo e retry Test exigem terminal salvo pelo próprio job. Casos dedicados verificam o chat separado de `NewSession`, o alvo do aviso e o veto durante readiness. O recorte do drain de texto separa o resultado do alarme, o resumo e o Stop do lote local. `focus35` exige sonda P21 de entrega, persistência, notificação e Stop em Android; essa execução segue **NOT_RUN**. |
| Dispositivo, arquivos e sandbox | `sandbox/PRootKernel`, `sandbox/offload/DeviceOffloadHandler`, `io.github.nanomuse.hands.HandsOffloadHandler`, seletor de arquivos/fotos e configurações do app. | Auditoria prova payload, não acesso e execução. Ensaio com fixture em pasta permitida, gesto real de autorização, recusa sem efeito e retorno do resultado vinculado à solicitação. Sem habilitar Shizuku/acessibilidade ou conceder acesso amplo nesta QA; sem apps/dados pessoais. |
| Perfil, avatares e Mundo F1 | `io.github.nanomuse.avatar`, `ui/profile`, `io.github.nanomuse.pet.PetStore`, `ai.tama.pet`, pack `tamaHabitatCarePreview/assets/pet/pip-care/`. Abas, perfil, Habitat e cuidado com Pip. | `0745450`: perfil/avatar, cuidado, XP/reabertura. `.9` histórica: 3 focos de pack, pausa e movimento reduzido. Host cobre regras locais, não UI/renderização. Preservar pack de oito arquivos e os MP4 existentes; pedir somente prova de F1 no mesmo SHA, sem ativar fases ou substituir arte. Cadência no POCO é outra prova. |
| Hub e tarefas remotas | `cloud/nanomuse_cloud/hub.py`, `HubClient`, `HubActions`, `HubTasks`, `PersistentTaskEndpoint`. Seleção de dispositivo/estado de execução quando conectado a um Hub. | **340 testes Cloud, 30 do Hub**, roteamento em ASGI e TCP loopback e cliente Kotlin com dispositivos fictícios em `8aa1642`. Respostas e Stop correlacionados com sockets/execuções ativos. A nova [sonda `turn_id`](TAMA_V2_HANDOFF_ANDROID_QA.md#hub-turn-stop), ainda **NOT_RUN**, exige isolamento, Room e diário reaberto no mesmo par. Não prova conexão ou aprovação em conta real, nem valida Swift/Desktop/Web. Sem deploy; não converter prova host em `SECURITY_RELEASE`. |

## O que não veio da trilha Java do Drive

| Referência | Evidência no contexto original | Limite neste checkout |
|---|---|---|
| [Planner v2](https://drive.google.com/open?id=1e_ZC0c_wfyk-yEAqCjgNBlil4CSqdNEa) P13–P15 e [INT-03 REV3](https://drive.google.com/open?id=1xgIfAa21Xpwzz_FTZQmrerRVmXGU2w42) | `TamaRuntime`/`TaskEngine`, Java `base_r4`, `v1/m0.1`, ledger/replay. Recibo P15 `2.409/0/13`, sonda `8×34`, **host**; não APK/Windows. | Não localizados como implementação nesse checkout. Kotlin/Room e o relay Hub não incorporam essa API por usarem nomes ou problemas semelhantes. Não criar runtime ou store paralelo para casar a planilha. |
| [Planner v9](https://drive.google.com/open?id=1hWZ7hsJ8uRjFOwPYJdhmZrj4wIFb4nU) P20/P21 | Concorrência `POST /cancel`, estado JSON/JSONL, recibo de **41/0/0** no host para P21. | Não valida `AlarmManager`, notificação, recebedor Android, Stop no chat ou perda de processo deste app. |
| Planner v9 P22, [Planner v10](https://drive.google.com/open?id=1-chAkaHXzksHItL3ezZN1d-NDOvnBZMR) P16-C | Facts/import sem tombstones nem contrato HTTP demonstrado no P22. BYOK single-user loopback, `deterministic-fallback` sujeito a decisão; provedor real não rodou. | Não endossa memória Android, reimport de exclusões, qualquer BYOK real ou fallback automático do APK atual. |
| [C1](https://drive.google.com/open?id=1v_7OjTIEiGGk741PV7FUBLlkLTwHHmX7) e [C2](https://drive.google.com/open?id=1sSlX09UHDUPzD38haCNWdzYR43P2-npw) | Host/Origin/token da API local, pairing `BLOCKED_CONTRACT`; cursor `logId` e `409 E_RESYNC_REQUIRED`; `P29_SYNC_PASS=PENDING`. | Não é WebView, não é RPC dev desligado do smoke e não é o protocolo dos sockets Hub. Sem homologação Android→Web/Desktop/Smart. |
| [Roteiro P25](https://drive.google.com/open?id=16jGbdYp5tstCcvUfrdgw6DrcAl9Kfc3r) | Referência Java min29 com `SystemBars.java`; lint `NOT_RUN_ENV`, erros históricos sem XML. | Esta árvore Kotlin/Compose tem min26, compile36 e target35. Não copiar correção Java nem promover lint, API 26, POCO ou P38 sem prova na superfície correspondente. |

## Nove contratos da correção Test

O nível de prova abaixo é o mais alto desta revisão, não o de um APK anterior. Um POST observado é só a tentativa da fixture, não cobrança ou confirmação de efeito remoto.

| Contrato | O que foi corrigido ou verificado | Falta no APK atual |
|---|---|---|
| 1. Um erro não altera outro turno | O Test liga a bolha aos ids gravados, exclui rascunhos em fila como corte e filtra a gravação/limpeza por sessão, id e papel. SQLite rejeita id ausente, usuário e outra sessão; a fixture de VM cobre captura anterior à suspensão. | Room real, incluindo erro depois de uma resposta/ferramenta do próprio turno. Não se reparam carimbos antigos nem se presume todo caminho de retry manual. |
| 2. HTTP 403 preserva a resposta anterior | SQL legado reproduz 403 gravado em `old-reply`; SQL exato e recorte JVM conservam a linha. A fixture wire devolve 403, não saldo. | `provider-403` compara a linha completa e reabre VM/Room; `clean35` confirma também na MainActivity e após parada real. |
| 3. Falha sem resposta salva aparece no chat atual | Recorte JVM garante que não haja UPDATE de assistente anterior; a UI mantém erro no turno aberto sem persistir bolha fantasma. | Cartão/detalhe dos quatro HTTP, veto visível e nenhum assistente extra. A ausência do cartão após reabrir é esperada quando não havia linha. |
| 4. Timeout depois do POST não vira HTTP | OpenAI/OkHttp enviou um POST em loopback e não recebeu cabeçalhos. Cadeia de `SocketTimeoutException`, sem número HTTP. | Prova do cliente JVM somente; UI/timeout de produção não medidos no guest. |
| 5. Conexão recusada não vira 401/403/429 | Porta reservada sem listener, `ConnectException` e nenhum status HTTP no cliente. | UI de transporte ainda não provada no Android. |
| 6. Stop durante 429 impede reenvio | Retry só para 429 ordinário elegível; espera cancelável e rechecagem de Job antes do dispatch. Recorte JVM impede limpeza de resposta anterior já selada. | `provider-429-stop`: Stop real, 1 POST mesmo após o prazo, nenhum assistente novo; não cancela o POST que já chegou. |
| 7. Revogação impede reenvio | O guard Test acompanha a identidade do consentimento por turno. Loopback: revoga e reativa antes de `execute()`, sem segundo POST; nova intenção pode usar grant novo. Controle 503 com `Retry-After: 0` exclui o reenvio implícito no Test, Normal mantém o caminho anterior. | `provider-cost` (0 POSTs) e `provider-cost-retry` (1 POST) com UIs, contagem e Room. Não é bloqueio retroativo nem prova para todos os serviços. |
| 8. Fechar e reabrir conserva o estado certo | SQLite fecha/abre o arquivo e confere UPDATE; prova histórica Android não transferível. | Nova VM no foco 403, e parada real no `clean35`: PID ativo→ausente→outro PID, Room, pedido, tela, Pip/XP e mesmo APK. |
| 9. Sem duplicação nem modelo trocado | Host valida modelo/POST por tentativa e a proteção contra replay implícito. O Test carrega a atribuição do cliente da tentativa até a escrita do assistente, em vez de reler o seletor. | `provider-429-retry`: 2 POSTs após espera, 1 nova linha, trocar seleção enquanto SSE está aberto e verificar modelo/instância persistidos. Sem garantia de exatamente uma execução em provedores remotos ou de retomada após falhas fora da fixture. |

## Grupos do Planner P01–P38

Mapa de escopo, não reavaliação de maturidade. Nomes referenciados no [Planner Mestre de 10/11](https://drive.google.com/open?id=1JZtcgpPqqA9r3YNoGN3Xc_Xr_4hBeBhP). «Histórico» significa outra revisão ou linhagem; «host» não significa Android; «pendente» não vira PASS por existir implementação ou teste preparado.

### P01–P12: inventários e comparações históricas

| P | Prova que existe | Não refazer / o que falta |
|---|---|---|
| P01 Arquitetura | Comparativo OM01/REA/OpenMuse/nanoMuse documentado. | Não é agência completa; integrar pela fonte canônica. |
| P02 Inventário da memória/autonomia | Mapeamentos F16/F-26/M0.1. | Avaliar a prova funcional em P22, sem novo store. |
| P03 Ferramentas/MCP/segurança | Inventário e contratos documentados. | P17/P34 são as integrações, não repetir a pesquisa. |
| P04 Subagentes | Escolha e reaproveitamento F15 históricos. | Provar cancelamento/autoridade em P20. |
| P05 Modelos/dispositivos | Inventário ModelBackend e superfícies. | P16/P30/P31 exigem teste real autorizado. |
| P06 OM01 | Consolidação parcial/documental, outra linhagem. | Preservar origem e versões; sem novo aceite por este kit. |
| P07 Interface Web | Comparativo OM02 R1–R3. | Validar W8 ou sucessora no P27, sem alterar identidade. |
| P08 Tarefas/eventos/aprovações Web | Adaptadores e bridge mapeados. | P27/P29 precisam de cliente conectado. |
| P09 Documentos/browser/artefatos | Comparação OM02 histórica. | Web E2E depende de C1, separado do WebView. |
| P10 Desktop comparativo | Entrada Electron estudada. | P28 exige app Windows empacotado e aberto. |
| P11 Continuidade de clientes | Sessões/reconexão mapeadas. | C2 e dois clientes reais no P29. |
| P12 Fechamento OM02 | R1–R3 documentais. | Sem recomeçar OM02 ou contabilizar como produto aceito. |

### P13–P24: Runtime, agente, memória e Pet

| P | Prova ou correção nesta trilha | Pendente para aceite |
|---|---|---|
| P13 Fonte e contratos | [REV7 verificada e comparada](TAMA_V2_P13_CONTRATOS_HOST.md), sem importar Java. P13/INT-03 Java, W8 e V2 têm evidências separadas. | Atribuição do delta, contrato de destino, Gradle/lint/instrumentação e provas cruzadas nas superfícies corretas. |
| P14 Runtime ponta a ponta | REV7 + W8 Node executou um plano de duas etapas. Na V2, perda real do worker com efeito sintético, reinício e ACK único foram testados. | Jornada completa no consumidor de produto, com decisões e recuperação. O W8 não retomou via cursor C2. |
| P15 Escritor único/idempotência | REV7: 28/0 na suíte de três JVMs e 31/0 de idempotência. Na V2, notas/índices atômicos e trava local da agenda (`serve`, `daemon`, `goals run`); teste de disputa e perda de processo. | Escritor de produto e isolamento entre hosts e binários. Não há promessa de efeito externo exatamente uma vez. |
| P16 Modelos/BYOK | Corrigidos alvo do erro, revogação/replay e atribuição Test; wire com chaves vazias e servidor controlado. | Oito focos Android, credencial/provedor reais, custo/escopo explícitos e teste real só sob autorização distinta. |
| P17 MCP/ferramentas/skills | [Host Python V2](TAMA_V2_P13_CONTRATOS_HOST.md#p17-mcp-host): descoberta, recusa sem efeito e remoção seletiva no stdio. [Streamable HTTP local](TAMA_V2_P13_CONTRATOS_HOST.md#p17-streamable-http-host): retomada com cursor e resultado desconhecido sem cursor, sem novo POST. [Web embutido em Chromium](TAMA_V2_P13_CONTRATOS_HOST.md#p17-console-web-local): cartão recuperado na reconexão, troca de sessão e histórico sem replay. | Conector remoto autorizado, Android, skills e consentimento nas superfícies restantes. A sonda Web usa o Runtime V2, não autoriza pairing C1, C2 ou o cliente W8. O patch Java de skills não foi portado. |
| P18 Documentos e computador | Histórico Java/HTTP; testes host de leitura, navegação e rejeição Test. | E2E artefato/documento no Runtime, WebView atual e ações de computador/arquivos com escopo. |
| P19 Conectores/OAuth/cofre | Mapeamentos e provas host históricas. | Consentimento, conexão e revogação com conta dedicada autorizada, não nesta rodada. |
| P20 Subagentes/cancelamento | [Provas separadas](TAMA_V2_P13_CONTRATOS_HOST.md#p20-e-p22-autoridades-e-validacao): Ordem 26 relatou pai/filho após queda no JSON host Java. Na V2, Stop de turno remoto aceito pode impedir o envio no Android Test e DSH. O diário DSH foi reaberto após perda de processo de fixture. | Cascata durável pai/filho/neto na fonte de produto, SQLite Android, fencing na configuração final. Rodar a sonda `turn_id` no app atual e manter distinta a prova de relay autenticado. |
| P21 Metas/gatilhos | Deltas locais sobre `0e78619`: 37 casos JVM Test (18 controles Normal) para agenda e aceite único; 51 Test e 30 controles Normal com runners reais e chat scriptado. Inclui `NewSession`, veto durante readiness, terminal próprio, drain de texto e Stop por ID. Prompt recusado não enfileira e retry não cria outra linha. Os [quatro focos P21](TAMA_V2_HANDOFF_ANDROID_QA.md#quatro-focos-p21-ainda-not_run-no-android) agora integram `focus35`, com portão de recibos do mesmo par de `clean35`. | Android **NOT_RUN**: executar os dois guests num executor autorizado. A sonda foi preparada para entrega, reabertura, FGS, aviso, veto, meta, fila e Stop `call` por WebSocket loopback (separado do Stop local). Não prova `turn_id` autenticado, custo após aceite, exatamente uma vez no provedor ou tarefa Java. |
| P22 Memória/F-26 | [Consistência do `MemoryStore` Python](TAMA_V2_P13_CONTRATOS_HOST.md#memoria-python-consistencia-local): 15 testes sem rede externa sobre organização, recall, rollback e reabertura com Undo explícito. Na [trilha Java](TAMA_V2_P13_CONTRATOS_HOST.md#p20-e-p22-autoridades-e-validacao), `AgentDatabase` v2 teve 21/0 no shim em cópia isolada. O backup de markdown é outro domínio. | Validar a fonte e política aprovadas: migração no SQLite Android, reimportação com tombstones e nenhuma ressurreição após reiniciar. |
| P23 Pet T1/F1 | Pack e lógica preservados; contraste/cuidado de APK histórico, stubs de regras. | Cuidado/XP, estados, SL-001 e ciclo no APK atual. Sem arte ou estágios novos. |
| P24 Eventos agente→Pet | Bridge histórica, guardas de estado locais. | Eventos permitidos, únicos e sem efeito ao negar; reabrir sem XP/cuidado duplicado. |

### P25–P33: clientes e experiência

| P | Prova ou correção nesta trilha | Pendente para aceite |
|---|---|---|
| P25 Aplicativo Android | Corrigido Test, preparados `clean35`/`focus35` e verificação do selo; `0745450` é histórico. | Build/lint, MainActivity, SSE, Room, cartões/Stop, navegador, editor/histórico, avatar, Habitat e configurações. |
| P26 Dispositivo | Nenhum ensaio físico novo; guest histórico não é POCO. | Aparelho autorizado e identidade compatível. **Não usar o POCO nem mexer na `.8`**. |
| P27 Web conectado | C1 REV7 histórico: 30/0 em loopback, LAN pulada. Módulo W8 Node autenticou. [Web V2](TAMA_V2_P13_CONTRATOS_HOST.md#hub-v2-loopback) passou em Chromium via `/api` e Hub, não via C1. | `WEB_UI_RUNTIME_E2E=NOT_RUN`, `BROWSER_RUNTIME_AUTH=BLOCKED_CONTRACT`: pairing aprovado e prova navegador→Runtime Java. Não liberar CORS geral ou credencial no JS. |
| P28 Windows | O Desktop V2 ganhou menu nativo de eventos/recibos. Typecheck e testes Node não iniciam Electron. | Pacote/launcher Windows x64, auditoria, identidade e uso real. |
| P29 Sync | O consumidor Desktop V2 retoma `gen`, trata `legacy`/`empty`, 409 e recibos. Um 409 invalida também o fallback quando o rebuild falha; sem divergência, erro transitório preserva o cursor. Dois processos Node passaram com a REV7 real em rodada histórica. W8 intacto. | Dois clientes de produto com reconexão e recuperação sem perda. Relay/Hub são outra prova. `P29_SYNC_PASS=PENDING`. |
| P30 Voz | [Gemini Live](TAMA_WORLD_GEMINI_LIVE.md) separado no Test, com 17/17 JUnit no host (sem captação ou egress reais). | Build, permissões, foco e áudio Android; aceites STT/TTS e Live autorizada separadamente. |
| P31 Multimodal | Dois originais, consentimento e editor em fixture; galeria e voz são superfícies distintas. | Prova Android de histórico/imagem e, fora desta QA, modelo/Agnes real, visão/PDF/custo e qualidade. |
| P32 Smart/wearable | Nada de hardware validado. | Escolher alvo autorizado e provar a jornada. |
| P33 Experiência integrada | Superfícies Android e Web existem; perfil/avatares/Pip de APK histórico. | Ver fluxo real atual, integração cruzada e identidade sem marcas visíveis indevidas. Manter licenças. |

### P34–P38: QA, segurança e liberação

| P | Estado nesta trilha | Pendente para aceite |
|---|---|---|
| P34 Segurança/privacidade | `SECURITY_RELEASE=BLOCKED`. No lockfile Desktop, um alerta alto anterior e o crítico de `cross-spawn` foram corrigidos; restam 9 entradas moderadas. SBOM de lockfile, guardas e recibos não auditam o pacote. | Isolamento, C1, dependências/SBOM do pacote, segredos, política de dados e licenças. |
| P35 QA integrado | Entrada local e portão de recibos testados no host; PRoot pinado e verificado. Preflight 3, sem build ou execução Android. Relatos Java/Web não se somam a esta prova. | Não há executor Android autorizado disponível nesta rodada. `clean35` e `focus35` exigem o mesmo par selado, API 26 à parte; preservar fase, exit e hashes das tentativas. |
| P36 Distribuição | Bloqueada. Chave `-qa-local` é descartável, ZIP é de QA, não APK. | Gates de assinatura, identidade e readback dos bytes finais, upgrade/rollback específico, publicação só com autorização. |
| P37 Beta | `NOT_RUN`. | Release candidate aprovada, autorização e beta integrado com provas. |
| P38 Aceite final | `NAO_HOMOLOGADO`. Nenhum gate foi promovido nesta PR. | Provas de dispositivo, Runtime, modelos/voz/ferramentas, clientes e segurança, mais aceite formal. |
