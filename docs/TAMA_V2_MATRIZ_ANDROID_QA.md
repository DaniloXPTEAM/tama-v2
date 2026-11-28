# TAMA V2, matriz Android da PR #7

**Resultado B:** delta de `84c19d9`, provas host, recibos históricos separados e [kit executável de QA](TAMA_V2_HANDOFF_ANDROID_QA.md). `ORIGEM.txt` no kit fixa o SHA. Nesta revisão não houve build, instalação ou instrumentação Android. [PR #7](https://github.com/DaniloXPTEAM/tama-v2/pull/7) segue aberta, base `arena/d9e25272-tama-v2`. O pacote local `-qa-local` usa chave descartável e nunca substitui a entrega `.8`. `SECURITY_RELEASE=BLOCKED`; `ANDROID_DEVICE_PASS` não promovido; `INSTALLED_BUILD=UNKNOWN`. POCO intocado.

## Vincular a prova ao código, não ao nome do arquivo

| Fonte | O que de fato rodou | O que ficou sem prova |
|---|---|---|
| [`0745450`, job `140516979627`](https://github.com/DaniloXPTEAM/tama-v2/actions/runs/46002364437/job/140516979627) | Auditoria do `1.0.9-tama.1-teste.9-poco-qa` (532), 79.301.259 B, SHA-256 `7d8069f979b290e8e6186bad9c3f46f7496284d91b17d39633381106a625f027`, assinatura Test histórica, arm64 com tradução em API 35. Mesmo SHA instalado em dois guests; só o primeiro confirmou MainActivity, smoke **12/12**, contraste **8/8**, SSE parcial em tela, histórico no request seguinte, Room e Pip em outro PID. | Segundo guest sem recibo de launcher/bootstrap: focos sem resultado. A API 26 bootou x86_64 com `bridge=0`; sem instalação. Storage de Actions impediu a retenção, limpeza PASS, zero artefatos. Sem vídeo/PNG recuperado. |
| [`0745450`, run `46002364020`](https://github.com/DaniloXPTEAM/tama-v2/actions/runs/46002364020) | Test e Normal montaram com identidades distintas; JVM selecionado e compilação da instrumentação Test passaram. | Não foi execução em Android. Não transfere o PASS de um pacote ou SHA para outro. |
| [`8aa1642`, job `140531747133`](https://github.com/DaniloXPTEAM/tama-v2/actions/runs/46006759648/job/140531747133) | Reteste **não iniciou**, bloqueado pelo orçamento do Actions. | Zero etapas/artefatos; não executou o diagnóstico do launcher. Repetir a tentativa bloqueada não satisfaz o gate de primeira tentativa. |
| [`b0ed4a8`, job `140184214946`](https://github.com/DaniloXPTEAM/tama-v2/actions/runs/45900318853/job/140184214946) | `.9-poco` histórica, SHA-256 `28c7b850dbc1de8dd0e61e96bf4e92727e32cb55e5b109de46751d7eb800067b`: smoke 11/11 e focos 5 navegador, 2 editor, 3 Pip no mesmo APK. | OAuth/readback privado bloqueados, retenção em envelope, sem entrega. A atualização histórica sobre rebuild da `.8` ocorreu em outro run e não substitui o original. Sem uso do POCO. |
| [`1d6c804`, job `140672982690`](https://github.com/DaniloXPTEAM/tama-v2/actions/runs/46048304229/job/140672982690) | O job dedicado não iniciou por orçamento, sem nenhuma etapa. | Build, instalação, focos e entrega `NOT_RUN`. Não é falha do APK. A rota independente não usa esse job. |
| Portão de QA local, compartilhado com o hospedado | **42 testes host** da orquestração, guardas e recibos sintéticos. Uma montagem para duas fases, gitlink de fixture vindo de caminho local, recusa de insumo velho, hash diferente, foco parcial e API 26 sem prova. | Os testes não usaram SDK, emulador nem APK real. Os quatro reparos do turno preservam o nível de prova das linhas abaixo. |
| Consolidação do turno | JVM do cliente HTTP em loopback: **130 PASS + 1 Assume no Test, 93 PASS + 14 Assume no Normal**; zero falhas. **130** no host `chat_setup`, incluindo destino do erro, Retry/Resume e Stop com repositório falso. **27** provas Python: auditor do APK sintético, ADB simulado, UPDATEs reais em SQLite (3). | Sem SDK, ART, Room/Compose reais. O ambiente de QA continua indisponível; nenhum Android PASS novo. |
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
| Hub e tarefas remotas | `cloud/nanomuse_cloud/hub.py`, `HubClient`, `HubActions`, `HubTasks`, `PersistentTaskEndpoint`. Seleção de dispositivo/estado de execução quando conectado a um Hub. | **340 testes Cloud, 30 do Hub**, roteamento em ASGI e TCP loopback e cliente Kotlin com dispositivos fictícios em `8aa1642`. Respostas e Stop correlacionados com sockets/execuções ativos; não prova conexão ou aprovação em conta real, nem valida Swift/Desktop/Web. Sem deploy; não converter prova host em `SECURITY_RELEASE`. |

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
| P13 Fonte e contratos | Delta, origem, script de montagem e provas host desta PR; Android REV3/Java histórico separado. | Gradle, lint, `androidTest`, G5b/assinatura na superfície correta e contratos cruzados. |
| P14 Runtime ponta a ponta | Host local Hub/roteamento e fixtures; não executam TaskEngine Java nem integrações externas. | Jornada tarefa→resultado→recuperação no Runtime e cliente autorizados. |
| P15 Escritor único/idempotência | Ensaios Java históricos; guardas de sessão e POST nesta trilha têm outro escopo. | Multi-processo, escritor obsoleto rejeitado, idempotência de efeito durável, autoridade única. |
| P16 Modelos/BYOK | Corrigidos alvo do erro, revogação/replay e atribuição Test; wire com chaves vazias e servidor controlado. | Oito focos Android, credencial/provedor reais, custo/escopo explícitos e teste real só sob autorização distinta. |
| P17 MCP/ferramentas/skills | Implementações diversas, gates e continuação de browser em fixture. | Servidor MCP, ferramentas e skills de teste autorizados, pedir consentimento e comprovar zero efeito na recusa. |
| P18 Documentos e computador | Histórico Java/HTTP; testes host de leitura, navegação e rejeição Test. | E2E artefato/documento no Runtime, WebView atual e ações de computador/arquivos com escopo. |
| P19 Conectores/OAuth/cofre | Mapeamentos e provas host históricas. | Consentimento, conexão e revogação com conta dedicada autorizada, não nesta rodada. |
| P20 Subagentes/cancelamento | Stop de chat e Hub em recortes; cancelamento JSON da trilha Java histórico. | Pai→filho/neto, cancelamento/retomada durável em SQLite e teste após perda de processo. |
| P21 Metas/gatilhos | Deltas locais sobre `0e78619`: 37 casos JVM Test (18 controles Normal) para agenda e aceite único; 51 Test e 30 controles Normal com runners reais e chat scriptado. Inclui `NewSession`, veto durante readiness, terminal próprio, drain de texto e Stop por ID. Prompt recusado não enfileira e retry não cria outra linha. Os [quatro focos P21](TAMA_V2_HANDOFF_ANDROID_QA.md#quatro-focos-p21-ainda-not_run-no-android) agora integram `focus35`, com portão de recibos do mesmo par de `clean35`. | Android **NOT_RUN**: executar os dois guests num executor autorizado. A sonda foi preparada para entrega, reabertura, FGS, aviso, veto, meta, fila e Stop `call` por WebSocket loopback (separado do Stop local). Não prova `turn_id` autenticado, custo após aceite, exatamente uma vez no provedor ou tarefa Java. |
| P22 Memória/F-26 | UI e código local de memória/backup, `AgentDatabase` v2 da trilha Java é outra prova. | Store autoritativo, import/reimport e exclusões sem ressurreição após restart, com política aprovada. |
| P23 Pet T1/F1 | Pack e lógica preservados; contraste/cuidado de APK histórico, stubs de regras. | Cuidado/XP, estados, SL-001 e ciclo no APK atual. Sem arte ou estágios novos. |
| P24 Eventos agente→Pet | Bridge histórica, guardas de estado locais. | Eventos permitidos, únicos e sem efeito ao negar; reabrir sem XP/cuidado duplicado. |

### P25–P33: clientes e experiência

| P | Prova ou correção nesta trilha | Pendente para aceite |
|---|---|---|
| P25 Aplicativo Android | Corrigido Test, preparados `clean35`/`focus35` e verificação do selo; `0745450` é histórico. | Build/lint, MainActivity, SSE, Room, cartões/Stop, navegador, editor/histórico, avatar, Habitat e configurações. |
| P26 Dispositivo | Nenhum ensaio físico novo; guest histórico não é POCO. | Aparelho autorizado e identidade compatível. **Não usar o POCO nem mexer na `.8`**. |
| P27 Web conectado | W8 e testes host históricos, fora desta PR. | Contrato C1 seguro e E2E navegador→Runtime. Não liberar CORS geral ou credencial no JS. |
| P28 Windows | Código Electron e provas source/host históricas. | Pacote/launcher Windows x64, auditoria e uso real. |
| P29 Sync | Contrato parcial C2 com `logId`; Hub fixture não é Web→Runtime. | Consumir contrato, recuperação/legacy e dois clientes autorizados sem duplicação ou perda. |
| P30 Voz | Segmentação, sanitização e stubs; não gravação/áudio real. | Mic/STT/TTS, permissões, Stop/retomada e Gemini Live bidirecional separadamente. |
| P31 Multimodal | Dois originais, consentimento e editor em fixture; galeria e voz são superfícies distintas. | Prova Android de histórico/imagem e, fora desta QA, modelo/Agnes real, visão/PDF/custo e qualidade. |
| P32 Smart/wearable | Nada de hardware validado. | Escolher alvo autorizado e provar a jornada. |
| P33 Experiência integrada | Superfícies Android e Web existem; perfil/avatares/Pip de APK histórico. | Ver fluxo real atual, integração cruzada e identidade sem marcas visíveis indevidas. Manter licenças. |

### P34–P38: QA, segurança e liberação

| P | Estado nesta trilha | Pendente para aceite |
|---|---|---|
| P34 Segurança/privacidade | `SECURITY_RELEASE=BLOCKED`. Guardas e recibos sanitizados não são auditoria de egress real. Hub não publicado. | Isolamento, C1, dependências/SBOM, segredos, política de dados e licenças no pacote final. |
| P35 QA integrado | Entrada local e portão de recibos testados no host, sem build ou execução Android neste SHA. Relatos Java/Web não se somam a esta prova. | VM autorizada com SDK/KVM e `proot` pinado para executar `clean35` e `focus35` no mesmo par. API 26 à parte; preservar fase, exit e hashes das tentativas. |
| P36 Distribuição | Bloqueada. Chave `-qa-local` é descartável, ZIP é de QA, não APK. | Gates de assinatura, identidade e readback dos bytes finais, upgrade/rollback específico, publicação só com autorização. |
| P37 Beta | `NOT_RUN`. | Release candidate aprovada, autorização e beta integrado com provas. |
| P38 Aceite final | `NAO_HOMOLOGADO`. Nenhum gate foi promovido nesta PR. | Provas de dispositivo, Runtime, modelos/voz/ferramentas, clientes e segurança, mais aceite formal. |
