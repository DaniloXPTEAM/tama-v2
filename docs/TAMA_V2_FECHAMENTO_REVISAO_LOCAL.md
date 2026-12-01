# TAMA V2 Test — fechamento da revisão local

**Revisão local concluída; homologação Android ainda pendente.** Não há APK desta fonte. `INSTALLED_BUILD=UNKNOWN`, `ANDROID_DEVICE_PASS=NOT_RUN`, `SECURITY_RELEASE=BLOCKED`. O POCO ficou como estava. Não houve push, publicação, execução de workflow, VM/guest, entrega de APK ou chamadas a modelos reais.

## Fonte e versão

- Branch: `arena/cfeb18b9-tama-v2`. Base da branch: `3711f582634721f0c428091489e3776674f90ff9`.
- Fonte das correções: `72143ed3364239efb49baa808aa5964a037bfa22`; árvore `cf759b4e6abcfcb2c9dd44ae94d569122a3369d8`. Este relatório não altera a fonte do app.
- A linha revisada foi restaurada em `d72b1bb19728cafd1fe10b34e90fbf169b632385`, com a árvore `323024cf34caa48b3f0f9274b02a9df33d2fbe42`. Ela coincide com a revisão `5d5860045902fdb582b5af2b721944e556be7118` da [PR histórica #7](https://github.com/DaniloXPTEAM/tama-v2/pull/7) e com a árvore de `1fbb672e0bd353477ed760f363d203424cff5164`. O merge histórico foi para outra branch Arena, não para `main`. Nesta branch, a restauração foi por patch e verificação da árvore, sem merge nem troca de branch.

| Variante configurada no Gradle | Pacote | Versão nominal | Código |
| --- | --- | --- | ---: |
| Normal, debug/release | `ai.tama.assistant` | `1.0.9-tama.1` | 530 |
| Test padrão | `ai.tama.assistant.tamav2test` | `1.0.9-tama.1-teste.7` | 530 |
| Avaliação POCO opt-in | mesmo pacote Test | `1.0.9-tama.1-teste.8-poco` / `.9-poco` | 531 / 532 |
| QA local isolada opt-in | mesmo pacote Test | `1.0.9-tama.1-teste.9-poco-qa-local` | 532 |

São valores de configuração, não uma identificação do app instalado. Não houve bump. A variante de QA local usa certificado efêmero. A `.7` de código 530 não serve como atualização de uma `.8` de código 531. Não tratar uma recompilação, APK de outro run ou etiqueta de versão como equivalentes aos bytes da entrega histórica.

## Mudanças verificadas no host

- **Imagens.** No Test, o chat pede **Permitir uma vez** para o envio visual, com prévias em ordem. O grupo de visão pede a sua própria aprovação; anexar, selecionar um grupo ou fazer uma captura não autoriza transmitir os pixels. O Estúdio de avatar, inclusive a entrada pelo chat, pede aprovação por desenho; refazer uma pose ou enviar o primeiro quadro de um clipe exige outra. Consentimento não é permissão de custo, nem vale para outra conta, modelo ou chat. Foram mantidos o editor Agnes de uma ou duas referências originais e seu consentimento ligado à operação. O pedido visual de chat não vai como cópia ao gravador de turnos de chave própria. Esse controle não é global: ele não cobre o `model_use` direto, um shell genérico nem as funções separadas de sincronização. O diagnóstico distingue a aprovação, a passagem pelo último controle local e o início de resposta; a passagem local por si só não comprova POST recebido. Após um envio, Stop não promete cancelamento no provedor ou estorno.
- **Navegador.** No Android Test, `fetch` não trata resposta parcial/HTTP de erro como arquivo completo. Um download ou captura explícita só recebe um `minis://` depois de ser salvo na conversa dona; repetir um nome não pisa no arquivo anterior. A captura não equivale a ler o DOM. No runtime de host, Chromium real confirmou leitura, captura e download com aprovação separada, incluindo nome UTF-8 e arquivo que só aparece após conclusão. Não é uma prova de WebView no POCO.
- **Agenda.** Duas rotinas sintéticas com o mesmo código legado deixavam só um aviso (esperado 2, observado 1). A tag do aviso do Test agora usa o ID completo; reexecutar uma rotina substitui apenas o aviso dela. O teste conferiu o destino, o histórico e a recusa de notificação sem transformar uma execução concluída em falha. No Normal, continua sem tag. PendingIntent observado em fixture **não é** toque real na notificação.
- **Habitat e Pip.** Se a vista ampliada se anexasse antes de a anterior sair, a interrupção perdia a conclusão da eclosão. A regressão falhou nessa ordem, passou após devolver o clipe interrompido ao novo ator e conferiu que um callback atrasado não conclui duas vezes. Sem nova regra de idade, cuidado, XP, nome, avatar de perfil ou progressão.
- **Insumos.** O guard de `talloc` aceita somente `talloc.c`, `talloc.h`, `replace.h` regulares com os bytes de `HEAD`; rejeita ausência, links, extras ignorados e mudança escondida pelo índice. PRoot está no gitlink `4002f4bd3dfc38eb17ab6070d4154b2843eed452`; inventário `repo_build_inputs=ready`. Sem reaproveitar saídas nativas de outro checkout.
- **Relay e pacotes.** A falha de fila no relay veio da fixture temporizada; agora o upstream fica retido e as admissões são observadas antes das asserções, sem mudar o relay. Os `sdist` colocavam dependências Node locais nos arquivos. Foram restringidos aos caminhos esperados e os wheels remontados a partir deles. A inspeção preservou estáticos, exemplos e os avisos de licença do runtime.

### Arte aprovada, sem promoção

A auditoria local decodificou e verificou hashes, escopo, transparência, tempos e continuidade dos arquivos previstos em `scripts/android/pip-f1-catalog.json`. O ZIP aprovado `TAMA_PIP_ANIMACOES_APROVADAS_2026-11-24.zip` foi conferido **por metadados**, SHA-256 `5a84a624e5e95857b03b34ac7f0a582c9535f5e52517182e44eb3344766a6013`; não houve download ou alteração no Drive. Nenhum asset foi trocado. Ovo/eclosão do lote são atlas de instrumentação; sentar/salto foram transpostos ao rig Test das seis fases. As poses de cuidado opt-in são da faixa jovem compatível. Não há sono animado aprovado, sets de cuidado juvenil/adulto ou arte de ovo em camadas independentes. A reprovação visual anterior não foi revogada. Essa auditoria não mede fluidez, cortes ou contatos na tela do POCO. Ver [lote aprovado](TAMA_V2_PIP_LOTE_APROVADO.md) e [incidência física](TAMA_V2_POCO_INCIDENCIA_2026_11_25.md).

## Evidências e limites da revisão original

Nesta primeira revisão a suíte ampla não ficou verde. O [reteste na retomada](#retomada-host) registra a primeira rodada sem falhas desta fonte, em outro ambiente de host.

| Linha | Resultado |
| --- | --- |
| Runtime Python, sem `live` | **2.119 passaram**, 8 pulados, 2 desmarcados e 64 subtestes passaram (401,68 s). A única falha final foi `test_native_download_event_precedes_a_completed_file[redirect]`: o Chromium local terminou com `SIGSEGV` no lançamento, antes de testar o download. O caso passou no reteste dedicado abaixo. Os três checks de mídia e os três timeouts com ADB simulado da rodada anterior não se repetiram. A rodada estrutural separada passou **453 testes e 31 subtestes**. |
| Navegador de host | **61 passaram** no reteste dedicado de navegação, captura, download e arquivos (Chromium 141, Playwright, loopback). Inclui o caso de redirect da rodada ampla, recusa de captura/download e isolamento de conversa. É um Chromium local, não a revisão oficial do Playwright. |
| Cloud e console | Relay 340 passaram; Web 184 em 31 arquivos; console Cloud 49 em 13 arquivos. Lint, typecheck e builds Web/console passaram. |
| Desktop | Plugin: build, typecheck, 623 passaram e 8 pulados. Shell: typecheck, 197 passaram e 1 pulado. Sem empacotar instalador desktop. |
| Qualidade e documentação | Ruff check/format, mypy (155 fontes), catálogos, Bash, `git diff --check` e VitePress. O parser Kotlin verificou 37 arquivos, sem substituir a checagem de tipos Android. Python `pip check` passou; wheels e `sdist` de `nanomuse` 1.0.9 e `nanomuse-cloud` 0.31.1 montados e inspecionados localmente. |
| Habitat e rotina JVM | Habitat 104 passaram. Agenda 37 em cada identidade; handoff com colisão: Test 52 passaram/1 não aplicável, Normal 31 passaram/22 não aplicáveis, sem falhas. |
| Mídia, navegador Android e transporte JVM | Mídia: Test 103 passaram/1 não aplicável, Normal 44 passaram/60 não aplicáveis. Continuação e arquivos: 85 JVM e 4 DOM passaram. Transporte: Test 131 passaram/1 não aplicável, Normal 93 passaram/15 não aplicáveis. No loopback, OpenAI Chat Completions/Responses, Gemini e Anthropic confirmaram zero POST antes da aprovação válida, um POST com as duas imagens na ordem das prévias e nenhum POST extra no redirect 307/reuso. Não prova renderização Compose/WebView nem resposta de um servidor real. |
| Android Test, Normal e POCO | **Sem montagem** desta fonte. Sem Gradle unitário, instrumentação, upgrade, assinatura/APK atual ou prova de UI física. iOS não foi montado. |

### Ambiente e dependências

- O pré-voo de build retornou **3** tanto antes quanto depois de preparar PRoot. Faltam SDK/API 36, `aapt`/`apksigner`, NDK r27c, CMake 3.22.1, JDK 21 completo (`javac`) e Go. Havia ~4 GB de RAM e menos de 17 GB livres na última medição; guardas exigem 7 GiB e 25 GiB. O Java 21 reduzido serviu ao host. A tentativa real de `:app:assembleTamaTest --offline --console=plain --no-daemon` parou no TLS do download do wrapper 8.11.1, antes de compilar o app. Estar `offline` não instala um wrapper ausente. Nenhum guarda foi afrouxado.
- Gradle, manifesto, assets e configuração de assinatura não mudaram em relação à árvore restaurada. `compileSdk=36`, `targetSdk=35`, `minSdk=26`. Os workflows históricos fazem parte da árvore recuperada e **não autorizam** upload ou release. O [job anterior `141830451319`](https://github.com/DaniloXPTEAM/tama-v2/actions/runs/46413574864/job/141830451319) não iniciou por orçamento de Actions; isso é evidência histórica, separada do bloqueio local acima.
- `npm audit --omit=dev` retornou zero achados para Web, console e guias. Com dev: Web 9 moderados + 1 alto (`zod` transitivo), console 9 moderados, guias 2 moderados + 1 alto (`vite` transitivo). Não exponha os servidores de desenvolvimento como serviço de produção. Não foi aplicado `audit fix --force` nem trocado o lockfile.
- A auditoria PyPI do ambiente 3.11.2 apontou `pip` 23.0.1 (ferramenta de build) e `soupsieve` 2.10 (via Beautiful Soup). Foram 17 entradas, incluindo duplicatas nos alertas de `pip`. As versões corrigidas atuais de `soupsieve` identificadas exigem Python a partir de 3.11.5. Antes de distribuição, auditar de novo com uma versão de manutenção atual do Python, `pip` atualizado e apenas as dependências do ambiente alvo. Não houve mudança do mínimo Python anunciado. Ausência de achados em uma árvore não é auditoria completa de segurança.
- As sondas JVM usam o código real onde indicado, com stubs de serviços Android. Para HTTP foram usados Okio/OkHttp/MockWebServer preparados no host a partir dos tags 3.6.0/4.12.0; adaptações do compilador/seleção do JDK não entram no app, SDK ou Gradle. Não houve teste em provedor externo.

## Reteste de host na retomada {#retomada-host}

**A suíte Python passou sem falhas no host. A fonte do aplicativo não mudou.** Ao reabrir a sessão, o Git estava na base `3711f58`, mas os arquivos da revisão tinham persistido. Um índice separado confirmou que, retirando só o delta do relatório original e de seus dois links, os arquivos produziam a árvore `cf759b4e6abcfcb2c9dd44ae94d569122a3369d8`. Foram recuperados os commits originais com os mesmos SHAs. O reteste executou em `d8aeb46610fb29710a9fe5f41c5d6d981443c3c1` (árvore `4f0c801584ddc463542741c881abb3a29d43da51`), que só acrescenta documentação à fonte `72143ed`.

| Checagem repetida | Resultado nesta retomada |
| --- | --- |
| Navegação, captura, downloads e arquivos (`test_browser.py`, `test_browser_capture.py`, `test_browser_download.py`, `test_workspace_files.py`) | **61 passaram**, 21,76 s, saída 0. |
| Runtime, `python -m pytest -q -m 'not live'` | **2.121 passaram**, 8 pulados, 2 `live` excluídos e 64 subtestes passaram, 315,22 s. Saída 0, sem falhas nem erros no JUnit XML. Inclui o redirect que falhou no lançamento do Chromium na revisão original e um caso de marcação Markdown para este relatório, que ainda não existia naquela rodada. |
| Pacotes Python | Novo build de `nanomuse` 1.0.9 e `nanomuse-cloud` 0.31.1, com wheels gerados a partir dos `sdist`. Respectivamente 227/238 e 36/145 arquivos (wheel/`sdist`). Nenhuma dependência Node simulada entrou nos pacotes; exemplos, estáticos e os avisos do runtime foram preservados. `pip check` passou. |
| Insumos e pré-voo Android | PRoot no pin e `repo_build_inputs=ready` na conferência separada. `tama-integration-handoff.sh preflight build` retornou **3**: faltam a cadeia SDK 36/NDK r27c/CMake 3.22.1, JDK 21 e Go; ~3,85 GiB de RAM e ~18 GiB livres não atingem 7 GiB e 25 GiB. Não há `/dev/kvm`. Nenhuma montagem ou tentativa de guest nesta retomada. |

O ambiente de teste foi isolado (`Python 3.11.2`, `pytest 9.2.0`, `LC_ALL=C.UTF-8`). Foi usado Playwright 1.65.0, revisão esperada 1254, com o Chromium headless alternativo 158.0.8127.0 de `@sparticuz/chromium` 158.0.0 e bibliotecas NSS/NSPR locais. Não é o binário oficial 158.0.8127.18 do Playwright. O reteste é de host, com fixtures locais, não prova estabilidade de todos os Chromiums, WebView Android nem resposta de um provedor real. Relay, JVM e visual no aparelho não foram reexecutados nesta retomada.

A nova consulta PyPI do ambiente de teste com `pip` 26.3 e `pip-audit` 2.10.1 apontou 10 entradas de alerta, 7 IDs distintos: 4 no `setuptools` 66.1.1 do ambiente e 3 no `soupsieve` 2.10. Os dois projetos instalados em modo editável não foram auditados como distribuições. Isso não é uma auditoria de release. Antes de distribuir, repetir no ambiente alvo com Python de manutenção atualizado e revisar os alertas; não houve troca de lockfile ou de versão mínima.

Foi guardado um **backup local de fontes, não um instalador**: `entregas/tama-v2/retomada-d8aeb46610fb/TAMA_V2_TEST_FONTES_d8aeb46610fb.zip` (11.504.442 bytes, SHA-256 `601b6dd5b6e03666093b681446300dc660e1b8d6133e0fa8d0e7c7df801673fb`). O bundle incremental vai da base `3711f58` até `d8aeb46`, anterior a este complemento. O replay em repositório separado confirmou commit, árvore e `git fsck --strict`; CRC e hashes dos membros do ZIP passaram. Não inclui APK, assinatura nem o conteúdo do submódulo. Sem push ou envio ao Drive.

O resultado não muda `INSTALLED_BUILD=UNKNOWN`, `ANDROID_DEVICE_PASS=NOT_RUN` ou `SECURITY_RELEASE=BLOCKED`. A QA P21 em guest e a avaliação no POCO continuam separadas.

## Roteiro futuro no POCO, suspenso nesta fase

Não solicitar diagnóstico, iniciar testes físicos ou alterar a instalação enquanto a preparação do
[Planner Mestre P01–P38](TAMA_V2_MATRIZ_ANDROID_QA.md#portao-pre-aparelho) estiver pendente. Antes
de envolver o aparelho, em executor apropriado e autorizado, usar `bash scripts/android/tama-integration-handoff.sh preflight build`,
fixar a fonte, os nativos, `arm64-v8a`, manifesto, permissões, tamanho, SHA-256 e certificado da
candidata. Não remover travas de montagem. A [QA Android/P21](TAMA_V2_HANDOFF_ANDROID_QA.md) em guest
é prova pré-aparelho separada; passar no host não a substitui e o APK efêmero não é candidato.

Somente depois do portão pré-aparelho, e com autorização específica:

1. **Antes de tocar na instalação**, ler **Configurações → Sobre → Diagnóstico** e registrar apenas `application_id`, `app_version` e `app_version_code`. Não inferir a identidade pelos prints, pela PR ou pelo nome `.8`. Não pedir chaves, fotos particulares ou logcat bruto. A entrega `.8` histórica tem SHA-256 `fcb8b8dc580b629e994bfd46becefe46cbde227787982a7afa204477fead23ca`; o [ensaio `.9` anterior](TAMA_V2_POCO_UPGRADE_TESTE_9.md) provou a atualização apenas sobre `.8` recompilada, não sobre esses bytes.
2. **Conferir a candidata já auditada** com a instalação a preservar. Exigir `ai.tama.assistant.tamav2test` separado do Normal, código compatível e mesmo certificado. Se divergir ou faltar evidência, parar. Para o caminho 531→532, a [conferência local do par de arquivos](TAMA_V2_POCO_UPGRADE_TESTE_9.md#conferencia-local) exige a leitura autorizada do APK instalado e a candidata auditada. Ela não instala nem promove o aceite. Não usar a sonda ou o APK de QA efêmero como atualização; não usar downgrade, limpeza, troca de assinador ou desinstalação.
3. **Motor com dados sintéticos, sem custos.** Conferir conversa textual, uma falha de transporte com categoria/HTTP no turno certo, Stop sem resposta fantasma e reabrir o mesmo chat, inclusive o histórico anterior. Testar Manual e Automático com provedor de teste ou opção gratuita verificada. Se o teste pedir autorização de gasto, parar nesse ponto. Verificar no ambiente de teste as recuperações 413/429/400 e os atalhos “abre o Spotify” e “clima em X” com zero chamadas ao modelo. Para agenda, conferir execução, data no histórico, toque no aviso abrindo o chat correto e permissão de notificação negada sem perder o histórico.
4. **Imagens e navegador.** Usar duas fotos sintéticas distinguíveis; testar #1/#2, negar, aprovar uma vez, revogar e parar, contando POSTs em endpoint de teste. Repetir a frase reportada de duplicar a modelo e o pedido textual de animes após uma foto, sem reaproveitar os pixels antigos. Conferir visão nativa, Grupo de visão, captura, avatar e retry. Navegar não basta: verificar texto extraído na resposta e arquivo que abre na conversa certa; repetir o nome, cancelar uma transferência e checar HTTP de erro sem anexo falso.
5. **Habitat e persistência.** Conferir vista normal/ampliada durante a eclosão, interrupção, retorno e reabertura. Comparar chat, anexo, nome, XP, necessidades e aparência de antes/depois. Testar Higiene a 100%, banho quando aplicável, repouso, marcha, sombra/apoio das patas e redução de movimento, sem mudar o avatar do perfil. Registrar fluidez separadamente da gravação. O aceite visual é do proprietário, no aparelho. Sem ele, a F1 segue aberta.

O [portão do plano do motor](planos/TAMA_IA_CONTINUIDADE_CONSERTO_DO_MOTOR.md) continua aberto. Recibos de host não substituem identidade e assinatura do APK, medidas de prompt no Android, trabalho em segundo plano ou onboarding no aparelho. Não iniciar Gabi V2 com base nesta rodada.

Para reexecutar no host: `python -m pytest -q -m 'not live'` com Chromium e locale UTF-8; `cd cloud && python -m pytest -q`; `bash tests/host_android/habitat/run.sh`; as lanes `scheduled_handoff`, `tool_continuation`, `media_handlers` e `model_use_direct` em `tests/host_android/` com suas dependências JVM locais; `python scripts/android/audit-pip-f1.py`. Não use recibos antigos ou de um par de APKs diferente para marcar estes casos como aprovados.
