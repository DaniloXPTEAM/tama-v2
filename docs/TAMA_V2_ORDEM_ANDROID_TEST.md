# TAMA V2 Test: integração Android e recibo da PR #7

## Retomada atual: execução independente do Actions

A ordem ativa está no [handoff de QA Android](TAMA_V2_HANDOFF_ANDROID_QA.md): validar a fonte exata e o `proot` pinado, montar uma vez, rodar `clean35` e `focus35` em dois guests novos com o mesmo par, cruzar os recibos, corrigir e repetir as etapas afetadas. A entrada `tama-local-qa.sh` não aguarda a liberação do Actions e não envia APK. A VM e os insumos locais continuam necessários para rodar Android.

**Situação:** a rotina local tem prova no host com recibos sintéticos. Montagem, instalação e jornadas Android da revisão atual continuam `NOT_RUN`; o diagnóstico `provider-403` sozinho não fecha os oito focos. A [matriz P01–P38](TAMA_V2_MATRIZ_ANDROID_QA.md) separa o que foi verificado no host, o histórico de outras fontes e o que pede Android, hardware ou autorização. Sem novo APK, sem POCO, sem promoção de P38 ou de `SECURITY_RELEASE`. As seções seguintes registram a trilha hospedada histórica, não uma instrução para disparar outro run.

## Qual código está sendo validado

A linha de trabalho é `arena/a4704b56-tama-v2` na [PR #7](https://github.com/DaniloXPTEAM/tama-v2/pull/7). Cada prova está vinculada ao commit e ao hash do APK que a produziu. Não tratamos a candidata Java do Drive, a PR #1 do outro repositório ou a `.9` de `b0ed4a8` como prova desta fonte. Base imediata desta revisão: `caf0d5d29dbf21267f6e336e20b19417f94c9551`. A QA usa o pacote `ai.tama.assistant.tamav2test`, versão esperada `1.0.9-tama.1-teste.9-poco-qa` (532, arm64-v8a, API 26–35), separada da `.9` histórica pelo nome e pelo hash. O auditor de entrega normal não aceita o sufixo `-qa`.

**Não é um APK de instalação.** O novo workflow publica recibos sanitizados por padrão, não o APK, e não contata o Drive. O APK de instrumentação não entra no APK do app. A validação do upgrade a partir da `.8` original e a entrega privada continuam fora desse job; o rebuild da `.8` não substitui os bytes originais. `SECURITY_RELEASE=BLOCKED`; `INSTALLED_BUILD=UNKNOWN`. Não instalar por cima, desinstalar nem limpar o POCO. Nenhuma implantação do Hub ou chamada a modelo real nesta revisão.

## Matriz Drive × checkout

| Fonte e garantia daquele contexto | Correspondência nesta branch | Veredito atual |
|---|---|---|
| Planner v2, P13–P15, e [INT-03 REV3](https://drive.google.com/open?id=1xgIfAa21Xpwzz_FTZQmrerRVmXGU2w42): API local do `TamaRuntime`, tarefas/recibos `m0.1`, aprovações e retomada no host | `ChatViewModel` + Room + executores nanoMuse são o caminho do APK. Não foram localizados `TamaRuntime`/`TaskEngine` do pacote Java `ai.tamagotchi.f8` neste checkout. | Contrato host histórico, não integrado por equivalência de nome. Sem novos endpoints ou segunda fonte de verdade. |
| [C1 ORDEM 25](https://drive.google.com/open?id=1v_7OjTIEiGGk741PV7FUBLlkLTwHHmX7): Host/Origin antes do token em `/v1/*`, testado no host | Não é o navegador WebView do chat, nem o Hub WebSocket da cloud. A QA não liga RPC, pareamento ou CORS. | C1 Android/Web não demonstrado; sem promoção de segurança. |
| [C2 ORDEM 25](https://drive.google.com/open?id=1sSlX09UHDUPzD38haCNWdzYR43P2-npw): `logId`, cursor e ressincronização em `events.jsonl` | Android guarda chat no Room. Hub usa `turn_id` de aplicação e IDs efêmeros por transporte. Não introduz o log C2. | P29 não demonstrado com clientes reais Android/Web. |
| Planner v9/v10, P20–P22/P16-C: cancelamento, facts/import e BYOK single-user em fixtures | Arquivos de histórico descrevem limites, inclusive ressurreição de informação apagada e fallback de provedor. A QA usa `OpenAI` compatível injetado apenas na configuração do guest, sem chave. | Sem prova de memória/facts por esse contrato, de executor durável geral ou de provedor ao vivo. |
| [Roteiro P25](https://drive.google.com/open?id=16jGbdYp5tstCcvUfrdgw6DrcAl9Kfc3r): `minSdk=29` na árvore Java, lint `NOT_RUN_ENV`; 7 erros históricos sem relatório | APK atual tem `minSdk=26`, Kotlin, Compose, `compileSdk=36`. Não aplicar patch histórico de `SystemBars.java` sem código e diagnóstico correspondentes. | Lint histórico não reclassificado. QA Android atual depende do runner e do ABI. |
| [Ciclo e15feb1](https://drive.google.com/open?id=1h6vXYLeBt12n_-Vwn171U4FA1MLov5fB), T01–T18 | [Ciclo agente/ferramenta do checkout](TAMA_V2_CICLO_AGENTE_FERRAMENTA.md); navegador e referência têm provas focadas distintas. | Cobertura abaixo, não homologação completa. |
| Mundo F1, Pip e avatar | Mesmo catálogo aprovado (8 arquivos verificados por hash) e avatares; nenhuma troca de arte, regra de XP, envelhecimento ou estado memorial. | Play/cuidado nos focos; cadência física, fases definitivas, áudio e vídeo não inferidos. |

## Verificações desta revisão

| Caso | O que se mede | Resultado no primeiro run `46002364437` e no host |
|---|---|---|
| Hub: transporte e conexão | IDs de despacho opacos separados dos IDs do chamador; só os dois sockets do despacho recebem/produzem os frames. Stop exato não seleciona uma execução posterior ou de outro dispositivo. | 340 testes Cloud passaram na revisão de host mais recente, incluindo 30 do Hub. Sondas diretas, ASGI e TCP loopback, inclusive com `HubClient` Kotlin real, passaram com dispositivos fictícios. Swift, Python, TypeScript: contrato revisado, não homologados em aparelhos. |
| APK, instalação limpa e MainActivity | Auditoria `aapt`/`apksigner`/payload; hash do `base.apk` relido; ABI do processo; cercas IPv4 e IPv6; sem RPC de desenvolvimento. Onboarding, chat, referência, abas, perfil/avatar, ajustes e Habitat por UI. | **PASS** na instalação limpa API 35 x86_64 com `libndk_translation.so`, SHA idêntico ao APK auditado, **12/12** passos, **8/8** amostras de contraste e zero marcadores de crash/ANR do app no smoke. |
| Chat em streaming, Room e reabertura | O fixture segura a resposta final até a UI mostrar o fragmento. O segundo turno carrega o anterior. Depois de `am force-stop`, outro PID precisa renderizar a resposta salva e reler o estado de cuidado. | **PASS** no mesmo APK API 35: fragmento antes do final; histórico no request; novo PID e resposta Room renderizada após parar; cuidado e XP preservados. Resposta sintética, não avaliação de raciocínio ou de serviço externo. |
| Navegador | Loopback, anime simulado, HTTPS público de origem fixa, 404, histórico/IME, documento vazio, redirect local, timeout, Stop do navegador e aba desaparecida. Recebimento HTTP não conta como leitura da página. | **Sem resultado nos focos.** O segundo guest instalou o mesmo APK, mas o runner terminou antes do recibo de abertura e de `poco-bootstrap`. Tela focada usa `ReferenceComposeHost`; não equivale à navegação completa da Activity. Stop chama o callback do navegador, não prova cancelamento de todas as ferramentas. |
| Editor e Pip | Galeria, FIFO, aprovação separada, recusa sem POST e originais; Pip em movimento, pausa/reabertura e movimento reduzido. | **Sem resultado nos focos.** O editor de duas referências e cuidado com Pip do smoke passaram; não são a fila/recusas nem a prova de cadência. Edição usa imagem de fixture, não Agnes real. |
| API 26 | Consultar imagem oficial, iniciar guest descartável e conferir se anuncia um native bridge compatível com arm64. Se não houver, não instalar x86, não forçar ABI e não registrar PASS. | **BLOQUEADO**: imagem oficial x86_64 iniciou no API 26, anunciou apenas `abi64=x86_64`, `bridge=0`. APK não instalado. API 35 com tradução não é POCO físico. |
| Serviços fora do fixture | BYOK real, memória/facts, MCP/skills, chamadas de voz e scheduling em segundo plano, jobs remotos. | `NOT_RUN`; sem uso de chaves, contas pessoais, microfone ou modelos pagos. |

### Como ler os recibos

As anotações e o sumário do workflow `tama-android-integration.yml` contêm somente recibos sanitizados. Se a retenção opcional de evidências ficar disponível e for solicitada, o artefato aceita texto filtrado e imagens do app com dados sintéticos, nunca APK. `candidate.txt` tem a fonte, assinatura e hash; `smoke-api35.txt` precisa confirmar o mesmo SHA após a instalação; `reopen-api35.txt` indica a checagem de PID/Room/cuidado após parar o processo. `focused/device.log` e os recibos de cada caso dizem se o segundo guest passou. `api26.txt` tem um resultado separado. A ausência de recibo não é PASS. Mesmo com todos os focos aprovados, nenhum deles faz do APK uma atualização segura sobre a `.8` original.

## Recibos rastreáveis

- **Fontes pré-CI:** [ZIP privado na pasta da PR #7](https://drive.google.com/file/d/1AY7Iwwz0dMD4trjegtwMgFGHA2CqiEIx/view), commit `0745450cb6b981f5ea15837a74ca44d478c511d3`. Tamanho **52.891 bytes**, SHA-256 `25d720a0d6646846f2e1c10b29b729dc67cf1ba036e36977e3e5ea115c155078`. Verificados localmente CRC e checksums do conteúdo; a consulta posterior do Drive repetiu tamanho, hash e ACL restrita ao dono. Não foi feita releitura integral do ZIP pelo Drive. O ZIP contém o delta de fontes e a matriz, não um APK.
- **QA Android assinada, sem entrega:** [run 46002364437, job 140516979627](https://github.com/DaniloXPTEAM/tama-v2/actions/runs/46002364437/job/140516979627), mesma fonte do ZIP. Montagem, auditoria, instalação limpa em API 35 e reabertura passaram. O run geral ficou vermelho por interrupção antes dos focos e por falha de quota do upload de evidências. Limpeza do runner passou. **Zero artefatos**; nenhum PNG ou vídeo recuperado.
- **Verificação Android Test/Normal:** [run 46002364020](https://github.com/DaniloXPTEAM/tama-v2/actions/runs/46002364020), sem entrega no push. Não substitui os recibos do APK de QA.
- **Host:** após acrescentar regressão com duas contas independentes e checagem de tamanho do ID, **340/340** testes de Cloud (30 do Hub). No JVM, **29/29** de registro/Stop e **41/41** de cliente Hub; **77/77** de continuação, roteamento e ferramentas. Somam-se quatro testes de auditoria APK, 64 testes dos scripts e do DOM guard, 20 verificações de assinatura/transporte privado e quatro casos DOM em Node. O fixture Kotlin respondeu a SSE UTF-8 dividido e a redirect local no host; o teste da shell de smoke aceitou os recibos sintéticos completos e recusou fragmento ou reabertura ausentes. Esses dois ensaios não instalaram APK.
- **Lint:** Ruff passou nos arquivos Python alterados. A versão usada apontou os mesmos oito avisos UP038 já presentes na base, em arquivos não alterados. Verificação PSI de seis fontes Kotlin sem erro de sintaxe não equivale a compilação Gradle nem a lint Android.

### Identidade do APK que passou no smoke

| Campo | Valor verificado |
|---|---|
| Commit de construção | `0745450cb6b981f5ea15837a74ca44d478c511d3` |
| Pacote, versão | `ai.tama.assistant.tamav2test`, `1.0.9-tama.1-teste.9-poco-qa` (532) |
| Bytes, SHA-256 | `79.301.259` bytes, `7d8069f979b290e8e6186bad9c3f46f7496284d91b17d39633381106a625f027` |
| Certificado Test SHA-256 | `e59cba96efa4eb219ed5a1903fd68f87aabb6cd27507cd6f88d104e25e0f934f` |
| Payload | arm64-v8a, API mínima 26/alvo 35, CRC, JNI/rootfs, Pip 8/8, `debuggable=true`, `testOnly=false`, sem fixture dentro do APK |
| Prova separada no segundo guest | `e792af4c434bccdad5e76f5c47e8b03b723fe39126f558cdce31dc2cc854d6b7`; não faz parte do app |

Os dois guests API 35 releram o mesmo SHA do pacote instalado. Só o primeiro confirmou UI e reabertura. No segundo, não houve `translated_launcher` nem resultado JUnit de bootstrap. Os logs brutos via CLI não ficaram disponíveis (`EOF`), portanto não há causa de produto atribuída a essa interrupção. O reteste mantém o app e o auditor da primeira fonte, diferencia timeout, comando, Activity e PID na abertura do segundo guest e não depende de upload de mídia para reportar o estado. Se a reconstrução produzir outro SHA, os seus próprios recibos serão necessários; não somar PASS de APKs distintos.
