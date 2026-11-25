# F1, preparação do Test no POCO

**Este roteiro não autoriza instalação, envio, assinatura para entrega, redefinição de dados ou uso de conta.** O [CI padrão arm64](https://github.com/DaniloXPTEAM/tama-v2/actions/runs/45525772616) confirmou que o Test padrão e o Normal não contêm os WebP de cuidados. O APK x86_64 do guest também não serve para o POCO. Um build descartável que passe a conferência abaixo não é validação física.

## Resultado informado pelo proprietário em 25/11/2026

**Avaliação no POCO reprovada.** Chat, botão Higiene e animação têm pendências separadas em
[Registro da incidência](TAMA_V2_POCO_INCIDENCIA_2026_11_25.md). A animação por quadros foi
rejeitada e precisa ser refeita. Não foi identificado o APK instalado. O smoke e a entrega
privada abaixo são evidências históricas, não aceite em aparelho.

## Montagem privada para avaliação pessoal, separada do QA

A avaliação expressamente autorizada pelo proprietário usa `tamaPocoEvaluation` no workflow
único da branch de trabalho. O APK é o app completo `ai.tama.assistant.tamav2test` para
`arm64-v8a`, com código de versão `531` e sufixo `-teste.8-poco` somente nessa saída. O
Android Normal e o Test padrão não mudam. Uma futura atualização sobre esta saída precisa
usar o mesmo assinador e um código de versão compatível; o Test padrão `530` não é sucessor.

Esse APK leva somente o pack de oito arquivos conferidos byte a byte pelo
[`pip-f1-catalog.json`](../scripts/android/pip-f1-catalog.json). O pack atende ao Pip em
Despertar com a rota de WebP animado no Android 28 ou posterior. O rig e os visuais legados
continuam disponíveis nas outras condições. O pack não ativa o ciclo biológico, o sono novo,
as novas idades ou o ninho. O APK continua depurável, mas não inicia o servidor RPC de
desenvolvimento nem registra a ferramenta `minis-debug`. A instrumentação é um APK separado,
sem distribuição. O workflow de verificação/entrega padrão conserva seu bloqueio do pack.

O smoke dessa saída compara os bytes do `base.apk` instalado com os do APK assinado no runner.
É uma instalação nova em guest API 35 com ponte ARM, não um ensaio de atualização nem do
POCO físico. Exige rede de saída bloqueada, chat com fixture local e navegação no app real.
O teste exige contraste de pixels na região do conteúdo esperado, com a janela do app em foco.
Registra só dimensões e níveis de contraste, sem exportar capturas. Isso distingue conteúdo
visível de uma região vazia, mas não mede cadência nem substitui aprovação visual humana.
A avaliação continua experimental, sem homologar F1. Este documento não autoriza instalar
no aparelho nem desativar proteções para contornar uma incompatibilidade.

## Preparar o candidato de QA, sem conectar o telefone

A propriedade `tamaHabitatCareDeviceQa` é só para montagem de `tamaTest` para `arm64-v8a`. Reusa os mesmos arquivos e o mesmo filtro do Pip do opt-in x86 (Despertar, sem idade definida ou filhote, API ≥ 28). Não cria runtime switch, muda a identidade do pacote nem ativa a política sintética. Só entra no `sourceSet` do Test. A verificação de distribuição existente continua rejeitando qualquer APK padrão/entrega que contenha o pack.

A trava aceita o comando local e o [job descartável de conferência](../.github/workflows/tama-pip-device-qa.yml) desta branch, sem acesso a assinador de entrega, sem ADB, sem emulador e sem upload. Os demais workflows não podem ativá-la. Ambos os caminhos rejeitam assinatura privada, instrumentação, combinação com a prévia x86 e qualquer pedido que não seja exatamente `:app:assembleTamaTest`. O candidato local usa a assinatura debug local; a do CI é temporária e o APK é descartado. Não use o APK de QA para atualizar um Test já instalado.

Procedimento a executar **em sessão privada autorizada para preparar o candidato**, com SDK 36, build-tools 35, JDK 21, NDK r27c, CMake 3.22.1 e dependências nativas prontas (`scripts/android/build-natives.sh` conforme CI). Não executar workflow de entrega nem tarefa Gradle de instalação:

```sh
# Na raiz, registrar o SHA e confirmar árvore limpa. Em máquina local com SDK configurado.
git rev-parse HEAD
git status --short
cd android/src/android
./gradlew --no-daemon -Pnm.abi=arm64-v8a -PtamaHabitatCareDeviceQa=true :app:assembleTamaTest
```

Antes de considerar um ensaio, conferir no computador (voltar à raiz):

```sh
apk=android/src/android/app/build/outputs/apk/tamaTest/app-tamaTest.apk
bt="$ANDROID_HOME/build-tools/35.0.0"
"$bt/aapt" dump badging "$apk" | grep -E '^package:|^sdkVersion:|^native-code:'
"$bt/apksigner" verify --print-certs "$apk"
sha256sum "$apk"
python3 scripts/android/audit-pip-f1.py --apk "$apk"
```

Recibo mínimo privado: commit, hash do arquivo, versão, `applicationId=ai.tama.assistant.tamav2test`, apenas `arm64-v8a`, certificado SHA-256 e os oito arquivos do pack iguais ao catálogo. `audit-pip-f1.py` olha só o payload, não é prova de ABI, identidade, assinatura, instalabilidade ou fluidez. `verify-parallel-apk.py` continua sendo para o **Test padrão/Normal**, não para liberar o candidato. Guarde o binário localmente e fora do Git, não confunda com outro `app-tamaTest.apk` de montagem anterior. Nenhum comando acima instala ou abre o app.

## Antes de qualquer instalação, após autorização expressa

1. Confirmar modelo/versão do Android/HyperOS, ABI, resolução, taxa de atualização, estado térmico/bateria e se há Test instalado. Não guardar serial, conta, conversas, chaves ou outros identificadores. Usar aparelho de teste sem Test preexistente **em nenhum perfil** e com restauração automática de dados desativada para o ensaio. Um perfil extra por si só não garante que o APK de outro perfil não será substituído.
2. Se já houver Test, **parar**. Qualquer ensaio posterior de atualização é separado, com autorização específica, preservação e assinatura/versão compatíveis conforme [guia de assinatura](TAMA_V2_ASSINATURA_ENTREGA_PRIVADA.md); não remover app nem apagar dados para contornar conflito. Nunca instalar sobre `ai.tama.assistant`.
3. Com autorização, usar dados sintéticos, modo avião confirmado (Wi-Fi/dados desligados), sem login, provedor real, automação, nem ferramentas pagas. Não mudar relógio do telefone, anexar conteúdo do usuário ou gravar a tela durante a medição. Confirmar que o aparelho está realmente usando o pack: pip original/Despertar e retorno visível da banheira. POCO em API < 28 só exercita fallback, não a rota nativa.

## Ensaios novos e critérios

| Ensaio | Conferir |
|---|---|
| Cadência física | Sem gravador, aquecer a cena e coletar janelas separadas de repouso em movimento, marcha, alimentação e banho. Registrar cadência pretendida e timestamps verificados de apresentação, p50/p95, prazos vencidos, CPU e PSS em intervalos de duração conhecida; manter a configuração de Hz e temperatura registrada. Usar `FrameTimeline` (API 31+) com cobertura do app e presents confirmados, quando disponível. `FrameMetrics` e `gfxinfo` servem para diagnóstico de janela, não para substituir os presents. Traces só do app de teste, sem dados/identificadores. |
| Transições novas | Depois de obter a arte, repouso → sono → despertar no mesmo apoio, inclusive durante retorno do banho, a fila em trânsito, fundo/retorno e redução de movimento. Não aceitar quadro opaco, dois atores, poster acordado no meio, teleporte ou cuidado repetido. Separar pausa intencional de atraso. |
| Ninho e idades | Roda apenas com os assets e regras aprovados numa sessão de dados sintéticos. Conferir cenário e ninho imóveis, sombra independente, eclosão uma vez, identidade nas três idades e persistência de reentrada. Este modo de montagem não disponibiliza nem simula o ciclo real. |
| Isolamento | Validar somente no Test. Sem alterações no perfil ou nas preferências do Normal, sem uso dos dados que já estavam no aparelho. Registrar resultado de atualização em ensaio separado quando autorizado. |

Meta anterior de **30 fps é proposta** para o trecho em movimento contínuo e interações. Não requer inventar 30 poses de arte por segundo nem contar um hold intencional de WebP como congelamento. Antes de assinar a homologação, acordar orçamento de atrasos/cauda e observação em diferentes estados térmicos; não usar p95 do emulador ou 24 fps do MP4 como critério físico. Se ainda houver cauda alta, avançar apenas ao contraste de conteúdo dinâmico descrito no [relatório F1](TAMA_WORLD_F1_HOMOLOGACAO.md). O fallback de API 26/27 e a atualização sem perda exigem provas à parte, mesmo se o POCO passar.
