# TAMA V2 Test: integração Android e recibo da PR #7

## Qual código está sendo validado

A unidade de entrega é o head de `arena/a4704b56-tama-v2` na [PR #7](https://github.com/DaniloXPTEAM/tama-v2/pull/7), não a candidata Java do Drive, a PR #1 do outro repositório ou a `.9` de `b0ed4a8`. Base imediata desta revisão: `caf0d5d29dbf21267f6e336e20b19417f94c9551`. A QA usa o pacote `ai.tama.assistant.tamav2test`, versão esperada `1.0.9-tama.1-teste.9-poco-qa` (532, arm64-v8a, API 26–35), separada da `.9` histórica pelo nome e pelo hash. O auditor de entrega normal não aceita o sufixo `-qa`.

**Não é um APK de instalação.** O novo workflow retém só evidência sintética, não o binário, e não contata o Drive. A APK de instrumentação não entra no APK do app. A validação do upgrade a partir da `.8` original e a entrega privada continuam fora desse job; o rebuild da `.8` não substitui os bytes originais. `SECURITY_RELEASE=BLOCKED`; `INSTALLED_BUILD=UNKNOWN`. Não instalar por cima, desinstalar nem limpar o POCO. Nenhuma implantação do Hub ou chamada a modelo real nesta revisão.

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

| Caso | O que foi ou será medido | Estado antes do CI |
|---|---|---|
| Hub: transporte e conexão | IDs de despacho opacos separados dos IDs do chamador; só os dois sockets do despacho recebem/produzem os frames. Stop exato não seleciona uma execução posterior ou de outro dispositivo. | 338 testes Cloud passaram, incluindo 28 do Hub. Sondas diretas, ASGI e TCP loopback, inclusive com `HubClient` Kotlin real, passaram com dispositivos fictícios. Swift, Python, TypeScript: contrato revisado, não homologados em aparelhos. |
| APK, instalação limpa e MainActivity | Auditoria `aapt`/`apksigner`/payload; hash do `base.apk` relido; ABI do processo; cercas IPv4 e IPv6; sem RPC de desenvolvimento. Onboarding, chat, referência, abas, perfil/avatar, ajustes e Habitat por UI. | `NOT_RUN` nesta fonte. A execução histórica não vale para os novos bytes. |
| Chat em streaming, Room e reabertura | O fixture segura a resposta final até a UI mostrar o fragmento. O segundo turno carrega o anterior. Depois de `am force-stop`, outro PID precisa renderizar a resposta salva e reler o estado de cuidado. | `NOT_RUN` no Android. Resposta sintética, não avaliação de raciocínio ou de serviço externo. |
| Navegador | Loopback, anime simulado, HTTPS público de origem fixa, 404, histórico/IME, documento vazio, redirect local, timeout, Stop do navegador e aba desaparecida. Recebimento HTTP não conta como leitura da página. | `NOT_RUN` no novo APK. Tela focada usa `ReferenceComposeHost`; não equivale à navegação completa da Activity. Stop chama o callback do navegador, não prova cancelamento de todas as ferramentas. |
| Editor e Pip | Galeria, FIFO, aprovação separada, recusa sem POST e originais; Pip em movimento, pausa/reabertura e movimento reduzido. | `NOT_RUN` no novo APK. Edição usa imagem de fixture, não Agnes real. |
| API 26 | Consultar imagem oficial, iniciar guest descartável e conferir se anuncia um native bridge compatível com arm64. Se não houver, não instalar x86, não forçar ABI e não registrar PASS. | `NOT_RUN`. API 35 com tradução não é POCO físico. |
| Serviços fora do fixture | BYOK real, memória/facts, MCP/skills, chamadas de voz e scheduling em segundo plano, jobs remotos. | `NOT_RUN`; sem uso de chaves, contas pessoais, microfone ou modelos pagos. |

### Como ler os recibos

O artefato de evidência do workflow `tama-android-integration.yml` contém somente texto filtrado e imagens de app com dados sintéticos. `candidate.txt` tem a fonte, assinatura e hash; `smoke-api35.txt` precisa confirmar o mesmo SHA após a instalação; `reopen-api35.txt` indica a checagem de PID/Room/cuidado após parar o processo. `focused/device.log` e os recibos de cada caso dizem se o segundo guest passou. `api26.txt` tem um resultado separado. A ausência de recibo não é PASS. Mesmo com todos os focos aprovados, nenhum deles faz do APK uma atualização segura sobre a `.8` original.
