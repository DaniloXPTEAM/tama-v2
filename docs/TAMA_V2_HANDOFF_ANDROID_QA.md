# TAMA V2 Test, handoff executável de QA Android

**Kit da branch atual:** veja o [recibo Android da entrega host](TAMA_V2_ENTREGA_HOST.md#android-fonte-sem-apk).
`ORIGEM.txt` no kit incremental atual fixa `BRANCH_AUTORIZADA`, `SOURCE`, `TREE` e gitlink.
O wrapper saiu 1 antes de configurar, e o preflight saiu 3. Sem par de APKs ou recibos de guest.
As referências de SHA e APK abaixo são históricas. A rota local e os critérios de aceite são
mantidos; não dispare a pista Actions ou use um selo histórico como prova da fonte atual.

**Resultado B, histórico: kit de fontes e provas host, não APK.** [PR #7](https://github.com/DaniloXPTEAM/tama-v2/pull/7), branch `arena/a4704b56-tama-v2`, base da PR `arena/d9e25272-tama-v2`. Este delta parte de `84c19d9074fbb39a7fb3a78f386c080a2c751461`; o commit e a árvore exatos estão no `ORIGEM.txt` do kit. O ZIP anterior (`2f951f9b2d6f`) não inclui esta correção nem a sonda HTTP. Consulte a [matriz de evidências](TAMA_V2_MATRIZ_ANDROID_QA.md) antes de reaproveitar qualquer recibo.

**Build/instalação Android desta revisão: NOT_RUN.** O preflight anterior saiu com 3 (JDK incompleto, sem SDK/KVM/imagens e abaixo dos recursos). O reteste [46006759648/140531747133](https://github.com/DaniloXPTEAM/tama-v2/actions/runs/46006759648/job/140531747133) não iniciou por orçamento. A integração GitHub não deu acesso à lista de executores (HTTP 403); isso não prova que não existam. Não repetir essas tentativas no mesmo ambiente. A prova Android de `0745450` é histórica: outro APK e outra evidência. Sem mudança em `SECURITY_RELEASE=BLOCKED`, `INSTALLED_BUILD=UNKNOWN`, `ANDROID_DEVICE_PASS` ou P38. Nada será instalado no POCO, nem limpa/desinstalada a `.8`.

Na branch com a [retomada do motor](TAMA_V2_P13_CONTRATOS_HOST.md) e o
[Gemini Live do Test](TAMA_WORLD_GEMINI_LIVE.md), `preflight all` também saiu **3**: sem SDK 36,
NDK r27c, JDK completo, KVM e imagens API 35/26; RAM e armazenamento estavam abaixo dos mínimos.
Nenhum build ou guest foi iniciado. Para a próxima execução, use uma cópia revisada e selada da
fonte atual, em vez de combinar o `SOURCE`/certificado históricos deste kit com a branch nova.

### Pista Actions com certificado descartável

A pista `tama-android-real-qa.yml` só roda num push autorizado desta branch do repositório privado, com `[tama-android-real-qa]`. Ela reaproveita o mesmo build e as fases `clean35` e `focus35` do kit, sem a chave POCO. O `source=` do job é o commit executado, incluindo a adaptação de CI; não é um recibo retroativo para `dbe9b53`.

A saída de cada fase fica no log e no resumo do job, sem logcat ou Gradle brutos. O artefato privado e temporário exige `[tama-android-qa-artifact]`, as duas fases completas em API 35, os oito casos de provedor, os quatro casos P21, a prova P21 na MainActivity e a releitura dos hashes dos dois APKs. A falta de imagem oficial compatível em API 26 fica separada. O download, quando existir, contém o APK experimental, não a sonda nem a chave. Falha ao reter o arquivo não apaga os recibos de teste. O caminho assinado legado, o upgrade da `.8` e a distribuição estável continuam separados e não são acionados por esses marcadores.

## 1. Entrada e ambiente para o executor

### Rota local, sem Actions e com fontes preparadas

O comando local agora cruza os recibos de `clean35` e `focus35` com o **mesmo par selado**. Não usa variáveis do Actions para simular elegibilidade nem envia arquivo. A tentativa hospedada de `1d6c804` ([job `140672982690`](https://github.com/DaniloXPTEAM/tama-v2/actions/runs/46048304229/job/140672982690)) terminou antes de qualquer etapa, sem APK ou artefato. Não é pré-requisito da rota local e não precisa ser repetida.

O kit `dbe9b53` e o delta `1d6c804` continuam vinculados aos próprios commits, sem a nova entrada local. No kit, valide o ZIP e `SHA256SUMS.txt`, confira `ORIGEM.txt` e use o bundle incremental apenas onde o pai já estiver disponível. O patch sozinho não recupera o objeto commit. Para usar a nova entrada, a VM precisa de uma **cópia autorizada** do checkout que a contém, e do repositório local de `proot` contendo o gitlink dessa fonte. Uma cópia Git local também pode vir de um checkout raso, sem precisar expandir o histórico pelo GitHub. Não transfira `.git/config`, credenciais, rascunhos, dados do usuário ou uma árvore com saídas de build.

Com as duas fontes já disponíveis por caminhos **locais e absolutos**, prepare uma cópia nova na VM. `BRANCH_AUTORIZADA`, `SOURCE` e `TREE` devem identificar a mesma revisão no recibo confiável. O topo da branch da cópia autorizada deve ser o `SOURCE`. Não use o nome da branch de um kit anterior nem confunda o `HEAD` base de um checkout sujo com o estado dos arquivos modificados. Use os comandos no executor, nunca sobre o checkout de trabalho:

```bash
(
  set -euo pipefail
  [[ $CHECKOUT_AUTORIZADO == /* && -d $CHECKOUT_AUTORIZADO ]]
  [[ $PROOT_AUTORIZADO == /* && -d $PROOT_AUTORIZADO ]]
  [[ $SOURCE =~ ^[0-9a-f]{40}$ && $TREE =~ ^[0-9a-f]{40}$ ]]
  test -n "$BRANCH_AUTORIZADA"
  git check-ref-format "refs/heads/$BRANCH_AUTORIZADA"
  test "$(git -C "$CHECKOUT_AUTORIZADO" rev-parse --verify "refs/heads/$BRANCH_AUTORIZADA^{commit}")" = "$SOURCE"
  git clone --no-hardlinks --no-checkout --single-branch --no-tags --branch "$BRANCH_AUTORIZADA" \
    "$CHECKOUT_AUTORIZADO" tama-qa
  cd tama-qa
  test "$(git rev-parse --verify HEAD)" = "$SOURCE"
  test "$(git rev-parse --verify 'HEAD^{tree}')" = "$TREE"
  git remote remove origin
  git checkout --detach "$SOURCE"
  PIN=$(git ls-tree HEAD -- android/deps/proot | awk '$1 == "160000" {print $3}')
  test -n "$PIN"
  git -C "$PROOT_AUTORIZADO" cat-file -e "$PIN^{commit}"
  git -c protocol.file.allow=always -c "submodule.android/deps/proot.url=$PROOT_AUTORIZADO" \
    submodule update --init --checkout --no-fetch android/deps/proot
  test "$(git -C android/deps/proot rev-parse --verify HEAD)" = "$PIN"
  changes=$(git status --porcelain --untracked-files=normal --ignore-submodules=none)
  test -z "$changes"
)
```

O trecho Git foi conferido em repositórios descartáveis, sem rede: aceitou commit, árvore e gitlink correspondentes, recusou `SOURCE` diferente do topo autorizado e recusou `TREE` incorreto antes de abrir o submódulo. É só prova da preparação, não do checkout Android ou da montagem.

Se a fonte ou o `proot` pinado faltar, a entrada ainda está bloqueada: o runner não substitui o submódulo por outro commit e não o busca no GitHub no meio do build. Isso separa **acesso às fontes** de **uso do Actions**. A rota também não é um build sem rede por padrão. SDK, distribuição Gradle, dependências JVM/Go e insumos nativos precisam estar disponíveis ou ser obtidos de origens oficiais no host. O foco público requer HTTPS para uma única origem PyPI, depois dos focos sem rede externa do provedor. Não substitua esse controle por uma rede geral do guest.

### Requisitos da VM

- Se estiver conferindo o kit anterior, siga `README_EXECUTOR.md` e valide o pacote com `sha256sum -c SHA256SUMS.txt`. O `HANDOFF.patch` foi conferido a partir do pai em índice separado. A fonte em uso deve preservar o commit e a árvore do recibo correspondente; não precisa estar publicada. Não copie credenciais para a VM de QA.
- Use **uma VM Linux x86_64 descartável para montar**, sem conta do proprietário, sem hardware conectado, sem ADB remoto ou outro emulador e sem chaves de assinatura/serviço. JDK completo 21, Go 1.26, Python 3.11+, Git, GNU coreutils, Make, cURL, `shasum`, `tar`. Gradle 8.11.1 via wrapper, AGP 8.7.3 e Kotlin 2.1.0 vêm pinados na fonte. SDK oficial: `platform-tools`, `cmdline-tools;latest`, `platforms;android-36`, `build-tools;35.0.0`, `cmake;3.22.1`, `ndk;27.2.12479018`, `emulator`. A VM precisa de `/dev/kvm` acessível ao seu usuário, sem mudar as permissões de um host compartilhado. Recomendados 8 GiB de RAM ou mais; reserve pelo menos 25 GiB de espaço livre no checkout/scratch no build e 10 GiB no scratch para cada guest. A VM hospeda no máximo um guest por vez.
- A imagem oficial do caminho exercitado antes é `system-images;android-35;google_apis;x86_64` (não Play Store), com arm64 no `abilist64` e `libndk_translation.so`. Opcionalmente verifique `system-images;android-26;google_apis;x86_64` com `sdkmanager --list`; ela pode não oferecer arm64. Em Linux aarch64 com **emulador e imagens oficiais compatíveis disponíveis**, o script seleciona `google_apis;arm64-v8a` da API correspondente; esse caminho nativo ainda não foi exercitado. Não use imagem desconhecida, não use cópia x86 do app, não force o ABI. `minSdk=26` permite tentar, não promete compatibilidade em execução.
- Ajuste `JAVA_HOME` e `ANDROID_HOME` para instalações confiáveis. O `preflight` não baixa nem inicia nada. `build-natives.sh` pode baixar dependências de build/nativos com a rede **do host**, incluindo Alpine e módulos Go; use só fontes oficiais e a configuração de dependências do repositório. O `proot` deve estar no gitlink pinado antes da montagem. Nem o backup do app nem materiais do usuário servem de fixture.

## 2. Comandos e critérios de parar

No checkout `tama-qa` da VM, rode a sequência consolidada em vez de remontar entre fases:

```bash
cd tama-qa
bash scripts/android/tama-local-qa.sh run "$SOURCE"
```

A entrada exige `HEAD` igual ao SHA informado, checkout limpo e ausência de ADB/configuração particular. Roda `preflight all`, um `build`, `clean35` e `focus35` completo, sem misturar recibos. `private_result_dir` contém `resultado.txt` (fonte, árvore e saídas por fase), `recibos.md` e logs locais por etapa. O portão exige o manifesto revalidado nas duas fases, hashes instalados do app e da sonda, SSE/403/reabertura na MainActivity, os quatro casos P21, a [jornada adicional de agenda na MainActivity](TAMA_V2_P21_MAINACTIVITY.md), o [Stop persistente do Hub](#hub-turn-stop) e os demais focos. Exit zero do comando filho sem esses recibos não conta. API 26 é separada: falta de imagem oficial ou de arm64 não resulta em PASS, e uma falha inesperada nessa fase não apaga os recibos API 35.

Para repetir as duas fases sem montar, use `bash scripts/android/tama-local-qa.sh run "$SOURCE" "$QA_BUILD_DIR"` no checkout original da montagem, com seus insumos nativos preservados. Não copie só o APK; a auditoria também exige a sonda e o Alpine de entrada. Cada tentativa ganha um diretório privado. `apk_delivery=NOT_PERFORMED` continua mesmo com aprovação. Não há publicação, upload ou cópia da chave.

Os comandos abaixo são a alternativa por etapa e servem para triagem, não para somar recibos de pares diferentes:

```bash
qa=scripts/android/tama-integration-handoff.sh
bash "$qa" preflight all                # 0 = pré-requisitos; 3 = falta/bloqueio, sem ADB
bash "$qa" build                        # executar só se o preflight BUILD passar
# Copie o caminho private_build_dir=... impresso pelo comando, só na VM:
QA_BUILD_DIR=/caminho/privado/da/montagem
bash "$qa" run "$QA_BUILD_DIR" clean35  # MainActivity, SSE, 403, Room e reabertura
bash "$qa" run "$QA_BUILD_DIR" focus35  # provider, P21, MainActivity, Stop turn_id, browser, editor, Pip
# Só se a imagem oficial/API 26 for compatível; não substitui nenhum teste acima.
bash "$qa" run "$QA_BUILD_DIR" api26
# Um reteste de provedor, sempre relendo o selo de ambos os APKs:
bash "$qa" run "$QA_BUILD_DIR" focus35 provider-429-stop
```

- `build` chama `build-natives.sh` e monta `:app:assembleTamaTest :app:assembleTamaTestAndroidTest`. Recusa `proot` ausente/divergente ou com saídas ignoradas, configuração local de SDK e insumos ignorados que poderiam reaproveitar outra montagem. Use um checkout novo para recompilar; o script não limpa o anterior. O perfil local `-PtamaLocalIntegrationQa=true` só admite a dupla de tarefas arm64, fora de CI e sem configuração privada. Usa um certificado efêmero descartado após a montagem. Pacote `ai.tama.assistant.tamav2test`, versão `1.0.9-tama.1-teste.9-poco-qa-local` (532), `minSdk=26`, `targetSdk=35`, Pip 8/8, nativos e Alpine completos. O artefato **não é instalável como atualização sobre a assinatura histórica**. As auditorias assinadas e o gate de entrega não aceitam esse sufixo/certificado; o CI normal continua sem ele. O app não inclui o APK de prova ou a Activity de fixture. A primeira jornada tem checkpoint `DEBUG_RPC_OFF`.
- `candidate.txt` é o selo emitido por `aapt`, `apksigner` v2, CRC, payload, manifesto e permissões; inclui tamanho, cert, SHA dos dois APKs e SHA da fonte. `source.sha`, `cert.sha` e `native-source.txt` separam a revisão, o certificado efêmero e os insumos nativos. Os digests registram os bytes testados; a receita não promete produzir um APK byte a byte idêntico em outra VM. **Exit 0 no build não significa que o app abriu.** Não reutilize o selo de outra pasta. Se build/auditoria falhar, pare, corrija a causa e monte novamente. `build.private.log` fica local; não envie esse arquivo ao Drive/PR.
- `run` recusa manifestos divergentes, APK alterado, checkout sujo, ADB pré-existente, dispositivo diferente do AVD recém-criado, pacote já instalado ou cerca ausente. Uma pasta `run.*` privada conserva o resultado de cada tentativa sem sobrescrever outra. Encerra os guests criados. Os comandos de ADB e a cerca operam **somente** no guest novo; sem desinstalar, limpar dados, conceder permissões amplas ou usar `-r` no smoke. Somente o APK de instrumentação usa `-t`. A leitura do app instalado e os digests dos dois APKs têm que coincidir com o selo. Se qualquer elo falhar, não instalar no aparelho e não entregar.
- `focus35` usa um segundo AVD novo. O teste HTTPS é somente PyPI JSON na origem já permitida pelo `pypi-webview-probe.py`, com TLS normal e a única ponte removida ao terminar. Não afrouxe cerca IPv4/IPv6, trust store ou CSP para fazer passar. Não há login, upload, rede para modelos ou testes pagos. Se `translated_launcher` não tiver PASS, não atribua falha aos focos; identifique `adb_timeout`, falha ADB, Activity, PID, display ou fence no recibo. Infra corrigida, repita só a fase afetada com os mesmos bytes. Alterou fonte/sonda? Monte e sele um novo par, registrando os dois SHAs e relendo os APKs instalados. Nunca conte o cartão, título ou CONNECT como leitura do DOM.
- `api26` checa imagem, arquitetura, bridge e boot **antes** de instalar. Se não houver imagem oficial/compatível, pode retornar **3** com `result=blocked_no_official_image_install_not_attempted` ou `result=blocked_no_arm64_translation_install_not_attempted` em `api26.txt`. Isso não invalida um PASS explícito da API 35 e não é PASS da API 26. `all` tenta registrar cada fase separadamente: **0** para as fases solicitadas aprovadas, **1** se houver falha de auditoria/teste, **2** para argumentos inválidos, **3** para dependência/ambiente indisponível. Falhas do próprio comando também podem interromper o run; ausência de um recibo nunca vale PASS.

## 3. Saídas que o próximo executor entrega

| Fase | Arquivos sanitizados de `run.*` | Somente creditar se |
|---|---|---|
| Build/identidade | `tama-integration-evidence/candidate.txt`, `handoff-status.txt` | SHA, tamanho, versão, ABI, cert, payload/probe separados; `delivery=forbidden`. |
| Instalação e reabertura API 35 | `smoke-api35.txt`, `clean-api35.txt`, `clean-probe-api35.txt`, `reopen-api35.txt` em `tama-integration-evidence/` | MainActivity real, `checkpoints=12/12`, 8 contrastes, 0 marcadores crash/ANR; `LOOPBACK_STREAM_PARTIAL PASS` antes do final, histórico no segundo POST; `LOOPBACK_403_PREVIOUS_REPLY_UNCHANGED PASS`, sem linha nova de assistente. O runner comprova PID ativo antes de `am force-stop` e sua saída. Outro PID relê Room, resposta e estado do Pip; `http_403_history_reopened=pass`, sem limpar ou reinstalar. O SHA do app é relido depois da reabertura. |
| Focos API 35 | `tama-reference-evidence/device.log`, `functional-receipt.txt`, recibos `browser-*.log`, `reference-*.log`, `pip-*.log` e `provider-*.log` | Dois hashes instalados, launcher/bootstrap bem-sucedidos, `browser=10/10; editor=2/2; habitat=3/3` e `provider=8/8`, sem marcador de crash/ANR e cerca ainda ativa. HTML/redirect/404/vazio/timeout/Stop/aba antiga devem produzir o efeito e o texto certos. Nos positivos, conferir JSON correlacionado, pixels e recibo `*_ROOM`. Em `browser-stop`, o reload da mesma URL deve negar leitura antes/depois de Stop e só ler o corpo novo após nova navegação; fila #1/#2 com consentimento individual, zero POST na recusa; não reescrever originais. As telas de foco usam a MainActivity como host de Compose, não substituem a jornada da MainActivity normal. |
| P21, dentro de `focus35` | `tama-reference-evidence/p21-receipt.txt`, `p21-*.log` e `device.log` | Quatro casos no par selado, cada um com todas as etapas. Reabertura com processo distinto e portas ADB vazias antes/depois do grupo. O `functional-receipt.txt` de outros focos sozinho não serve. |
| P21 em MainActivity | `p21-ui-receipt.txt`, `p21-ui-*.log`, `device.log` e as quatro capturas `p21-ui-*.png` | Três casos adicionais com os mesmos hashes: criar/cancelar pela UI e abrir chat pelo histórico, reabrir após parada de processo sem duplicação, e executar sem `POST_NOTIFICATIONS`. O recibo de quatro casos sozinho não serve. |
| Stop persistente do Hub | `hub-turn-stop-receipt.txt`, `hub-turn-{write,reopen}{,-steps}.log`, `device.log` | Duas instrumentações com os mesmos hashes: veto sem POST/linha própria, Stop do executor em voo sem atingir o outro turno, e reabertura do diário com `task.status` e deduplicação em outro PID. Exigir as marcas de parada e isolamento além do `2/2`. |
| API 26 | `tama-integration-evidence/api26.txt` e, se compatível, `smoke-api26.txt`, `reopen-api26.txt` | Critério de ABI antes da instalação; smoke completo só se o mesmo APK relido passou. Um guest que só inicializou gera recibo de infraestrutura, não de Android Test. |
| Abortos e mídia | `tama-reference-boot.log`, `tama-android-26-boot.log`, `handoff-status.txt`; `api35-{habitat,stream,reopened}.png` só se realmente copiadas | Registre a etapa, o exit e o que ficou sem resultado. PNG ou vídeo exige revisão visual de privacidade, não só CRC. Não envie logcat/instrumentação brutos, caminhos/serial, chaves, corpos de rede, sonda, `.jks` ou XMLs não revisados. Arquive APK de QA somente após o portão e a conferência do SHA, em pasta privada autorizada. |

### Oito focos de provedor, todos `NOT_RUN` no Android desta revisão

`ProviderWireInstrumentedTest` roda só no perfil `-poco-qa-local` em API 35 com
`tama_provider_wire=true`, depois de `translated_launcher` e bootstrap, antes da ponte PyPI.
Um endpoint sem chave em `127.0.0.1` e um chat já titulado removem autotítulo e fallback da
contagem. Cada `provider-…-steps.log` deve ter START/PASS nas etapas do caso e acompanhar o PASS
singular do AndroidJUnitRunner. Qualquer marcador FAIL, seleção vazia, POST inesperado, Crash/ANR,
perda da cerca ou digest diferente invalida o recibo.

| Caso (sufixo de `focus35`) | Critério de aceite |
|---|---|
| `provider-401` | Um POST, cartão de autenticação e detalhe com HTTP/modelo requisitado, sem corpo privado; resposta anterior e histórico intactos. |
| `provider-402` | Um POST, indicação expressa de crédito insuficiente apenas porque a fixture a enviou; status/modelo correto, sem afetar o outro turno. |
| `provider-403` | Um POST, recusa genérica sem inventar falta de crédito; cartão/detalhe no turno atual. Uma VM nova relê Room, com resposta anterior intacta e sem resposta fantasma. Esse foco não é prova de novo PID. |
| `provider-404` | Um POST, status real 404 e detalhe sanitizado; não tratar como conexão recusada nem como autorização. |
| `provider-429-retry` | `Retry-After: 3`: exatamente dois POSTs do mesmo modelo com espera de pelo menos 2,9 s. O segundo SSE fica aberto durante troca da seleção; Room contém uma única resposta nova, com o modelo que recebeu o POST, não o recém-selecionado. |
| `provider-429-stop` | Toque no Stop em contagem ativa, um POST mesmo depois do prazo, sem nova resposta salva nem erro preso no histórico anterior. Não é cancelamento ou estorno do pedido que já chegou. |
| `provider-cost` | Veto local visível, sem cartão HTTP, zero POST e somente o novo pedido salvo. |
| `provider-cost-retry` | Revogar e permitir de novo durante a espera não ressuscita o grant anterior; um POST, veto visível e nenhum assistente novo no Room. |

Além do foco 403, `clean35` envia uma recusa em nova pergunta depois do SSE visível na **MainActivity**,
checa a linha anterior antes da parada, abre o histórico após `am force-stop` e relê o mesmo APK.
Se não há linha assistente nesse turno, o erro fica no chat atual: após reabrir, o pedido e o
histórico correto estão lá, mas não é criada uma resposta vazia para reapresentar o cartão.
Se há linha já gravada, a atualização exige sessão, id e papel assistente. Não corrige erros legados.
No Test, o consentimento do turno é checado de novo antes de `execute()`; o HTTP não deve
repetir silenciosamente o POST nesse escopo. Não é trava atômica com o servidor nem promessa de
custo zero. O cliente OpenAI real no JVM, com stubs Android, separa timeout depois do envio do POST
(sem cabeçalhos) e conexão recusada (sem HTTP) dos 401/402/403/404/429 recebidos. Não se alteraram
os timeouts do app. Os recortes de Retry/Resume e SQLite host não cobrem todo o fluxo de retry manual,
rotação, morte no meio de commit de ferramentas ou confirmação de efeitos remotos.

### Quatro focos P21, ainda `NOT_RUN` no Android

A sonda `ScheduledRoutineInstrumentedTest` integra só o `focus35` completo da pista descartável,
depois dos casos de provedor e antes da ponte PyPI. Usa a mesma instalação de `-poco-qa-local` e
sonda, com IPv4 e IPv6 limitados a loopback, sem porta ADB reversa/forward, conta ou chave real.
O runner concede alarme exato e notificação somente no guest descartável já cercado. O kit
selado em `0e78619` não contém este delta; não reaproveite seu par ou seus recibos para P21.
Use a revisão exclusiva do P21 sobre `0e78619`, com `source` e `tree` conferidos no `ORIGEM.txt` do
kit do P21. Ela não inclui os rascunhos de P17/P22. O kit restaura a fonte e o `proot` pinado, não um
APK. Devolva `resultado.txt` e `recibos.md` do mesmo `private_result_dir`, mais `candidato.txt` se
houver, somente após revisar os arquivos. Um selo de build sozinho não autoriza arquivar o APK.
Não envie chaves ou logs brutos.
O [complemento sobre `0bba8bc`](TAMA_V2_P21_MAINACTIVITY.md) conserva os quatro casos e exige a
jornada real da agenda na MainActivity no novo par. O ZIP original sozinho não contém essa jornada.

| Caso | Critério de aceite da sonda |
|---|---|
| `p21-once` | Entrega pelo `AlarmManager` no relógio real do guest, sem Activity retomada. O log do receiver confirma `finish()` antes do terminal SSE, com FGS comprovado na notificação do sistema. ONCE se desabilita, um POST e histórico do mesmo horário, `NewSession` com vínculo e marca próprios, outro chat intacto. Preview e destino checados na notificação real (`PendingIntent` existente, componente e URI), sem simular toque. Cópia repetida não altera o resultado. |
| `p21-reopen` | Para o processo e usa outro PID sem reinstalar nem limpar dados. Confere o mesmo ID de sessão, as mesmas linhas Room, histórico, modelo e marca, sem provedor/consentimento ativo. Não é reboot do guest. |
| `p21-daily` | Edição troca o alarme; pausa cancela o alarme da segunda rotina. Entregas antigas injetadas por broadcast são **controles negativos**, não prova de alarme positivo. Dois horários DAILY realmente entregues, inclusive o do rearme após veto. No veto: zero POST, zero linha nova e zero fila, rascunho e meta intactos. Após permitir a fixture, só a resposta própria atualiza a meta de teste. |
| `p21-stop` | Fila textual espera o alarme e sai sem sua marca ou contexto de rotina. Stop local com ID incompatível é recusado; Stop local da fila não altera histórico/aviso do alarme. Separadamente, o `HubClient` recebe `stop {call}` por WebSocket loopback, recusa outro remetente e devolve `cancelled` no próprio task, sem parar alarme/fila. |

O portão pede `p21-receipt.txt` com os dois hashes instalados, quatro resultados JUnit de um teste cada,
`p21-*-steps.log` com pares de etapas exatos, `p21_process_stop=pass` e `p21_loopback_ports=pass`.
Logs brutos, PIDs, sessões e corpos não entram no resumo. O reteste provider-only e o caminho
assinado legado não rodam P21. O Stop socket cobre `call` com dispositivos sintéticos, não a trilha
persistente (`turn_id`), relay externo ou outro aparelho. Retry/timeout de agenda têm recortes no
host, não esta sonda. Nada aqui promete exatamente uma vez no provedor, estorno de requisição,
reboot/Doze completo, aprovação de tarefa Java, P38 ou instalação no POCO.

### Stop persistente do Hub, ainda NOT_RUN no Android {#hub-turn-stop}

`PersistentHubTurnInstrumentedTest` usa o `HubClient` e o handler do APK por WebSocket no próprio
AVD. O provedor OpenAI da fixture também fica em `127.0.0.1`. A sonda fornece só um identificador
sintético para o escopo local do diário. Não faz login, não instala credencial, não ativa o Hub
externo nem concede permissões. Só roda no `focus35` completo do par selado, sem ADB forward/reverse,
com as cercas IPv4/IPv6 e antes da ponte PyPI.

- `hub-turn-write`: uma resposta anterior confirma a rota e ancora o histórico no Room. A sonda
  segura Main por no máximo quatro segundos, sem hook no app. Depois de `thinking`, o turno está
  aceito e registrado, mas ainda não pode enviar o prompt. `stop {conversation, turn_id}` responde
  `stopped:true`, e `hub-turns.json` já marca `cancelled` enquanto Main continua retida. Após liberar,
  o turno vetado não gera POST nem linha. Depois, dois remetentes usam os mesmos UUIDs em sessões
  distintas, com SSE em voo. Stop de um terceiro remetente e de um turno já encerrado é recusado.
  O Stop exato não apaga o POST observado, a mensagem enviada nem o histórico anterior. Não exige
  resposta final no Room para o turno interrompido. O outro turno completa normalmente. O aceite
  do pedido e o resultado terminal são quadros distintos.
- `hub-turn-reopen`: o runner verifica um PID ativo, usa `am force-stop` e checa que ele saiu, sem
  limpar dados ou reinstalar. O processo da primeira instrumentação pode encerrar por si; nesse
  caso o runner abre o app uma vez para verificar a parada. A segunda instrumentação exige um PID
  diferente do gravador. `task.status` relê os resultados do diário e o Room mantém as mesmas linhas.
  Os `task` duplicados usam novos IDs de chamada e retornam os terminais salvos, sem evento, linha ou POST.

Exija `hub_turn_stop=2/2` em `resultado.txt` além dos recibos P21, `api35=PASS` e `receipt_gate=PASS`.
O portão confere `hub_turn_process_stop=pass`, `hub_turn_loopback_ports=pass`, as etapas JUnit exatas
e os hashes do app e da sonda. Não exporte o diário, os PIDs ou os corpos. Esta sonda não valida
queda com um efeito ainda em voo, autenticação em relay real, cascata P20 no motor Java ou F-26/P22.
No host, os oito controles sintéticos de recibo inválido passaram a ser recusados, incluindo a troca
isolada do hash do app ou da sonda. Isso valida o portão, não conta como execução da sonda.

### Triagem e correções num executor autorizado

1. `source.sha` e `handoff-status.txt`: confirme `source`, `app_sha256`, `probe_sha256` em `tama-integration-evidence/`. Um `blocked=…` antes do install é ambiente/identidade, não falha de produto. Se precisar conferir o selo à parte, use `sha256sum "$QA_BUILD_DIR"/{candidate.apk,guest-androidTest.apk}` e `"$ANDROID_HOME/build-tools/35.0.0/apksigner" verify --print-certs "$QA_BUILD_DIR/candidate.apk"` na VM.
2. Se a etapa limpa falhar, use `clean35` depois de corrigir; se só um dos oito focos de provedor falhar, use `focus35 "$CASO"` com um dos nomes acima. Esse seletor não liga a ponte PyPI, não roda P21/Stop do Hub/navegador/editor/Pip e emite `provider-only-receipt.txt` para o único caso (não gera `functional-receipt.txt`). Para P21, Stop do Hub e os outros focos use o grupo `focus35` completo; preserve os recibos que efetivamente rodaram. Não invoque a instrumentação com ADB fora do runner isolado.
3. Erro de Kotlin/Room, contador, modelo ou renderização: devolva o ponto/fase, método/linha, código de saída, os dois digests e o mínimo de frames sintéticos revisados. Não envie dumps ou bodies. Corrija na mesma PR, monte novo APK e nova sonda, audite e repita as regressões afetadas. Registre explicitamente as não repetidas no novo SHA; não componha um PASS do pacote novo com recibos de outro.

### Verificações reproduzíveis fora do guest

No host Linux x86_64, com Python 3.11, `pytest`, Bash e Git, os testes da entrada local e do portão compartilhado usam recibos sintéticos. Os outros testes abaixo incluem ADB simulado e SQLite. Nenhum marca instalação real:

```bash
python3 -m pytest --noconftest -q tests/test_tama_local_qa.py tests/test_tama_hosted_qa.py
python3 -m pytest --noconftest -q tests/test_tama_android_handoff.py tests/test_tama_poco_apk.py tests/test_tama_provider_turn.py
node --test tests/host_android/tool_continuation/BrowserDom.test.cjs
# Com Kotlin JVM, TAMA_JARS_DIR (JUnit, Hamcrest e org.json) e coroutines instalados:
bash tests/host_android/tool_continuation/run.sh
bash tests/host_android/chat_setup/run.sh
# Este também precisa de OkHttp, MockWebServer e Okio (veja o README da suíte):
bash tests/host_android/model_use_direct/run.sh
```

Com o SDK preparado, use também o `android.yml` como referência dos filtros de Gradle Test/Normal e dos passos de montagem paralela. Não dispare o workflow para executar estes comandos locais. Em particular, no diretório `android/src/android`, sem opt-in de QA, rode `./gradlew :app:testTamaTestUnitTest --tests 'ai.tama.pet.PetWorldLifecycleTest' --tests 'io.github.nanomuse.pet.*' --tests 'com.openminis.app.speech.*' --tests 'com.openminis.app.scheduled.ScheduledTaskTimesTest' --tests 'ai.tama.net.ProviderErrorDiagnosticsTest' --tests 'ai.tama.net.OpenAIRejectionWireTest' --console=plain --no-daemon`. Eles exercitam a lógica de relógio, dedup, voz, agenda e diagnóstico; não substituem as jornadas que exigem o dispositivo.

Na fonte com o diálogo P30, acrescente ao registro de validação local, sem iniciar o workflow:

```bash
cd android/src/android
./gradlew :app:lintTamaTest --console=plain --no-daemon
./gradlew :app:testTamaTestUnitTest --tests 'ai.tama.voice.*' --console=plain --no-daemon
```

Registre lint e casos Live separadamente dos recibos do par Android. O `focus35` existente não
confirma o áudio Live. Siga as contraprovas negativas do [roteiro P30](TAMA_WORLD_GEMINI_LIVE.md),
sempre sem conta real ou rede aberta nessa QA.

## 4. O que continua faltando depois de um eventual PASS local

- **Primeiro complete a prova no APK atual:** mantenha cada foco ligado ao mesmo hash e a dados sintéticos. Execute o grupo `provider` de `focus35`; timeout e transporte indisponível têm prova no cliente JVM, não no Android. Para as ações, capture solicitação em espera, aprovação/recusa, efeito único e resultado de mesmo ID; clone de chat, restart/rotação e troca de aba durante a extração não se presumem a partir de um teste unitário. Não amplie permissões nem a automação para realizar isso.
- **Voz e dados do dispositivo:** critérios por caso na [matriz P25/P26/P35](TAMA_V2_MATRIZ_ANDROID_QA.md). Use somente reconhecimento/voz offline confirmados ou áudio de fixture com permissões do guest, sem gravação pessoal. Se a imagem não tiver engine offline, marque a dependência. Na jornada de arquivos/aplicativos/fotos, só materiais sintéticos via seletores autorizados; nada de Accessibility, Shizuku ou acessos amplos. Sem Gemini Live bidirecional nem provas externas de MCP/BYOK/sync nesta rodada.
- **Tarefas, agenda e memória:** P21 exige um alarme local por ocorrência, edição/exclusão/cancelamento, aviso e reabertura isolada. Esse teste de Stop por `call` não substitui o Stop por `turn_id` do Hub, nem a cascata da árvore do Runtime Java. No P22, valide a migração, reimportação e não ressurreição na fonte e no store autorizados. O backup de markdown do Android V2 não é F-26. Consulte as [autoridades e evidências de P20/P22](TAMA_V2_P13_CONTRATOS_HOST.md#p20-e-p22-autoridades-e-validacao).
- **APK pessoal e upgrade 531→532:** a pista local **não** se torna entrega, ainda que passe. O caminho GitHub histórico `-qa` é uma pista assinada separada, sem os oito focos locais. Não dispare os workflows de build, upgrade ou entrega para rodar o kit. Uma candidata pessoal nova precisa de auditoria/provas próprias sobre os bytes sem sufixo de QA. Antes de ensaiar upgrade, releia a `.8` **original**, 79.274.259 B, SHA-256 `fcb8b8dc580b629e994bfd46becefe46cbde227787982a7afa204477fead23ca`, certificado histórico; siga o [roteiro 531→532](TAMA_V2_POCO_UPGRADE_TESTE_9.md), só em guest autorizado. Rebuild, metadado do Drive ou auxiliar de transferência não substituem GET integral. Não mexa no POCO. Nenhuma entrega antes de PUT/GET byte a byte aprovado em pasta privada e dos portões da candidata pessoal.
- **Web/Desktop/Smart e P38:** nenhum desses clientes é homologado pelo APK. Reconcilie primeiro a fonte Java do Runtime e os contratos C1/C2; não implemente duplicata de TaskEngine, ledger ou memória, não ligue o Hub a dispositivos reais para provar algo. Sem F2–F4; nenhum prazo de incubação, regra de migração ou arte juvenil/adulta foi ativado. `SECURITY_RELEASE=BLOCKED`, `INSTALLED_BUILD=UNKNOWN`.
