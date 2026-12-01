# P13–P15: Runtime, contratos e provas no host

**Preparação sem aparelho, não homologação.** O recorte inicial comparou a trilha IA Java e o
cliente Desktop W8 com a branch TAMA V2. O delta posterior abaixo não altera esses resultados.
Os ZIPs ficaram em área temporária, fora da árvore Git. Não houve merge de fontes, build
Android/Electron, instalação, chamada de provedor ou mudança de pairing/CORS.
O [portão pré-aparelho](TAMA_V2_MATRIZ_ANDROID_QA.md#portao-pre-aparelho) permanece fechado.
A [matriz da entrega host](TAMA_V2_ENTREGA_HOST.md) separa a última regressão das rodadas históricas abaixo.

## Fontes conferidas

| Entrada privada | Readback local: bytes, SHA-256 e CRC |
|---|---|
| [IA Ordem 29 REV7](https://drive.google.com/file/d/1yOITSK5ImOigcDvhD38OXk06XRQQm4nd/view), [manifesto](https://drive.google.com/file/d/1Gf81LMmgF_Fpaf-2ouCjYQsQJLNx3K4K/view) | 8.170.397 B, `d6dc0426527dcaa0e5477199ad03a2f2c48a33f28cb73d6d369b844a783f9255`, CRC íntegro. 752 entradas, 633 arquivos regulares. |
| [Web/Desktop W8 Hardened](https://drive.google.com/file/d/13a-noCeWMFQ5a_EwoLR0cSsSIVoloRb_/view), [handoff](https://drive.google.com/file/d/1diKFUVpiBcpt0X3U5VpXMFyDUIA5Zj1Q/view) | 7.435.983 B, `344bb56db9accb38418d1eab0023070eb06eb0c3a31c2dcb185a9e9d2e0166e1`, CRC íntegro. |
| [W8 Hardened Auditada](https://drive.google.com/file/d/1YKV8Elci2ASsADQW4QAYsWZKK7OUP_iG/view) | 7.438.741 B, `636f4fa5556fd9fa887d41d58d71da6f1b7309816929cf003e2464cb5ce8fb18`, CRC íntegro. O módulo Node exercitado, `electron/lib/tama-runtime-client.mjs`, é idêntico nos dois W8: `46493cd55df73724f2ec7f82580bdc37cea8ffe8810d2e381ed1e405440c04ef`. Não é prova de igualdade do conteúdo inteiro. |

Os contratos [INT-03 REV3](https://drive.google.com/open?id=1xgIfAa21Xpwzz_FTZQmrerRVmXGU2w42),
[C1 Ordem 25](https://drive.google.com/open?id=1v_7OjTIEiGGk741PV7FUBLlkLTwHHmX7) e
[C2 Ordem 25](https://drive.google.com/open?id=1sSlX09UHDUPzD38haCNWdzYR43P2-npw) explicam as
fronteiras. Os testes abaixo usaram os próprios arquivos da REV7, que inclui ajustes posteriores
às Ordens 24/25. Por exemplo, a cópia Android de integração confere **25** fontes `rtc`, incluindo
`M01ContractClient`, embora um relatório intermediário citado no ZIP ainda fale na exclusão desse
arquivo. O script da cópia Android não foi executado. Um hash confirma a identidade dos bytes,
não autoria ou direito de redistribuição. Não foi localizado aviso de licença cobrindo os fontes
Java examinados na REV7. O W8 tem aviso MIT do OpenHands. Preserve-o e confirme a atribuição das
adições e dependências antes de incorporar fontes ou empacotar; a licença do checkout não se
estende automaticamente a esses ZIPs.

No C1, a ordem é **Host literal com a porta vinculada**, **recusa de qualquer `Origin`**, depois
**token** nas rotas que o exigem. `/v1/byok` tem fronteira própria. Pairing curto e revogável não
está ativo; não liberar `Access-Control-Allow-Origin` geral nem passar o token ao renderer.
No C2, `m0.1-events-1` limita a página a 1–500 linhas. `gen` identifica a geração persistida (128
bits); `legacy` é fraco e pode colidir quando a primeira linha coincide; `empty` é literal.
`409 E_RESYNC_REQUIRED` invalida a projeção por geração divergente ou cursor além do fim, enquanto
cursor inválido é 400. Replay é sinalizado por `X-TAMA-Replay`, não só pelo JSON do recibo.

### Revisões do Drive e decisão de integração {#origem-runtime}

A consulta posterior foi **só de relatórios e metadados**. Não baixou nem aplicou as candidatas.

| Referência | O que sustenta e o que não autoriza |
|---|---|
| [REV9 / Ordem 33](https://drive.google.com/open?id=1P11Qg9BVX9ziv_FbFcw2Bkn--FrDcx8t) | Outra árvore, de 647 arquivos (`5ce02d50…a090`), com Runtime aprovado **com ressalvas** na trilha histórica. Não é a V2 nem confirma qual revisão incorporar, qual backend é autoridade ou como parear Web/Android. |
| [Ordem 36, kit r4](https://drive.google.com/open?id=1QxSua8YhpSmV5tyJyYExFAePLoKS2r63) | Revisão do **kit de recuperação**, não da árvore REV9. O próprio relatório deixa o veredito para QA36; não foi confirmado um veredito independente para r4 nos documentos consultados. |
| [Ordem 38](https://drive.google.com/open?id=1Yk9ovd7tOVXuiW8HlQotNeAisfP8mPNJ) | Patch de skills **não promovido**. Relata 31 asserções de host e 20 de reabertura do JSON em duas JVMs, após saída ordenada. Não comprova a cascata P20 interrompida, F-26 no SQLite Android ou a inclusão no APK. A V2 já tem biblioteca e fio próprios; o teste P17 abaixo não porta o patch. |
| [Ordem 45](https://drive.google.com/open?id=1zf6BXxBX96LX0MyU7ML7bNEyiDeFKc6i) | Relata outra trilha experimental com `MuseRuntime` Java e outro APK. Não autoriza substituir a fonte da V2 nem comprova acesso real ao provedor. |

A [matriz QA34-10](https://drive.google.com/open?id=1FKbi6CLZCl4F3KBCYKTpr0u5QTp5WJlM) da REV9
lista 12 fontes Java de produto e um teste de paridade. O
[F-24 corrigido após QA34](https://drive.google.com/open?id=123yIGLn9tvdNyf1_ey6Eq-YTPS9nwXQs)
identifica `ExecutionBudget.java` como porte declarado do nanoMuse GPL-3.0, com referências MIT
separadas. Isso não torna os outros 11 arquivos contribuições originais. A
[auditoria de portes da Ordem 38](https://drive.google.com/open?id=1BSPTrTCQ6CaLrKVIMykIHrD9fqNgbnSZ)
registra um trecho de `MemoryTidy` presente em duas bases sob licenças distintas. A matriz indica
onde conferir origem e completar NOTICE/SBOM; não é parecer nem aprovação de fonte. Os registros
[O43](https://drive.google.com/open?id=1PKgFFOu2vaE8BM7EbYNAZDTP9eIJ3dOz) e
[O44](https://drive.google.com/open?id=1cUrHRwUnS3LVoEUqKBAc4fv3mJy23Aah) localizam referências
MIT de `OpenMuseAgent/OpenMuse` para leitura e limites de PDF; não dão licença à REV9 inteira.
Esse projeto é distinto de `CopilotKit/openmuse`. As referências GPL do nanoMuse continuam com
suas obrigações. Preserve avisos e licenças. `COMMERCIAL_DISTRIBUTION=NOT_AUTHORIZED`.

**Antes de incorporar o Java:** confirmar a revisão imutável e os arquivos autorizados, mapear
origem por arquivo e as obrigações do conjunto, e decidir qual Runtime recebe C1/C2. Esse contrato
precisa fixar quem grava tarefas e recibos, quem autoriza efeitos, como o cliente se autentica e
como reconstrói sua projeção ao mudar de geração. Não criar outro executor, cofre ou armazenamento
por analogia com nomes do Planner. Sem essa decisão, mantenha Java e W8 como referência e teste o
motor que já existe nesta branch. Os aceites P20/F-26 de produto seguem pendentes.

### Retomada V2 e escopo de W8 {#retomada-v2-c1-c2-w8}

- **C1:** o [contrato da Ordem 25](https://drive.google.com/open?id=1v_7OjTIEiGGk741PV7FUBLlkLTwHHmX7)
  confirma a ordem Host/porta → Origin → token, com `/v1/byok` separado. Não foi habilitado
  pareamento, proxy para a API Java, CORS geral ou token no renderer.
- **C2:** a [Ordem 26](https://drive.google.com/open?id=1YITx1PPljAnr3cqt9u6IdzIu-Flobscj) relata
  `E_RESYNC_REQUIRED` também no legado com `since>0` e `logId`. O consumidor nativo V2 não retoma
  `legacy` nem `empty`. A contraprova Node desta retomada confirmou que, após 409 e uma falha na
  primeira leitura desde 0, o cursor **e o backup** antigos não voltam no próximo sync. O controle
  503 sem divergência conserva o último cursor válido. Não houve mudança no produtor Java, na
  aprovação do contrato com o proprietário ou na leitura de `X-TAMA-Replay`.
- **W8:** o [adendo de continuidade](https://drive.google.com/open?id=16iyGeiwrEKj0pdvhXrGIln7NPsEEEED3)
  distingue a fonte operacional, a revisão de auditoria e o patch isolado de textos. O V2 não
  atualiza nenhum dos três. O patch histórico não resolve ícones ou identidade empacotada; não
  alteramos `appId`, migração, assinatura ou canais de atualização. `PACKAGED_IDENTITY_AUDIT=NOT_RUN`.
- **Hub V2:** em Chromium, uma chamada pendente recebeu Stop pelo relay com o mesmo `call` ID.
  O servidor não criou uma segunda chamada antes da reserva/limpeza do turno; só uma resposta
  do próximo turno apareceu após Stop. A decisão de aprovação exige ACK ou evento terminal do
  mesmo turno. A recarga consulta o histórico pela API V2 e não reenvia. São provas separadas de
  C1/C2, W8, Electron empacotado e P29.

## Domínios que não se substituem

| Domínio | Autoridade observada, não equivalência de nomes |
|---|---|
| Host Java da REV7 | `host_src/ai/tamagotchi/f8/runtime/`: `TamaRuntimeMain` compõe `TamaRuntime`, `LocalHttpApi` e `DurablePersistenceWiring`. `TaskEngine` em `app/.../f8/core/` usa `JsonFileTaskStore` e `PersistentAgentStore` no host. A persistência durável instala autoridade de escrita, fencing e outbox. `/v1/*` usa `X-TAMA-Token` nas rotas protegidas; `m0.1` é perfil opt-in com `RequestLedger`. |
| Android Java da REV7 | `MuseRuntime` usa `AgentDatabase` para `muse_agent.db` e `SqliteTaskStore` para `muse_tasks.db`. São fontes com `android.*`, fora da compilação JVM desta sonda. `runtime_client` é consumidor HTTP. `HttpTamaRuntimeClient.events()` lê a janela recente; `M01ContractClient.eventsSince()` manda cursor e limite, mas não manda `logId`. As duas provas JVM não substituem consumidor C2 com recuperação de geração. |
| Runtime e Web V2 | `nanomuse/server/api.py` expõe `/api/*` e WebSocket com `Authorization: Bearer` quando configurado. `web/src/api.ts` consome essas rotas. A timeline por conversa em `server/events.py` usa `before`, não cursor de geração do log Java. `nanomuse/app.py` e a CLI abrem o SQLite `GoalStore`; o agente e o servidor usam o mesmo store local. O Sentinel continua a decidir aprovações. |
| Relay, Hub e Android V2 | `cloud/nanomuse_cloud/sync.py` grava mudanças de conversas e cursor por conta na SQLite do relay. `POST /v1/events` do relay recebe telemetria, não consulta `/v1/events?since=…` de tarefas Java. Hub roteia operações para o dispositivo. A execução mobile usa o chat Kotlin/Room e `PersistentTaskEndpoint` guarda o estado de turnos remotos em `hub-turns.json`; isso não é o `RequestLedger` Java. |
| Desktop V2 e W8 | `harness/desktop/src/operator-server.ts` e o plugin V2 operam na superfície nanoMuse; não são o módulo W8. O módulo W8 Node usa loopback e `X-TAMA-Token`, e a prova abaixo carrega esse módulo real, sem renderer, IPC ou pacote Electron. |

## REV7: recorte JVM reproduzido

212 fontes Java (o conjunto puro do runner e as seis classes abaixo), ECJ 3.46.100 com `-21` e
UTF-8, Temurin 21.0.13.1+2. Cada suíte executada em namespace de rede só com `lo`, sem rotas de
saída, com diretório temporário e credenciais descartáveis de fixture. Nenhum runner de release,
SDK, APK, provedor ou serviço externo fez parte da execução. Este recorte não é a suíte completa
relatada no checkpoint REV7.

| Suíte | PASS / FAIL / SKIP | O que comprova neste recorte |
|---|---:|---|
| `C1HostOriginGeralHostTest` | 30 / 0 / 1 | Host/porta antes de Origin e token nas rotas gerais, incluindo a fronteira com BYOK. `GET /v1/health` não exige token, mas usa o guard. LAN pulada por isolamento. |
| `C2LogIdReplayHostTest` | 23 / 0 / 0 | Dois leitores de teste, paginação, reinício, geração nova mesmo com primeira linha igual, log ausente, recusa do replay `legacy` com `logId` e `since>0`. Alterar linha mantendo a mesma geração não é detectado por `logId`. |
| `M01IdempotencyHostTest` | 31 / 0 / 0 | Recibo e consulta por `requestId`, replay pós-reinício, conflito e estado `INDETERMINATE` sem repetir efeito. |
| `M01CursorE2EHostTest` | 28 / 0 / 0 | Tarefa, artefato, cursor e cancelamento/recibo, inclusive o limite de 4 MiB. |
| `FaseFRuntimeClientHostTest` | 69 / 0 / 0 | Recorte cliente Java e Runtime: controle de tarefa, cartão, aprovação e resultado com fixture. Não é o APK. |
| `TasksSingleWriterHostTest` | 28 / 0 / 0 | Três JVMs escrevem 24 tarefas persistentes no mesmo `dataDir`, sem perder linhas ou repetir IDs; fencing recusa o escritor obsoleto. Não valida o escritor da SQLite V2. |
| `RuntimeWaitingGateResumeHostTest` (compilada à parte sobre o mesmo conjunto) | 48 / 0 / 0 | A falha W3 do relatório intermediário não reapareceu na REV7. Espera por meta/tempo, reinício e aprovação tardia após cancelamento, com relógio controlado. Não prova alarmes Android. |

## Cruzamento no mesmo Runtime: o que passou e o que quebrou

Execução local de `TamaRuntimeMain <dataDir-novo> 17755 --executor none --planner deterministic
--bind loopback --durable on`, no mesmo tipo de namespace. O caso não ativou navegador, BYOK, provedor
ou executor de código. Node 22.22.3, W8 sem alterações. Uma leitura HTTP direta serviu de controle
do fio, não de segundo cliente de produto.

| Cenário | Resultado observado |
|---|---|
| Autenticação, plano e resultado | Token de fixture incorreto recebeu 401. W8 iniciou `plano: calcula 7+5; calcula 8*2` com `requestId` fixo, leu as duas etapas `DONE` e encontrou a tarefa na janela recente legada. |
| Leitura C2 | Controle HTTP: primeira página 200 com `logIdKind=gen`, segunda página usando o mesmo `logId`, cursor 1→2. **O W8 rejeitou a página válida 200** com `RUNTIME_EVENTS_PAGE_INVALID`, pois valida lista fechada de campos sem `logId` e `logIdKind`. Reconheceu o 409 de cursor fora do log como `RUNTIME_EVENT_RESYNC_REQUIRED`. Reconhecer o erro não é recuperar a projeção. |
| Recibo/replay m0.1 | No fio: `GET /v1/requests/{requestId}` confirmou um recibo; a repetição legítima devolveu 200, mesmo recibo e `X-TAMA-Replay: true`. **O W8 perdeu o marcador** e apresentou `duplicate=false`. A repetição com conteúdo divergente recebeu `E_REQUEST_CONFLICT` no fio; no W8 virou `RUNTIME_HTTP_409`. Nenhuma tarefa adicional foi criada. |
| Reinício | Encerramento ordenado e novo processo no mesmo `dataDir`: mesma tarefa, resultados e recibo, mesma geração e página no controle direto. Isso não prova recuperação W8 pelo cursor nem queda no meio de um efeito. |

## Delta verificado na branch

No código existente de `GoalStore`, duas conexões podiam ler o mesmo estado antes da escrita:
uma nota era perdida e duas etapas recebiam o mesmo índice. Os testes novos em
`tests/test_memory_goals.py` coordenam dois processos com bancos SQLite de fixture e conferem após
reabrir. Na versão anterior: uma das duas notas sumia e os índices resultavam em `1, 2, 2`. Agora
`append_note` concatena na instrução `UPDATE`; `add_step` calcula o índice e verifica a meta na
própria instrução `INSERT`. As duas notas e índices `1, 2, 3` persistem. Caso de meta excluída
continua sem criar nota ou etapa órfã. Sem migração, store adicional, mudança de aprovação ou
alteração de protocolo. É atomicidade de duas operações, **não P15 completo**: essa prova de concorrência não cobre
a autoridade de toda a V2 nem a idempotência dos efeitos do motor inteiro.

- Python 3.11.2 / SQLite 3.40.1. Regressão dirigida: **472 passaram**, 1 pulado, 1 `live`
  excluído, 33 subtestes, zero falhas. Inclui `test_memory_goals.py`, `test_goal_evaluation.py`,
  `test_goal_eval_{benchmark,recovery,tasks}.py`, `test_server.py` e `test_sync.py`.
- Separado, `cloud/tests/test_sync.py`: **25 passaram** na fixture do relay. Não é um teste C2.
  Ruff e formatação nos arquivos Python tocados, mypy em 155 fontes: sem erros.

## Retomada no motor V2 (P14, P15 e P21)

A branch usa o outbox SQLite existente em vez de criar outro Runtime. A ocorrência recebe uma
chave única e o worker grava `running` antes de iniciar o agente. O escritor de agenda de `serve`,
`daemon` ou `goals run` tem de obter a trava OS de `scheduled-deliveries.db.writer`. O terminal
admite o passe simples diretamente em `running`; o servidor só recupera `pending` comprovadamente
não admitido. Entradas legadas sem distinção entre espera e execução migram para `indeterminate`.

- `done`: a tentativa retornou normalmente, sem inferir que uma ação externa específica ocorreu.
- `indeterminate`: perdeu confirmação depois de admitida. Não repete automaticamente a ocorrência;
  o motor pausa a meta, publica aviso com ID estável se ainda houver chat local e permite conferir
  os efeitos antes de retomar manualmente.
- `cancelled`: Stop ou destino indisponível descarta o que ainda não foi admitido, sem contar
  como disparo. O ACK separado confirma a ocorrência original, não pula o próximo horário ao repetir.
  Trabalho enfileirado não é movido para outro chat nem enviado pelo Hub para rodar remotamente.

Os testes fazem `spawn` de um worker V2, passam pelo limite de chamada de provedor com fixture
local, gravam uma testemunha e matam o processo antes da confirmação. Na reabertura a testemunha
continua única, o estado fica incerto e a rotina recorrente conserva um único ACK. Outras provas:
escritor concorrente recusado enquanto o bloqueio está vivo, meta concorrente não reentra,
Stop antes e depois da admissão, chat ausente ou remoto sem encaminhamento, e guarda de privacidade
reaplicada a gatilho recuperado. Esses testes não protegem efeitos iniciados por versões antigas,
outro host, uma restauração de backup ou ferramentas externas. Também não são recuperação do
SQLite Android ou cancelamento durável da árvore de subagentes P20.

Regressão dirigida Linux/Python 3.11.2/SQLite 3.40.1: **545 passaram, 4 pularam, 1 `live`
excluído, 33 subtestes, zero falhas**. A regressão completa do host, com Chromium e sem `live`,
fechou com **2.170 passaram, 8 pularam, 2 excluídos, 64 subtestes, zero falhas**.
Ruff e formatação em `nanomuse`, `tests` e `scripts`, mypy (155 fontes): sem erros.
Sem chamadas a provedor ou uso de contas reais.

## Consumidor C2 no Desktop V2 (P27 a P29)

`harness/desktop/src/tama-runtime-sync.ts` e o [menu nativo](desktop.md#reading-a-local-tama-runtime)
leem somente a API loopback da REV7, sem usar o protocolo de conversa do relay ou do Web V2.
O processo principal requisita o token por seleção de arquivo, valida a versão em `/v1/health` e
não segue redirecionamentos. O checkpoint privado armazena só cursor, geração e referências
limitadas de eventos, sem o texto que veio no log. `gen` retoma, `legacy` só lê uma página inteira
sem checkpoint e `empty` invalida o anterior. Um `409 E_RESYNC_REQUIRED` recomeça do início, sem
misturar projeções. A consulta de `requestId` separa `PENDING`, `INDETERMINATE` e `DONE` e lê
`X-TAMA-Replay` quando presente. O menu não cria tarefas, repete requisições nem decide aprovações.

- O teste HTTP cobre 501 → 502 eventos, cursor e identidade, 409 repetido, `legacy`, `empty`,
  token revogado, resposta inválida e limite de bytes.
- O teste opt-in `tama-runtime-rev7.test.mjs` usa **dois processos Node com checkpoints distintos**
  contra a REV7 real, compilada novamente com `COMPILE_ONLY=1`, em namespace só com loopback.
  `--executor none --planner deterministic --bind loopback --durable on`, sem rede externa.
  Reinício preserva geração/recibo. Só o teste emite a ação: m0.1 repetido devolve o mesmo recibo
  com `X-TAMA-Replay: true`, conteúdo divergente dá 409. A consulta GET não é replay. Migração de
  geração para `empty`, nova geração e rotação do token não conservam cursor ou token obsoleto.
- Rode `npm run typecheck` e `npm test` em `harness/desktop`. Para incluir a prova cruzada, informe
  `TAMA_REV7_JAVA` e `TAMA_REV7_CLASSES` a partir da mesma fonte REV7 verificada, no namespace
  isolado. Não use uma instância em uso por outra pessoa. O teste abre/encerra a sua instância
  em `127.0.0.1:17755`; não inicia Electron nem empacota um instalador.

Na regressão Node 22.22.3, **207 passaram, 1 pulou, zero falhas**, incluindo o teste REV7.
`typecheck` passou. Essa execução não testa o menu desenhado pelo Electron ou a instalação.

## P17: ciclo do MCP no motor Python V2 {#p17-mcp-host}

A API de Conexões abria uma sessão MCP numa tarefa e tentava fechar seus escopos AnyIO em outra.
O teste anterior de cofre chamava o serviço direto para evitar esse caminho. A reprodução com
MCP 2.3.0 teve duas falhas: conflito de escopos ao usar a rota e um processo de fixture ainda vivo
após `DELETE` da conexão restaurada no startup. A nova sessão tem uma tarefa dona, que abre e fecha
transporte e `ClientSession` no mesmo lugar. A rota de remoção retira as ferramentas desse servidor
sem afetar os outros; ao encerrar o app, o runtime fecha também as sessões cadastradas após o boot.
Conexões do `config.toml` e a embutida ficam fora da edição pela API. Não houve troca na
política do Sentinel ou novo executor de skills.

| Prova de host | Oráculo |
|---|---|
| API → turno → Sentinel → MCP stdio | O SDK abriu um processo real de eco; o modelo foi `MockLLM`. O diário do servidor tinha **zero chamadas** em espera e na recusa, **uma** após o aceite e o texto de fato retornou à timeline. |
| Remoção e novo servidor com mesmo nome | `DELETE` retirou o processo e as ferramentas. A aprovação de uma chamada que aguardava o servidor removido não acionou nem o antigo nem o sucessor. Uma nova chamada aprovada chegou ao processo novo. |
| Start, remoção seletiva e encerramento | Um servidor restaurado foi fechado sem parar o vizinho; o vizinho respondeu e foi recolhido ao sair do app. A interrupção durante o handshake encerrou os processos pertencentes à retomada; remover antes de descobrir impediu a abertura. |

A seleção abaixo passou com o cliente MCP **1.30.0** e **2.3.0**: **18 passaram, zero falhas**
por versão, sem rota IPv4/IPv6 externa. A API foi exercitada com `TestClient`, sem navegador;
o transporte que executou a ferramenta foi **stdio**, não Streamable HTTP/SSE. A fixture é
`tests/mcp_echo_server.py`. O delta não prova o MCP remoto real, a UI Web/Android, OAuth,
o guest PyPI ou uma nova integração de skills. Fechar uma sessão não estorna uma ação já
iniciada, e o runtime não a reenvia automaticamente.

```bash
python -m pytest -q tests/test_mcp.py tests/test_server.py -k 'mcp or startup or start_grace'
```

Na rodada stdio, a regressão `python -m pytest -q -m 'not live'` no mesmo isolamento, com cliente
2.3.0, teve **2.165 aprovados, 28 pulados, 2 live excluídos e 64 subtestes aprovados**, sem falhas.
O recorte MCP/API/skills passou **141**, com um skip; sobrepõe-se à regressão.

### Streamable HTTP local: perda de resposta sem reenvio {#p17-streamable-http-host}

`tests/mcp_http_fixture.py` abre somente `127.0.0.1`, em porta efêmera. A API é exercitada com
`TestClient`, `MockLLM` e Sentinel real. Já o SDK MCP cliente faz HTTP real com a fixture, que
negocia `2025-06-18`. Seu diário em memória conta separadamente POSTs `tools/call` e efeitos.
Não há deduplicação no servidor de teste: repetir a chamada produziria outra marca.

| Cenário | Resultado verificado no fio e no turno |
|---|---|
| Cadastro, espera e recusa | `initialize` e `tools/list` ocorreram. Enquanto aguardava e depois de recusar, nenhum `tools/call` ou efeito. |
| Corte após efeito, com cursor | Um POST, um efeito e conexão cortada antes do resultado. Um `GET` com `Last-Event-ID` recuperou a resposta guardada na sessão original; não repetiu a chamada. |
| Corte após efeito, sem cursor | Um POST e um efeito, mas sem resultado confirmado ou GET de retomada. O cliente 2.3.0 retornou erro do SDK; o 1.30.0 chegou ao timeout do motor. Nos dois, timeline e modelo receberam o aviso de resultado desconhecido e de verificar o efeito antes de outra chamada. |
| Remoção e nova sessão de mesmo nome | `DELETE` encerrou a sessão anterior. Abrir e descobrir na nova não gerou `tools/call`. Só um novo pedido com aprovação própria gerou uma chamada e mais um efeito. |

Antes do ajuste, o teste sem cursor falhava nos dois SDKs: havia um efeito no diário, mas a
timeline só mostrava erro do SDK ou timeout. O motor agora distingue não ter enviado pela conexão
removida de ter tentado uma chamada sem resultado utilizável. Não mudou a regra de consentimento
nem foi adicionado reenvio de mutação. Isso não é promessa de estorno ou execução única no servidor
remoto.

```bash
unshare -Urn -- sh -eu -c '
  ip link set lo up
  test "$(ip -o link show | wc -l)" -eq 1
  test -z "$(ip -4 route show default)"
  test -z "$(ip -6 route show default)"
  python -m pytest -q tests/test_server.py -k mcp_streamable_http
'
```

Os dois cenários HTTP passaram com os clientes **1.30.0 e 2.3.0**. O recorte
`tests/test_mcp.py tests/test_mcp_bridge.py tests/test_server.py tests/test_skills.py` teve
**143 aprovados e 1 pulado** por versão. A regressão `python -m pytest -q -m 'not live'` com
MCP 2.3.0 teve **2.167 aprovados, 28 pulados, 2 live excluídos e 64 subtestes aprovados**.
As execuções usaram o isolamento acima. Os totais se sobrepõem; não os some.

A contraprova 1.30.0 encontrou um erro separado no servidor stdio `nanomuse mcp`: o adaptador
legado retornava o texto da recusa, mas descartava seu status de erro (`isError: false`). O teste
já existia e passou com a recusa marcada como erro, sem executar a ação. O ramo 2.x não mudou.
Isso não certifica todas as versões da dependência: o servidor com o SDK 1.2.0 em ambiente
compatível não abriu, pois seu `Server` não aceita `instructions`.

É uma prova de host para os casos descritos. O SSE da resposta HTTP não testa o transporte SSE
legado. Esta sonda de API não comprova provedor remoto autorizado, OAuth, navegador, Android, guest
PyPI ou uma nova integração de skills.

### Console Web embutido: aprovar após reconexão {#p17-console-web-local}

`tests/test_mcp_web.py` usa a SPA compilada, Chromium, FastAPI/Uvicorn com WebSocket autenticado e o
peer Streamable HTTP acima, em portas efêmeras de loopback. `MockLLM` propõe as chamadas sintéticas;
Sentinel e o transporte MCP não são mocks. O teste corta o WebSocket antes de entregar o segundo
cartão de aprovação, sem encerrar o turno. É um corte separado do SSE do peer, que só ocorre
**depois** do aceite e do efeito sintético.

**Antes do conserto:** os dois casos voltaram a receber `hello` na mesma página. O motor ainda
aguardava a decisão e o diário não tinha efeito, mas o cartão não apareceu no chat. O console
agora relê a janela recente da conversa aberta a cada `hello` do socket, após autenticação e
inscrição no fluxo de eventos. Não reenvia a mensagem, a decisão ou o POST MCP para reconstruir
o histórico.

| Passo no console | Oráculo da sonda |
|---|---|
| Conexões → MCP `sensitive` → chat | Descoberta no peer. Nenhum `tools/call` em espera, após **Deny** ou enquanto o novo socket não recebe uma decisão. |
| Reconexão na mesma página → **Allow once** | O cartão perdido volta a aparecer. Um POST e um efeito; com cursor, um GET de retomada recupera o resultado. Sem cursor, o chip mostra resultado desconhecido, sem GET de retomada ou outro POST. |
| Remover → readicionar com o mesmo nome | A nova sessão só inicializa e descobre. Aprovar o pedido antigo mostra `not connected`, sem efeito no sucessor. Só o novo pedido com novo aceite produz um POST e um efeito na nova sessão. |
| Recarregar o chat | Os quatro resultados ainda abrem no histórico, sem cartão pendente ou repetição. A sonda compara o diário MCP e conta as mensagens e decisões no WebSocket e as escritas HTTP da página. |

Reprodução a partir da raiz, em um ambiente Python com `.[dev,browser]` e MCP instalado. Instale
um Chromium compatível com Playwright antes de isolar a rede. Use o Chromium do Playwright ou
aponte `TAMA_QA_CHROMIUM` para o binário local. O ensaio limita a chamada a 3 s no fixture para
que o caso sem cursor também termine em MCP 1.x; o timeout do produto não mudou.

```bash
npm --prefix web ci
qa_build=$(mktemp -d)
npm --prefix web run build -- --outDir "$qa_build"
export TAMA_QA_WEB_STATIC="$qa_build"
unshare -Urn -- sh -eu -c '
  ip link set lo up
  test "$(ip -o link show | wc -l)" -eq 1
  test -z "$(ip -4 route show default)"
  test -z "$(ip -6 route show default)"
  python -m pytest -q -s tests/test_mcp_web.py
'
```

Sem `TAMA_QA_WEB_STATIC`, a prova de navegador é pulada. No Linux, **2/2 cenários** passaram com
cada SDK MCP (**1.30.0** e **2.3.0**), em Chromium **158.0.8127.0** e Playwright **1.65.2**, sem rota
de saída IPv4/IPv6. O bundle anterior falhou nos dois casos no mesmo ponto: o cartão após o novo
`hello`. `npm --prefix web run check`: **184 testes**, lint e tipos aprovados. O recorte Python
MCP/API/skills com o bundle embutido regenerado e SDK 2.3.0 teve **145 aprovados e 1 pulado**
(um teste distinto da ferramenta Browser que pede o Chromium padrão do Playwright). Esse total
inclui os dois cenários Web; não some às regressões anteriores.

Este é o Web servido pelo Runtime Python V2 em `/api`, não o cliente W8, pairing C1 ou
sincronização C2. Não comprova OAuth, provedor real, WebView, Android ou execução única no servidor
remoto.

## Memória Python atualizada durante uma chamada {#memoria-python-consistencia-local}

O `MemoryStore` da V2 tirava uma foto para a organização de memória e usava só os IDs ao aplicar
as propostas. Uma fusão podia regravar texto de uma fonte esquecida enquanto o modelo respondia.
Uma edição também podia ser substituída por uma fusão antiga ou removida por um descarte antigo.
A recuperação por significado e seus fallbacks também podiam retornar a foto anterior à espera.

- A organização só aplica a proposta se **todas** as fontes ainda corresponderem ao que o modelo
  recebeu. A conferência, a alteração e o histórico de cada operação usam a mesma transação
  SQLite. A prévia também descarta propostas obsoletas, sem alterar memória ou histórico.
- A recuperação relê as linhas depois das chamadas de embeddings. Só usa ou grava vetores para
  texto que ainda corresponde ao registro. A exclusão remove os vetores junto com a linha. Se
  outra indexação aguarda a primeira, lê a fonte atual ao entrar, em vez de enviar a foto antiga.
- Falha no histórico não deixa uma alteração pendente para a próxima gravação. Reabrir o banco
  conserva o estado mais recente. **Undo** continua explícito: o histórico do Python guarda o
  texto removido. Não é eliminação de backups, chats, dados já enviados ao modelo ou bytes de
  armazenamento, e não implementa tombstones ou migração F-26.

`tests/test_memory_consistency.py` usa duas conexões SQLite e chamadas suspensas por eventos:
API autenticada em ASGI, `MockLLM` e embeddings de fixture, sem provedor. Confere prévia e
aplicação, uma operação válida independente, reabertura, Undo, disputa no bloqueio de escrita,
falha de histórico injetada por trigger e vetores tardios. O controle com os três módulos de
memória anteriores falhou nos **15** casos; os **15 passaram** com a correção. Linux,
Python 3.11.2 e SQLite 3.40.1, só loopback e sem rota de saída IPv4/IPv6.

```bash
unshare -Urn -- sh -eu -c '
  ip link set lo up
  test "$(ip -o link show | wc -l)" -eq 1
  test -z "$(ip -4 route show default)"
  test -z "$(ip -6 route show default)"
  python -m pytest -q tests/test_memory_consistency.py
'
```

A primeira regressão ampla também expôs um erro do **teste** de navegador, não da memória:
com Playwright instalado mas sem seu binário, o `skip` lançado na thread do TestClient
interrompia o portal antes da limpeza. A contraprova com a memória anterior teve as mesmas
seis falhas. Os testes de captura e download passaram a converter a falta do binário em `skip`
na thread do teste, depois de receber um erro normal do portal. Sem Chromium, os seis casos
agora pulam e encerram; com Chromium descartável, executam as asserções de verdade.

**Regressão da rodada de memória, anterior ao delta do Hub:** `python -m pytest -q -m 'not live' -rs`, na mesma rede só loopback:
**2.204 aprovados, 8 pulados, 2 `live` excluídos e 64 subtestes aprovados, sem falhas**. Inclui
os 15 de memória e os dois do console embutido. Playwright 1.65.2 com Chromium 158.0.8127.0,
MCP 2.3.0. O Chromium de teste veio do pacote `@sparticuz/chromium@158.0.0`: cache local
provisório do Playwright para captura/download e `TAMA_QA_CHROMIUM` para o console, sem mudar
o bundle embutido ou as dependências do projeto. Os oito pulados são Windows (5) e bubblewrap (3).
Ruff, mypy e `git diff --check` passaram. Não some esta regressão às anteriores.

Esse resultado é do motor **Python**, não do `AgentDatabase` em Android; P22 segue pendente.

## Hub V2: correlacionar respostas entre dispositivos {#hub-v2-loopback}

O relay continuou roteando por conta e socket. O defeito estava nos **clientes**: o runtime Python
ou o plugin DSH podia emitir o resultado antigo no socket de substituição. Os dois agora prendem
resposta, erro e progresso ao socket que recebeu a chamada; se ele fechou, não repassam no novo
socket. O runtime fecha a coleta no primeiro estado ocioso do turno remoto, mesmo com outro turno
na fila. Só texto de assistente final e não silencioso conta, inclusive uma resposta nova com o
mesmo texto da anterior. Atualizações de eventos antigos, como feedback em outra resposta,
não contam. Sem resposta final, retorna `no_answer`, não reaproveita a última fala.

| Prova | Resultado |
|---|---|
| `tests/test_hub.py` | Contraprovas da troca de socket, vazio, progresso sem final, erro, turno local enfileirado e feedback em resposta antiga. Os dois últimos podiam devolver sucesso com o texto de outro turno; agora devolvem `no_answer` e preservam o chat. |
| `harness/dsh-nanomuse/tests/hub.test.mjs` | Resultado atrasado e erro/progresso falharam sem o vínculo ao socket; passaram com o vínculo. Não é pacote Electron. |
| `tests/test_hub_web.py` | Chromium abriu **Devices → Ask**; o POST retornou 200, mas o fragmento `#devices` voltava a se impor após cada atualização do store. Agora o link abre a seção uma vez, ou quando o fragmento muda. No chat aberto, o prompt saiu uma vez para o transporte DSH (`hub.js` compilado), a resposta apareceu uma vez e a recarga não a reenviou. O DSH também chamou o runtime e recebeu a resposta roteada; o turno seguinte vazio não recebeu a resposta anterior. |

Os servidores dessa jornada são Uvicorn e o relay V2, em TCP loopback, com conta em SQLite em
memória, tokens descartáveis, coletor GitHub/GeoIP desligados e agentes scriptados. O teste usa o
bundle Web embutido e a implementação do transporte DSH com um executor de fixture, não o app
de Desktop instalado. Primeiro prepare as dependências `.[dev,browser]`, Cloud, o Chromium e
`npm --prefix web run build` e `pnpm -C harness/dsh-nanomuse build` a partir dos lockfiles. Depois:

```bash
export TAMA_QA_WEB_STATIC="$PWD/nanomuse/server/static"
export TAMA_QA_DSH="$PWD/harness/dsh-nanomuse/lib/hub.js"
# Opcional: TAMA_QA_CHROMIUM aponta para um Chromium local compatível.
unshare -Urn -- sh -eu -c '
  ip link set lo up
  test "$(ip -o link show | wc -l)" -eq 1
  test -z "$(ip -4 route show default)"
  test -z "$(ip -6 route show default)"
  python -m pytest -q tests/test_hub.py tests/test_hub_web.py tests/test_mcp_web.py -rs
'
```

A rodada executou **51 testes, sem pulos ou falhas**: 48 Hub Python, uma jornada Hub em Chromium e
os dois casos MCP Web revalidados com o helper comum. Os dois casos MCP passaram também com o SDK
1.30.0 na mesma compilação Web. O recorte não substitui a regressão Python,
Android Test, duas instalações de Desktop, W8 ou C1/C2. Veja os totais e bloqueios na
[matriz host](TAMA_V2_ENTREGA_HOST.md).

## P20 e P22: autoridades e validação {#p20-e-p22-autoridades-e-validacao}

O [Planner Mestre](https://drive.google.com/open?id=1JZtcgpPqqA9r3YNoGN3Xc_Xr_4hBeBhP) e o
[checkpoint REV7](https://drive.google.com/open?id=1gtcPPz17_PXbxfmzXdPRmO4oz2QDPCKr) não
substituem a fonte de produto. São três trilhas:

| Trilha | Fonte e evidência | Próxima prova necessária |
|---|---|---|
| Stop remoto na V2 | Android Test: `HubActions`, `HeadlessChatRunner`, `PersistentTurns` e `PersistentTaskEndpoint`. Plugin DSH: `persistent-turns.ts`, `persistent-task-endpoint.ts`, `task.ts` e `cloud.ts`. A aceitação e sua invocação passam a ser visíveis juntas. Se o Stop exato vence a admissão do prompt, o diário grava `cancelled` antes do ACK; se o prompt ganhou, só o executor da mesma invocação pode aceitar a solicitação. | Android **NOT_RUN**: executar o [foco próprio `turn_id`](TAMA_V2_HANDOFF_ANDROID_QA.md#hub-turn-stop) no mesmo par de `clean35`. A sonda cobre preparo, execução, isolamento de outro turno e reabertura do diário por loopback. Não é o Stop `call` de P21 nem autenticação no relay. DSH: validar cliente empacotado e reconexão, não apenas processo Node. |
| P20 árvore do Runtime Java | A [Ordem 26](https://drive.google.com/open?id=1YITx1PPljAnr3cqt9u6IdzIu-Flobscj) relata `P20ProcessRestartHostTest` 10/10: pai e filho reais, `202 durable:true`, `halt(137)`, nova JVM, sem efeito repetido. `P20FencingHostTest` 6/6 testa recusa da reescrita direta por escritor obsoleto. A chamada sem autoridade pode enfileirar por IPC ou adquirir a lease; não é a mesma recusa. O [relatório v2](https://drive.google.com/open?id=1UaIz-h2uMdw3UUN1NQBU7l6ImSrVkbbT) cobre cascata até neto **entre passos**, não a durabilidade desse neto após queda. | Na fonte de produto aprovada, combinar os casos: raiz/filho/neto e outro ramo, Stop aceito, perda do processo antes de terminar a cascata e reabertura sem repetir o efeito. Conferir escopo da autoridade e a política SQLite Android. Não usar o diário Hub como `TaskEngine` ou como prova de fencing. |
| P22 F-26 | A [evidência de migração](https://drive.google.com/open?id=1G8QoDXuIp9VlrwqfTNMOvKytgQnERO8F) relata v1 **9 PASS / 12 FAIL** e v2 **21 PASS / 0 FAIL** com shim JVM + SQLite JDBC, em cópia isolada. A v2 cria `forgotten`, grava tombstone e exclusão na mesma transação e ativa `secure_delete`. O backup do Android V2 copia markdown; o `MemoryStore` Python admite undo explícito. Nenhum é o `AgentDatabase` de F-26. | Fixar a revisão/cópia aprovada. Testar abertura v1→v2 no SQLite Android, leitura do que deve sobreviver, exclusão e reimportação após reinício, sem reviver a memória excluída. Preview/recusa sem escrita; não aplicar automaticamente backup legado sem tombstones. Validar downgrade recusado e política de recuperação antes de promover o gate. |

No recorte do Hub desta branch, o Stop durante o preparo retornou `false` nos dois controles
antes da correção. Os ensaios com o delta incluem Stop antes do registro do runner, disputa com
readiness, identidade da invocação e falha de escrita sem ACK. Dois testes DSH matam o próprio
executor de fixture com `SIGKILL` após `stopped: true` e reabrem o arquivo: **antes do envio**,
`cancelled` e zero dispatch; **com envio e sem terminal**, `interrupted` e uma única marca sintética.
Nenhum reenvio ocorre nas duas reaberturas. São testes de perda de processo Linux, não de energia,
SQLite, fencing entre hosts ou cascata de subagentes. Os relatórios Java são anteriores a esta
rodada e não foram reexecutados aqui. O [F-26 R2.9](https://drive.google.com/open?id=1-enhrDfxpBgmqS1tkvpmdXQi_4nUWGa6)
relata importação após esquecimento e APKs de outra cópia, não a política de tombstones do v2
nem o Android da V2. Não usar seus resultados como aceite da migração posterior. `secure_delete`
não certifica remoção física de WAL, backups ou armazenamento do dispositivo.

- **Android host:** 38 JUnit do Hub e 132 do chat (suítes com sobreposição, não somar), em
  Kotlin 2.1.0/JRE 21 com stubs. Sete controles falharam como esperado nas cópias temporárias.
  PSI aceitou os cinco fontes Kotlin tocados; não houve compilação completa do Android.
- **DSH:** build e typecheck, **628 passaram, 8 pularam** (Windows), zero falhas, Node 22.22.3.
  O relay, sem delta, passou **30** casos na suíte separada com identidades de fixture.

Reproduza com `tests/host_android/chat_setup/run_hub.sh` e `negative_hub.sh` (dependências no
[guia do fixture](../tests/host_android/chat_setup/README-hub.md)); no DSH, use `npm run build`,
`npm run typecheck` e `node --test tests/{persistent-turns,task,device-conversations}.test.mjs`
em `harness/dsh-nanomuse`. Use diretórios descartáveis e sem provedor ou contas reais.

O conserto do consumidor V2 **não corrige o W8**, que não foi alterado. `P29_SYNC_PASS=PENDING`,
`WINDOWS_PASS=NOT_RUN`, `WEB_UI_RUNTIME_E2E=NOT_RUN` e `BROWSER_RUNTIME_AUTH=BLOCKED_CONTRACT`:
faltam dois clientes de produto, Windows empacotado e a decisão de pairing C1 antes da UI browser.

## Dependências Desktop (P34)

`npm sbom --omit=dev --package-lock-only --sbom-format=cyclonedx` produziu um inventário
CycloneDX 1.5 de 143 componentes pelo lockfile, não pelo instalador. A consulta `npm audit --omit=dev`
com npm 10.9.8 encontrou 1 alerta alto em `follow-redirects` 1.16.1. A atualização compatível
para 1.16.3 removeu o alerta e passou nos mesmos testes. Na retomada, uma nova consulta detectou
[GHSA-ghv9-86vm-4v8m](https://github.com/advisories/GHSA-ghv9-86vm-4v8m) nas duas resoluções de
`cross-spawn`. Foram atualizadas para **7.1.2** e **6.0.10**, respectivamente, sem trocar as faixas
ou as demais dependências. A nova auditoria encontrou **0 altas, 0 críticas e 9 moderadas**.
É um exame do lockfile; não é prova da execução Windows. Ainda faltam a análise da cadeia de
`file-type`/Jimp/`@computer-use/nut-js` e o SBOM, licenças,
origem, identidade e egress do pacote real. O gate `SECURITY_RELEASE` segue bloqueado.

## Próximo trabalho sem aparelho

1. **P13/P20/P22/P25/P35:** confirmar a fonte/atribuição do delta Java e o contrato de destino. O
   outbox e a memória Python da V2 não fecham a durabilidade, a migração do SQLite Android nem a
   jornada integrada. Repetir build, lint, unitários e QA em executor autorizado segundo o
   [handoff](TAMA_V2_HANDOFF_ANDROID_QA.md), com a fonte atual selada em vez do SHA base do WIP.
2. **P27 a P29/P34:** validar o pacote Windows, a identidade/atribuição e o E2E dos dois clientes.
   Não liberar CORS geral ou colocar credencial no navegador para contornar um contrato pendente.
3. **P30:** seguir o [roteiro Gemini Live](TAMA_WORLD_GEMINI_LIVE.md), sem misturar prova JVM,
   montagem, áudio Android e provedor autorizado.

`INSTALLED_BUILD=UNKNOWN`, `ANDROID_DEVICE_PASS=NOT_RUN`, `SECURITY_RELEASE=BLOCKED`,
`P38=NAO_HOMOLOGADO`. Nenhuma alteração no POCO nem liberação para diagnóstico.
