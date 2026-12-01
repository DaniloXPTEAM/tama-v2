# TAMA V2: fechamento de host

**Entrega de fonte e evidências de host, não release.** Branch `arena/cfeb18b9-tama-v2`,
base `3711f582634721f0c428091489e3776674f90ff9`. `ORIGEM.txt` no kit vincula os arquivos ao
commit, à árvore Git e aos gitlinks. O repositório GitHub indicado é público; não houve push,
disparo de workflow, release ou mudança de visibilidade. A entrega remota só pode usar um destino
privado verificado. Não houve instalação Android, chamada a provedor real ou importação do Runtime
Java. O POCO não foi consultado nem alterado.

## Retomada sobre a árvore conferida {#retomada-host}

O checkout raso trouxe o trabalho anterior sem o objeto `86a3f00f904d` e sem o seu kit. Um índice
Git temporário produziu a **mesma árvore** `7310226cf0ac155b7f63daf81e067e93f1dba786`. O checkpoint
`fb3a47f2f10045b173117b0d256c92658dd88607` preserva esse conteúdo byte a byte; não substitui o
commit nem o manifesto anteriores. A nova entrega é um delta sobre esse checkpoint.

| Falha reproduzida | Ajuste e contraprova |
|---|---|
| Hub V2: o chat ainda não estava ocupado antes do worker começar. Aceitava duas mensagens no mesmo tick ou recusava Stop antes do envio. | Reserva síncrona do turno. Stop cancela a chamada exata quando já foi enviada; antes do envio, não dispara tarefa. O callback repõe o estado ocioso inclusive se a coroutine não chegou a rodar. |
| Hub V2: um recibo negativo ou sem `ok` deixava o cartão confirmado indevidamente. | Só confirma um ACK `ok: true` ou um resultado terminal explícito do mesmo turno. Fecha sem confirmação se não houver ACK; não reenvia a decisão. |
| Desktop V2: C2 recusava o cursor com `409`, mas uma reconstrução interrompida deixava o cursor antigo e seu fallback no disco. | Descarta ambos ao confirmar divergência. A próxima consulta começa em `since=0`. Erro temporário sem divergência preserva a última projeção válida; `legacy`/`empty` não viram checkpoint. |
| Relay de teste: duas fixtures GeoIP dependiam de `CLOUD_GEOIP` da sessão. | A configuração de teste só habilita o banco sintético local, sem URLs de download. Nenhuma mudança no relay de produto. |
| Web MCP: frames em lotes distintos faziam o seletor contar a bolha **e** o anúncio para leitor de tela. | A contraprova atrasa a linha final e exige o anúncio. O teste confere uma única bolha Markdown e um único registro no histórico. Nenhuma alteração na acessibilidade ou no bundle Web. |
| Inventário Desktop: `cross-spawn` 7.0.6 e 6.0.6 apareciam no advisory crítico `GHSA-ghv9-86vm-4v8m`. | Atualizadas apenas as duas resoluções transitivas dentro das faixas existentes: 7.1.2 e 6.0.10. A auditoria do lockfile não substitui o ensaio Windows nem a auditoria do pacote. |

A jornada em Chromium fez Web → API V2 → relay → transporte DSH, verificou recarga sem reenvio,
Stop do turno pendente e resposta no mesmo chat no turno seguinte. Na volta, Desktop → Runtime
não apresentou resposta do turno anterior quando o atual terminou vazio. Trata-se de loopback com
modelo e tarefas de fixture; não é Electron empacotado nem a API Java.

Regressão da retomada: **2.216 Python** (8 pulos, 2 `live` excluídos, 64 subtestes), **184 Web**,
**208 shell Desktop** (2 pulos), **630 DSH** (8 pulos), **339 relay** (1 pulo), e **23 roteiros JVM**
com exit 0. Os recortes se sobrepõem e não se somam. A execução Python final manteve o mesmo HEAD
entre coleta e execução; a mudança de HEAD havia invalidado seis provas sintéticas de origem em uma
rodada intermediária, sem relaxar as verificações do runner. As versões, logs, hashes e limites
estão na `MATRIZ_HOST.md` do kit atual.

## Matriz da entrega recuperada (histórico) {#matriz-da-rodada}

| Superfície | Veredito no host | Limite |
|---|---|---|
| Motor Python | **2.212 PASS, 0 FAIL, 8 SKIP**, 2 `live` excluídos e 64 subtestes aprovados, em 354,47 s. `pytest -q -m 'not live' -rs` em loopback com Chromium. | MockLLM e fixtures, sem provedores reais; 5 pulos de Windows e 3 de bubblewrap. |
| Hub Python + Web MCP/Hub | **51 PASS, 0 FAIL, 0 SKIP**: 48 Hub Python, uma jornada Web ↔ Runtime ↔ transporte DSH pelo relay e duas jornadas P17 com MCP 2.3.0. | É `/api` da V2, não Web C1, Electron, W8 ou execução Android. Sem reenvio na recarga; fila e feedback em resposta antiga não confundem o resultado de um turno vazio. |
| Web V2 | `npm run check`: **184 PASS**, lint e tipos; `npm run build` passou. Build alternativo e `nanomuse/server/static/` idênticos por arquivo. `index.html` SHA-256 `eb20d28434b52a52bb3633b62bbf541e7789b950a1673918a9cc77a41bfb3085`. | Console empacotado no Runtime Python. Aviso de tamanho do chunk, não falha. |
| Plugin Desktop DSH | Build, tipos e **630 PASS, 8 SKIP, 0 FAIL**. Dois controles de resposta/progresso no socket novo falharam antes do ajuste. | Node e fixture, sem janela Electron ou pacote Windows. |
| Shell Desktop V2 e consumidor C2 | Tipos e **206 PASS, 2 SKIP, 0 FAIL**; caso de shell Windows e sonda opt-in REV7 não executados. | O cruzamento anterior **207 PASS/1 SKIP** com a REV7 é histórico. Não é W8, nem prova de dois clientes de produto. |
| Relay Cloud | **339 PASS, 1 SKIP, 0 FAIL**; o caso de permissões pulado como UID 0 no netns passou isoladamente como usuário comum. | Sem deploy. Não somar o controle avulso a uma nova regressão completa. |
| P17/P22 Python | P17 recupera autorização após reconexão, separa sessões MCP e não repete o POST de resultado desconhecido. Os dois casos Web passaram também com MCP **1.30.0**. Memória: **15 falhas no controle, 15 PASS após corrigir**, organização/recall/rollback/reabertura. | Não é F-26; Undo explícito do Python não implementa os tombstones do `AgentDatabase`. |
| Android Gradle e QA de guest | **BLOQUEADO NO HOST.** Wrapper exit **1**, preflight exit **3**, nenhum par APK/sonda. `clean35`, `focus35` e API 26 **NOT_RUN**. | JVM com stubs não substitui lint, build, ART, Compose/WebView, Room, MainActivity ou instrumentação. |

Os recortes se sobrepõem às regressões; não se somam. Os **2.204 PASS** da rodada de memória
são anteriores às mudanças do Hub. As jornadas de Chromium e o relay TCP usaram loopback,
sem rota de saída. Python 3.11.2, SQLite 3.40.1, MCP 2.3.0, Playwright 1.65.2 e Chromium
158.0.8127.0 de teste; Node 22.22.3, npm 10.9.8 e pnpm 10.11.0. Ruff, mypy, catálogos e
build VitePress foram validados no host. Os binários auxiliares e ambientes de teste não fazem
parte do produto.

A primeira regressão após o Hub teve **2.209 PASS e 1 FAIL**: a fixture do próximo relay herdava
o backoff de telemetria de outro teste. Uma pausa de fixture reproduziu `0 == 1` no teste de
proveniência. O teste passou depois de inicializar a pausa da sua própria fixture, sem mudar
telemetria do produto. Esse resultado intermediário foi preservado nos logs.

### Kotlin/JVM (sem SDK) {#kotlin-jvm}

| Recorte | Resultado observado |
|---|---|
| `chat_setup`, `run_hub.sh` | **132** e **38** casos JUnit, sem falhas, com sobreposição. Stop, fronteiras de envio e persistência com stubs. |
| `run_hub_client.sh`, `--reuse-probe`, `run_relay_client_probe.sh` | **41** JUnit, mais suíte `RemoteTaskSocketTest` **5/5** por identidade; **1/1** de reutilização de ID; **1** jornada de cliente JVM e relay ASGI por WebSocket TCP loopback. |
| `scheduled`, `scheduled_handoff` | Agenda Test **37 PASS**; Normal **18 PASS + 19 Assume**. Handoff Test **52 PASS + 1 Assume**; Normal **31 PASS + 22 Assume**. Não exercita o `AlarmManager` real. |
| Mídia `media_handlers` | Test **103 PASS + 1 Assume**; Normal **44 PASS + 60 Assume**. Fontes selecionadas, mídia e serviços de fixture. |
| Transporte `model_use_direct` | Test **131 PASS + 1 Assume**; Normal **93 PASS + 15 Assume**. Clientes HTTP reais com SSE/status/atraso em loopback; nenhum provedor. |
| Outros | Habitat **104**, continuação de ferramentas **85 JUnit + 4 Node**, sem falhas; free import, logs de ambiente, preflight de imagem e endpoints de fixture passaram. Offload passou nos cenários de identidade, registro tardio, startup e corridas de Stop/reserva/promoção. |

Os 7 controles `negative_hub.sh`, 24 `negative_hub_client.sh` e 2 `negative_incoming_call.sh`
falharam nos testes esperados, com mutações somente em cópias temporárias. Os scripts saíram 0
porque detectaram as falhas, não porque as versões alteradas passaram.

A Kotlin CLI 2.1.0 executou em JRE 21.0.8, com UTF-8 no host. ECJ 3.39.0/JRE 17.0.9
compilou JUnit e JSON-java de fontes identificadas. Okio 3.6.0 e OkHttp/MockWebServer
4.12.0 foram compilados só para testes em uma área temporária, usando modo de linguagem
1.9, pequenas adaptações de compatibilidade de fontes JVM (incluindo construtores Okio e uma
anotação de build do OkHttp) e os recursos do OkHttp. Não substituíram pins ou binários do
Gradle do aplicativo. O recibo de insumos no kit registra origens, mudanças e SHA-256 dos JARs.

## Android: tentativa e fronteira {#android-fonte-sem-apk}

A tentativa anterior de `:app:assembleTamaTest :app:assembleTamaTestAndroidTest` parou no download
Gradle **8.11.1** (`SSLHandshakeException`/EOF), antes de configurar o projeto. Na retomada, o
preflight saiu **3** mesmo com JRE 21: faltam SDK/API 36, build-tools 35.0.0, NDK r27c
(`27.2.12479018`), CMake 3.22.1, `javac`, Go e os recursos mínimos. Não foi repetida a tentativa de
TLS. O preflight dos guests também registrou falta de emulador, KVM e imagens oficiais API 35/26.
AGP **8.7.3**, compile **36**, target **35**, min **26** permanecem inalterados. Não há prova de
lint Android, par assinado ou guest nesta fonte; `ANDROID_BUILD=BLOCKED_BEFORE_CONFIGURATION` e
`APK_PAIR=NOT_PRODUCED`.

O gitlink `android/deps/proot` é `4002f4bd3dfc38eb17ab6070d4154b2843eed452`; o fetch exato em
repositório bare temporário confirmou o objeto e a árvore `93857e8fac39b5723cd478404a74168b5a90de57`.
O tar de fonte verificada tem SHA-256
`bc2ca642c27d96d3efb5ad5cc5efc888c7204d340c430ebfb9e81677cc9c17b3`. Isso não inicializa o
submódulo no checkout de trabalho nem monta PRoot/talloc/rclone/Alpine. O kit contém fonte,
recibo e logs, **não** `candidate.txt`, hashes de APK ou selos de instalação simulados. Os critérios
para o mesmo par em `clean35` e `focus35`, e para API 26 à parte, permanecem no
[handoff Android](TAMA_V2_HANDOFF_ANDROID_QA.md).

## Estado dos portões {#estado-dos-portoes}

| Portão | Estado preservado |
|---|---|
| C1 navegador | `BROWSER_RUNTIME_AUTH=BLOCKED_CONTRACT`, `WEB_UI_RUNTIME_E2E=NOT_RUN`. Host literal/porta, recusa de Origin e token são da API Java, não do Hub. Pairing inativo. |
| C2 / P29 e Windows | `P29_SYNC_PASS=PENDING`, `WINDOWS_PASS=NOT_RUN`. Evidência C2 de host não valida W8 ou clientes instalados. |
| P20 e P22/F-26 | Pendentes na autoridade de produto. P20 exige raiz/filho/neto, ramo preservado e reinício do `TaskEngine`; F-26 exige migração e reimportação no `AgentDatabase` em Android. |
| Instalação e aparelho | `INSTALLED_BUILD=UNKNOWN`, `ANDROID_DEVICE_PASS=NOT_RUN`. Portão pré-aparelho fechado. |
| Segurança e licença | `SECURITY_RELEASE=BLOCKED`, `COMMERCIAL_DISTRIBUTION=NOT_AUTHORIZED`. CycloneDX do lockfile Desktop não é SBOM do instalador. Java externo sem revisão e atribuição liberadas. |
| Aceite final | `P38=NAO_HOMOLOGADO`. Nenhum percentual do Planner alterado. |

Na auditoria do WIP, os 34 arquivos `.java` adicionados já estavam na pista de instrumentação
`androidTestTamaTest`, não no Runtime Java do Drive. Conferimos o APNG4Android no commit
`8c6e7e5ac512d99b4393cc7896ee5c7823e256d0`: 31 arquivos iguais, 2 com diferenças só de espaço e
`FrameAnimationDrawable` adaptado a `Animatable2`. O texto Apache-2.0 é idêntico ao de origem.
Avisos GPL, MIT e de terceiros foram mantidos. Essa conferência não é auditoria de todo o produto.

Leia a [matriz P01–P38](TAMA_V2_MATRIZ_ANDROID_QA.md), os [contratos e contraprovas](TAMA_V2_P13_CONTRATOS_HOST.md)
e o [status](TAMA_V2_STATUS.md). Artefatos e logs ficam em `entregas/`, ignorados no Git, com
verificação `sha256sum -c SHA256SUMS.txt`. O arquivo de fonte incremental requer a base original;
nenhum desses arquivos é uma autorização de distribuição. Os workflows históricos da árvore não
foram disparados e não devem ser reativados para usar este kit.
